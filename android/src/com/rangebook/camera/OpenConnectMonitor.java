package com.rangebook.camera;

import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/**
 * Universal Open Connect v1 TCP JSON launch monitor receiver (port 9210).
 * Compatible with GSPro Open Connect bridges for Rapsodo MLM2PRO, FlightScope Mevo+,
 * Bushnell Launch Pro / GC3, SkyTrak / SkyTrak+, Uneekor, Swing Caddie SC4, Garmin R10, and Square.
 */
final class OpenConnectMonitor implements LaunchMonitor {
    static final int PORT=9210;
    static final int DISCOVERY_PORT=9211;
    private static final double MPH_TO_MPS=0.44704;

    private final Events events;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private ServerSocket server;
    private DatagramSocket discovery;
    private Socket client;
    private Thread thread,discoveryThread;

    OpenConnectMonitor(Events events){this.events=events;}
    @Override public String driverId(){return DRIVER_OPEN_CONNECT;}

    /** Returns the phone's non-loopback IPv4 address for Wi-Fi LAN connections, or empty string if unavailable. */
    static String localIpAddress(){
        try{
            Enumeration<NetworkInterface> ifaces=NetworkInterface.getNetworkInterfaces();
            while(ifaces!=null&&ifaces.hasMoreElements()){
                NetworkInterface ni=ifaces.nextElement();
                if(!ni.isUp()||ni.isLoopback())continue;
                Enumeration<InetAddress> addrs=ni.getInetAddresses();
                while(addrs.hasMoreElements()){
                    InetAddress a=addrs.nextElement();
                    if(a instanceof Inet4Address&&!a.isLoopbackAddress())return a.getHostAddress();
                }
            }
        }catch(Exception ignored){}
        return "";
    }

    /** Parses a standard GSPro Open Connect v1 JSON shot packet into Rangebook's normalized reading JSON. */
    static JSONObject parseShotJson(String raw){
        if(raw==null||raw.trim().isEmpty())return null;
        try{
            JSONObject root=new JSONObject(raw);
            JSONObject ball=root.optJSONObject("BallData");
            if(ball==null)return null; // Heartbeat / ShotDataOptions-only message
            double speedMph=ball.optDouble("Speed",Double.NaN);
            double vla=ball.optDouble("VLA",Double.NaN);
            double hla=ball.optDouble("HLA",0.0);
            if(!Double.isFinite(speedMph)||speedMph<=0||speedMph>250||!Double.isFinite(vla))return null;
            double speedMps=round2(speedMph*MPH_TO_MPS);

            double totalSpin=ball.optDouble("TotalSpin",Double.NaN);
            double spinAxis=ball.optDouble("SpinAxis",Double.NaN);
            double backSpin=ball.optDouble("BackSpin",Double.NaN);
            double sideSpin=ball.optDouble("SideSpin",Double.NaN);

            if(!Double.isFinite(totalSpin)&&(Double.isFinite(backSpin)||Double.isFinite(sideSpin))){
                double b=Double.isFinite(backSpin)?backSpin:0,s=Double.isFinite(sideSpin)?sideSpin:0;
                totalSpin=Math.hypot(b,s);
                if(!Double.isFinite(spinAxis)&&totalSpin>1)spinAxis=Math.toDegrees(Math.atan2(s,b));
            }
            if(!Double.isFinite(spinAxis))spinAxis=0;
            if(!Double.isFinite(totalSpin))totalSpin=0;
            if(!Double.isFinite(backSpin)||!Double.isFinite(sideSpin)){
                double rad=Math.toRadians(spinAxis);
                backSpin=totalSpin*Math.cos(rad);
                sideSpin=totalSpin*Math.sin(rad);
            }

            String device=root.optString("DeviceID","Open Connect").trim();
            if(device.isEmpty())device="Open Connect";
            String clubCode=root.optString("Club","").trim();
            boolean putt=speedMph<=18&&Math.abs(vla)<5&&totalSpin<500;
            JSONObject out=new JSONObject()
                .put("kind",putt?"putt":"full")
                .put("source",device)
                .put("speed",speedMps)
                .put("vla",round2(vla))
                .put("hla",round2(hla));
            if(!clubCode.isEmpty())out.put("gsproClub",clubCode);
            if(!putt){
                out.put("spin",(int)Math.round(totalSpin))
                   .put("axis",round2(spinAxis))
                   .put("back",(int)Math.round(backSpin))
                   .put("side",(int)Math.round(sideSpin));
            }

            JSONObject club=root.optJSONObject("ClubData");
            if(club!=null){
                double cSpeedMph=club.optDouble("Speed",Double.NaN);
                double aoa=club.optDouble("AngleOfAttack",Double.NaN);
                double path=club.optDouble("Path",Double.NaN);
                double face=club.optDouble("FaceToTarget",Double.NaN);
                double loft=club.optDouble("Loft",Double.NaN);
                if(Double.isFinite(path))out.put("path",round2(path));
                if(Double.isFinite(face))out.put("face",round2(face));
                if(Double.isFinite(path)&&Double.isFinite(face))out.put("faceToPath",round2(face-path));
                if(Double.isFinite(aoa))out.put("attack",round2(aoa));
                if(Double.isFinite(loft)&&loft!=0)out.put("loft",round2(loft));
                if(Double.isFinite(cSpeedMph)&&cSpeedMph>0){
                    double cSpeedMps=round2(cSpeedMph*MPH_TO_MPS);
                    out.put("clubSpeed",cSpeedMps);
                    out.put("smash",round2(speedMph/cSpeedMph));
                }
            }
            return out;
        }catch(Exception e){return null;}
    }

    private static double round2(double v){return Math.round(v*100.)/100.;}

    /** Maps an optional GSPro club code (e.g. "DR", "7I", "PW") to Square.CLUBS index, or fallback. */
    static int resolveClubIndex(String code,int fallback){
        if(code==null||code.trim().isEmpty())return fallback;
        String norm=code.trim().toUpperCase(Locale.ROOT);
        if(norm.equals("DRIVER")||norm.equals("1W"))norm="DR";
        else if(norm.equals("3W"))norm="W3";
        else if(norm.equals("5W"))norm="W5";
        else if(norm.equals("7W"))norm="W7";
        for(int i=0;i<Square.CLUBS.length;i++)if(Square.CLUBS[i].equalsIgnoreCase(norm))return i;
        return fallback;
    }

    @Override public void start(String savedAddress){
        String ip=localIpAddress();
        String endpoint=(ip.isEmpty()?"phone-ip":ip)+":"+PORT;
        events.bluetooth("Listening on "+endpoint,true);
        startDiscoveryResponder();
        thread=new Thread(()->{
            try{
                server=new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(PORT));
                main.post(()->{if(!closed)events.paired(DRIVER_OPEN_CONNECT,endpoint,"GSPro PC ("+endpoint+")");});
                while(!closed){
                    Socket s=server.accept();
                    client=s;
                    String peer=s.getInetAddress()!=null?s.getInetAddress().getHostAddress():"GSPro PC";
                    main.post(()->{if(!closed)events.bluetooth("LM ready · "+peer,true);});
                    handleClient(s);
                    client=null;
                    if(!closed)main.post(()->events.bluetooth("Listening on "+endpoint,true));
                }
            }catch(IOException e){
                if(!closed)main.post(()->stop("GSPro PC listener stopped."));
            }
        },"rangebook-openconnect");
        thread.setDaemon(true);
        thread.start();
    }

    /** Responds to LAN UDP discovery probes from gspro_collector.py so no IP entry is ever needed. */
    private void startDiscoveryResponder(){
        discoveryThread=new Thread(()->{
            try{
                discovery=new DatagramSocket(null);
                discovery.setReuseAddress(true);
                discovery.setBroadcast(true);
                discovery.bind(new InetSocketAddress(DISCOVERY_PORT));
                byte[] buf=new byte[256];
                byte[] reply=("RANGEBOOK_OK:"+PORT).getBytes(StandardCharsets.UTF_8);
                while(!closed){
                    DatagramPacket pkt=new DatagramPacket(buf,buf.length);
                    discovery.receive(pkt);
                    String msg=new String(pkt.getData(),pkt.getOffset(),pkt.getLength(),StandardCharsets.UTF_8).trim();
                    if(msg.startsWith("RANGEBOOK_DISCOVER")){
                        DatagramPacket resp=new DatagramPacket(reply,reply.length,pkt.getAddress(),pkt.getPort());
                        discovery.send(resp);
                    }
                }
            }catch(IOException ignored){}
        },"rangebook-oc-discover");
        discoveryThread.setDaemon(true);
        discoveryThread.start();
    }

    private void handleClient(Socket s){
        try(InputStream in=s.getInputStream();OutputStream out=s.getOutputStream()){
            StringBuilder buf=new StringBuilder();
            int depth=0;
            boolean inStr=false,esc=false;
            byte[] chunk=new byte[4096];
            int n;
            while(!closed&&(n=in.read(chunk))!=-1){
                String piece=new String(chunk,0,n,StandardCharsets.UTF_8);
                for(int i=0;i<piece.length();i++){
                    char ch=piece.charAt(i);
                    if(depth==0&&ch!='{')continue;
                    buf.append(ch);
                    if(inStr){
                        if(esc)esc=false;
                        else if(ch=='\\')esc=true;
                        else if(ch=='"')inStr=false;
                    }else{
                        if(ch=='"')inStr=true;
                        else if(ch=='{')depth++;
                        else if(ch=='}'){
                            depth--;
                            if(depth==0){
                                String json=buf.toString();
                                buf.setLength(0);
                                handleMessage(json,out);
                            }
                        }
                    }
                    if(buf.length()>65536){buf.setLength(0);depth=0;inStr=false;esc=false;}
                }
            }
        }catch(IOException ignored){}
        finally{try{s.close();}catch(IOException ignored){}}
    }

    private void handleMessage(String raw,OutputStream out)throws IOException{
        JSONObject reading=parseShotJson(raw);
        if(reading!=null){
            final int shotClub=resolveClubIndex(reading.optString("gsproClub",""),events.club());
            reading.remove("gsproClub");
            main.post(()->{
                if(!closed)events.shot(reading,shotClub,events.left());
            });
        }
        String clubCode=Square.CLUBS[Math.max(0,Math.min(Square.CLUBS.length-1,events.club()))];
        String ack="{\"Code\":200,\"Message\":\"Rangebook ready\",\"Player\":{\"Handed\":\""+(events.left()?"LH":"RH")+"\",\"Club\":\""+clubCode+"\"}}\n";
        out.write(ack.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Override public void stop(String reason){
        if(closed)return;
        closed=true;
        try{if(discovery!=null)discovery.close();}catch(RuntimeException ignored){}
        try{if(client!=null)client.close();}catch(IOException ignored){}
        try{if(server!=null)server.close();}catch(IOException ignored){}
        main.post(()->events.bluetooth(reason,false));
    }
}
