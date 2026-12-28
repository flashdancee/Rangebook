package com.rangebook.camera;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.*;
import java.io.ByteArrayOutputStream;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

/**
 * Direct Android BLE driver for Garmin Approach R10 (MultiLink 6A4E2800 + COBS + GFDI CRC-16 + Protobuf).
 * Device should be paired in Android Bluetooth settings first. Zero third-party dependencies.
 */
@SuppressLint("MissingPermission")
final class GarminR10 extends BluetoothGattCallback implements LaunchMonitor {
    private static final UUID SERVICE=UUID.fromString("6a4e2800-667b-11e3-949a-0800200c9a66");
    private static final UUID CHAR_CTRL=UUID.fromString("6a4e2810-667b-11e3-949a-0800200c9a66");
    private static final UUID CHAR_DATA=UUID.fromString("6a4e2820-667b-11e3-949a-0800200c9a66");
    private static final UUID CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int GARMIN_MFG_ID=0x0087;

    static final int MSG_ACK=5000, MSG_FIT_DEF=5011, MSG_FIT_DATA=5012,
        MSG_DEVICE_INFO=5024, MSG_PB_REQ=5043, MSG_PB_RESP=5044, MSG_CONFIG=5050;

    private static final int[] CRC_TABLE={
        0x0000,0xCC01,0xD801,0x1400,0xF001,0x3C00,0x2800,0xE401,
        0xA001,0x6C00,0x7800,0xB401,0x5000,0x9C01,0x8801,0x4400
    };

    /** CRC-16/ARC (poly 0x8005 reflected, init 0, no final XOR). Check value for "123456789" is 0xBB3D. */
    static int crc16(byte[] data,int off,int len){
        int crc=0;
        for(int i=off;i<off+len;i++){
            int b=data[i]&0xff;
            int tmp=((crc>>>4)&0x0fff)^CRC_TABLE[crc&0xf]^CRC_TABLE[b&0xf];
            crc=((tmp>>>4)&0x0fff)^CRC_TABLE[tmp&0xf]^CRC_TABLE[(b>>>4)&0xf];
        }
        return crc&0xffff;
    }

    static byte[] cobsEncode(byte[] data){
        ByteArrayOutputStream out=new ByteArrayOutputStream(data.length+4);
        int i=0;
        while(i<data.length){
            int start=i;
            while(i<data.length&&data[i]!=0&&(i-start)<254)i++;
            out.write((i-start)+1);
            out.write(data,start,i-start);
            if(i<data.length&&data[i]==0)i++;
        }
        return out.toByteArray();
    }

    static byte[] cobsDecode(byte[] data,int off,int len){
        ByteArrayOutputStream out=new ByteArrayOutputStream(len);
        int i=off,end=off+len;
        while(i<end){
            int code=data[i]&0xff;
            if(code==0)break;
            i++;
            for(int k=1;k<code;k++){
                if(i>=end)return null;
                out.write(data[i++]&0xff);
            }
            if(code<0xff&&i<end)out.write(0);
        }
        byte[] raw=out.toByteArray();
        if(raw.length>0&&raw[raw.length-1]==0)return Arrays.copyOf(raw,raw.length-1);
        return raw;
    }

    static byte[] buildGfdiFrame(int msgType,byte[] payload){
        int len=6+payload.length;
        byte[] frame=new byte[len];
        frame[0]=(byte)(len&0xff);frame[1]=(byte)((len>>>8)&0xff);
        frame[2]=(byte)(msgType&0xff);frame[3]=(byte)((msgType>>>8)&0xff);
        System.arraycopy(payload,0,frame,4,payload.length);
        int crc=crc16(frame,0,len-2);
        frame[len-2]=(byte)(crc&0xff);frame[len-1]=(byte)((crc>>>8)&0xff);
        return frame;
    }

    static byte[] buildAck(int origType,int status,byte[] extra){
        byte[] p=new byte[3+extra.length];
        p[0]=(byte)(origType&0xff);p[1]=(byte)((origType>>>8)&0xff);
        p[2]=(byte)(status&0xff);
        System.arraycopy(extra,0,p,3,extra.length);
        return buildGfdiFrame(MSG_ACK,p);
    }

    static byte[] wrapCobs(byte[] frame){
        byte[] enc=cobsEncode(frame);
        byte[] out=new byte[enc.length+2];
        out[0]=0;
        System.arraycopy(enc,0,out,1,enc.length);
        out[out.length-1]=0;
        return out;
    }

    private static byte[] buildDeviceInfoResponse(){
        ByteArrayOutputStream host=new ByteArrayOutputStream(48);
        // protocol_version=150, product=0xFFFF, unit_id=0xFFFFFFFF, app_version=100, max_packet=0xFFFF
        byte[] fixed={(byte)150,0,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,100,0,(byte)0xff,(byte)0xff};
        host.write(fixed,0,fixed.length);
        for(String s:new String[]{"Rangebook","Android","Phone"}){
            byte[] b=s.getBytes(StandardCharsets.UTF_8);
            host.write(b.length);
            host.write(b,0,b.length);
        }
        host.write(1);
        return buildAck(MSG_DEVICE_INFO,0,host.toByteArray());
    }

    private static byte[] buildHostCapabilities(){
        byte[] payload=new byte[14];
        payload[0]=13;
        payload[1+(30/8)]|=(byte)(1<<(30%8)); // CAP_SWING_SENSOR = bit 30
        return buildGfdiFrame(MSG_CONFIG,payload);
    }

    private static byte[] buildProtobufRequest(int reqId,byte[] pb){
        ByteBuffer b=ByteBuffer.allocate(14+pb.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short)reqId).putInt(0).putInt(pb.length).putInt(pb.length).put(pb);
        return buildGfdiFrame(MSG_PB_REQ,b.array());
    }

    // Minimal protobuf wire helpers (varint + length-delimited)
    private static byte[] pbWrap(int fieldNumber,byte[] inner){
        ByteArrayOutputStream out=new ByteArrayOutputStream(inner.length+8);
        writeVarint(out,(fieldNumber<<3)|2);
        writeVarint(out,inner.length);
        out.write(inner,0,inner.length);
        return out.toByteArray();
    }
    private static byte[] pbVarint(int fieldNumber,long value){
        ByteArrayOutputStream out=new ByteArrayOutputStream(10);
        writeVarint(out,(fieldNumber<<3));
        writeVarint(out,value);
        return out.toByteArray();
    }
    private static void writeVarint(ByteArrayOutputStream out,long v){
        while((v&~0x7fL)!=0){out.write((int)((v&0x7f)|0x80));v>>>=7;}
        out.write((int)(v&0x7f));
    }

    /** Envelope { alerts(30) { subscribe(1) { topics(1) { topic(1) = TOPIC_SHOT_DATA(8) } } } } */
    static byte[] encodeSubscribe(){
        return pbWrap(30,pbWrap(1,pbWrap(1,pbVarint(1,8))));
    }
    /** Envelope { monitor(38) { wake(3) {} } } */
    static byte[] encodeWakeup(){
        return pbWrap(38,pbWrap(3,new byte[0]));
    }

    static final class DecodedEvent {
        boolean subscribed;
        int wakeStatus=-1;
        int phase=-1; // 0=IDLE, 2=ARMED, 3=CAPTURING, 4=ANALYZING, 5=FAULTED
        int shotNumber=-1;
        JSONObject shot;
    }

    /** Zero-dependency Protobuf decoder for Garmin R10 Envelope messages. */
    static DecodedEvent decodeEnvelope(byte[] data,int off,int len){
        DecodedEvent ev=new DecodedEvent();
        int[] p={off};
        int end=off+len;
        while(p[0]<end){
            long tag=readVarint(data,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(wt==2){
                int slen=(int)readVarint(data,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==30)decodeAlerts(data,s,s+slen,ev);
                else if(fn==38)decodeMonitor(data,s,s+slen,ev);
            }else skipField(data,p,end,wt);
        }
        return ev;
    }

    private static void decodeAlerts(byte[] d,int off,int end,DecodedEvent ev){
        int[] p={off};
        while(p[0]<end){
            long tag=readVarint(d,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(wt==2){
                int slen=(int)readVarint(d,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==2)ev.subscribed=true;
                else if(fn==3)decodeNotification(d,s,s+slen,ev);
            }else skipField(d,p,end,wt);
        }
    }

    private static void decodeMonitor(byte[] d,int off,int end,DecodedEvent ev){
        int[] p={off};
        while(p[0]<end){
            long tag=readVarint(d,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(wt==2){
                int slen=(int)readVarint(d,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==4){
                    ev.wakeStatus=0;
                    int[] wp={s};
                    while(wp[0]<s+slen){
                        long wtTag=readVarint(d,wp,s+slen);
                        int wfn=(int)(wtTag>>>3),wwt=(int)(wtTag&7);
                        if(wfn==1&&wwt==0)ev.wakeStatus=(int)readVarint(d,wp,s+slen);
                        else skipField(d,wp,s+slen,wwt);
                    }
                }
            }else skipField(d,p,end,wt);
        }
    }

    private static void decodeNotification(byte[] d,int off,int end,DecodedEvent ev){
        int[] p={off};
        while(p[0]<end){
            long tag=readVarint(d,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(wt==2){
                int slen=(int)readVarint(d,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==1001)decodeMonitorReport(d,s,s+slen,ev);
            }else skipField(d,p,end,wt);
        }
    }

    private static void decodeMonitorReport(byte[] d,int off,int end,DecodedEvent ev){
        int[] p={off};
        while(p[0]<end){
            long tag=readVarint(d,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(wt==2){
                int slen=(int)readVarint(d,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==1){
                    int[] sp={s};
                    while(sp[0]<s+slen){
                        long stTag=readVarint(d,sp,s+slen);
                        int sfn=(int)(stTag>>>3),swt=(int)(stTag&7);
                        if(sfn==1&&swt==0)ev.phase=(int)readVarint(d,sp,s+slen);
                        else skipField(d,sp,s+slen,swt);
                    }
                }else if(fn==2)decodeShotReadout(d,s,s+slen,ev);
            }else skipField(d,p,end,wt);
        }
    }

    private static void decodeShotReadout(byte[] d,int off,int end,DecodedEvent ev){
        int[] p={off};
        int shotNum=-1,kind=1;
        double vla=Double.NaN,hla=Double.NaN,speed=Double.NaN,spinTilt=Double.NaN,spinRpm=Double.NaN;
        double clubSpeed=Double.NaN,face=Double.NaN,path=Double.NaN,attack=Double.NaN;
        while(p[0]<end){
            long tag=readVarint(d,p,end);
            if(tag<=0)break;
            int fn=(int)(tag>>>3),wt=(int)(tag&7);
            if(fn==1&&wt==0)shotNum=(int)readVarint(d,p,end);
            else if(fn==2&&wt==0)kind=(int)readVarint(d,p,end);
            else if(wt==2){
                int slen=(int)readVarint(d,p,end);
                if(slen<0||p[0]+slen>end)break;
                int s=p[0];p[0]+=slen;
                if(fn==3){
                    int[] bp={s};
                    while(bp[0]<s+slen){
                        long btag=readVarint(d,bp,s+slen);
                        int bfn=(int)(btag>>>3),bwt=(int)(btag&7);
                        if(bwt==5){
                            float fv=readFloat(d,bp,s+slen);
                            if(bfn==1)vla=fv;
                            else if(bfn==2)hla=fv;
                            else if(bfn==3)speed=fv;
                            else if(bfn==4)spinTilt=fv;
                            else if(bfn==5)spinRpm=fv;
                        }else skipField(d,bp,s+slen,bwt);
                    }
                }else if(fn==4){
                    int[] cp={s};
                    while(cp[0]<s+slen){
                        long ctag=readVarint(d,cp,s+slen);
                        int cfn=(int)(ctag>>>3),cwt=(int)(ctag&7);
                        if(cwt==5){
                            float fv=readFloat(d,cp,s+slen);
                            if(cfn==1)clubSpeed=fv;
                            else if(cfn==2)face=fv;
                            else if(cfn==3)path=fv;
                            else if(cfn==4)attack=fv;
                        }else skipField(d,cp,s+slen,cwt);
                    }
                }
            }else skipField(d,p,end,wt);
        }
        if(kind==0||!Double.isFinite(speed)||speed<=0||speed>110||!Double.isFinite(vla)||!Double.isFinite(hla))return;
        try{
            double axis=Double.isFinite(spinTilt)?-spinTilt:0; // R10 reports negated tilt; + = curve right
            double spin=Double.isFinite(spinRpm)&&spinRpm>=0?spinRpm:0;
            double rad=Math.toRadians(axis);
            int back=(int)Math.round(spin*Math.cos(rad));
            int side=(int)Math.round(spin*Math.sin(rad));
            JSONObject r=new JSONObject()
                .put("kind","full").put("source","Garmin R10")
                .put("speed",round2(speed)).put("vla",round2(vla)).put("hla",round2(hla))
                .put("spin",(int)Math.round(spin)).put("axis",round2(axis))
                .put("back",back).put("side",side);
            if(Double.isFinite(path))r.put("path",round2(path));
            if(Double.isFinite(face))r.put("face",round2(face));
            if(Double.isFinite(path)&&Double.isFinite(face))r.put("faceToPath",round2(face-path));
            if(Double.isFinite(attack))r.put("attack",round2(attack));
            if(Double.isFinite(clubSpeed)&&clubSpeed>0){
                r.put("clubSpeed",round2(clubSpeed));
                r.put("smash",round2(speed/clubSpeed));
            }
            ev.shotNumber=shotNum;
            ev.shot=r;
        }catch(Exception ignored){}
    }

    private static double round2(double v){return Math.round(v*100.)/100.;}
    private static long readVarint(byte[] d,int[] p,int end){
        long res=0;int shift=0;
        while(p[0]<end&&shift<64){
            int b=d[p[0]++]&0xff;
            res|=(long)(b&0x7f)<<shift;
            if((b&0x80)==0)return res;
            shift+=7;
        }
        return -1;
    }
    private static float readFloat(byte[] d,int[] p,int end){
        if(p[0]+4>end){p[0]=end;return Float.NaN;}
        int bits=(d[p[0]]&0xff)|((d[p[0]+1]&0xff)<<8)|((d[p[0]+2]&0xff)<<16)|((d[p[0]+3]&0xff)<<24);
        p[0]+=4;
        return Float.intBitsToFloat(bits);
    }
    private static void skipField(byte[] d,int[] p,int end,int wt){
        if(wt==0)readVarint(d,p,end);
        else if(wt==1)p[0]=Math.min(end,p[0]+8);
        else if(wt==2){int l=(int)readVarint(d,p,end);p[0]=l<0?end:Math.min(end,p[0]+l);}
        else if(wt==5)p[0]=Math.min(end,p[0]+4);
        else p[0]=end;
    }

    // ---- Android BLE runtime ----
    private final Activity activity;
    private final Events events;
    private final Handler main=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic ctrlChar,dataChar;
    private final List<BluetoothDevice> devices=new ArrayList<>();
    private final ArrayDeque<byte[]> writeQueue=new ArrayDeque<>();
    private final ByteArrayOutputStream streamBuf=new ByteArrayOutputStream();
    private final Map<Integer,Long> seenShots=new HashMap<>();
    private AlertDialog picker;
    private boolean closed,writing,registered,capsSent,subscribed,armed;
    private int handle,reqId=1;
    private final Runnable timeout=()->stop("Garmin R10 timed out. Pair in Android Bluetooth settings and retry.");

    GarminR10(Activity activity,Events events){this.activity=activity;this.events=events;}
    @Override public String driverId(){return DRIVER_GARMIN_R10;}

    @Override public void start(String savedAddress){
        try{
            BluetoothAdapter adapter=activity.getSystemService(BluetoothManager.class).getAdapter();
            if(adapter==null){stop("Turn Bluetooth on, then try again.");return;}
            // 1. Direct reconnect if saved address exists
            if(savedAddress!=null&&!savedAddress.isEmpty()&&BluetoothAdapter.checkBluetoothAddress(savedAddress)){
                events.bluetooth("Reconnecting to Garmin R10…",true);
                main.postDelayed(timeout,15000);
                try{
                    gatt=adapter.getRemoteDevice(savedAddress).connectGatt(activity,false,this,BluetoothDevice.TRANSPORT_LE);
                    return;
                }catch(RuntimeException ignored){main.removeCallbacks(timeout);}
            }
            // 2. Check already-bonded Garmin R10 devices (R10 requires OS bonding)
            Set<BluetoothDevice> bonded=adapter.getBondedDevices();
            if(bonded!=null){
                for(BluetoothDevice d:bonded){
                    String n=d.getName()==null?"":d.getName().toLowerCase(Locale.ROOT);
                    if(n.contains("r10")||n.contains("approach")){
                        events.bluetooth("Connecting to "+d.getName()+"…",true);
                        main.postDelayed(timeout,15000);
                        gatt=d.connectGatt(activity,false,this,BluetoothDevice.TRANSPORT_LE);
                        return;
                    }
                }
            }
            // 3. Fallback BLE scan
            events.bluetooth("Searching for Garmin R10…",true);
            if((scanner=adapter.getBluetoothLeScanner())==null){stop("Turn Bluetooth on, then try again.");return;}
            scanner.startScan(scanCb);
            main.postDelayed(this::choose,4500);
        }catch(RuntimeException e){stop("Allow Nearby devices and turn on Bluetooth.");}
    }

    private final ScanCallback scanCb=new ScanCallback(){
        public void onScanFailed(int error){main.post(()->stop("Bluetooth scan failed. Try again."));}
        public void onScanResult(int type,ScanResult res){
            ScanRecord rec=res.getScanRecord();
            if(closed||rec==null)return;
            String n=String.valueOf(rec.getDeviceName()).toLowerCase(Locale.ROOT);
            boolean garminMfg=rec.getManufacturerSpecificData(GARMIN_MFG_ID)!=null;
            if(n.contains("r10")||n.contains("approach")||garminMfg){
                BluetoothDevice d=res.getDevice();
                if(!devices.contains(d))devices.add(d);
            }
        }
    };

    private void choose(){
        if(closed)return;
        try{
            scanner.stopScan(scanCb);scanner=null;
            if(devices.isEmpty()){stop("No Garmin R10 found. Pair Approach R10 in Android Bluetooth settings first.");return;}
            String[] names=new String[devices.size()];
            for(int i=0;i<names.length;i++){
                BluetoothDevice d=devices.get(i);
                names[i]=(d.getName()==null?"Approach R10":d.getName())+"   ·   "+d.getAddress().substring(12);
            }
            picker=new AlertDialog.Builder(activity).setTitle("Connect Launch Monitor").setItems(names,(dlg,idx)->{
                events.bluetooth("Connecting…",true);
                main.postDelayed(timeout,18000);
                try{gatt=devices.get(idx).connectGatt(activity,false,this,BluetoothDevice.TRANSPORT_LE);}
                catch(RuntimeException e){stop("Connection failed. Try again.");}
            }).setOnCancelListener(d->stop("LM disconnected")).show();
        }catch(RuntimeException e){stop("Unable to scan. Check Bluetooth permissions.");}
    }

    private void dispatch(Runnable r){
        main.post(()->{
            if(closed)return;
            try{r.run();}catch(RuntimeException e){stop("LM connection failed. Reconnect to try again.");}
        });
    }

    public void onConnectionStateChange(BluetoothGatt g,int status,int state){
        dispatch(()->{
            if(status!=0||state!=BluetoothProfile.STATE_CONNECTED||!g.discoverServices())stop("LM disconnected");
        });
    }

    public void onServicesDiscovered(BluetoothGatt g,int status){
        dispatch(()->{
            BluetoothGattService svc=g.getService(SERVICE);
            if(status!=0||svc==null){stop("Garmin R10 service unavailable. Pair R10 in Android Bluetooth settings.");return;}
            ctrlChar=svc.getCharacteristic(CHAR_CTRL);
            dataChar=svc.getCharacteristic(CHAR_DATA);
            if(ctrlChar==null||dataChar==null||!g.setCharacteristicNotification(ctrlChar,true)){
                stop("Garmin R10 notifications unavailable");return;
            }
            BluetoothGattDescriptor ccc=ctrlChar.getDescriptor(CCC);
            if(ccc==null){stop("Garmin R10 setup failed");return;}
            ccc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if(!g.writeDescriptor(ccc)){stop("Garmin R10 setup failed");return;}
            BluetoothDevice dev=g.getDevice();
            if(dev!=null&&dev.getAddress()!=null)
                events.paired(DRIVER_GARMIN_R10,dev.getAddress(),dev.getName()==null?"Approach R10":dev.getName());
        });
    }

    public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
        dispatch(()->{
            if(status!=0){stop("Garmin R10 setup failed");return;}
            // Send MultiLink REGISTER for GFDI (service ID = 1) on 6A4E2810
            byte[] reg=new byte[13];
            reg[2]=1; // txn_id = 1 (u64 LE)
            reg[10]=1; // svc_id = 1 (GFDI u16 LE)
            ctrlChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            ctrlChar.setValue(reg);
            if(!g.writeCharacteristic(ctrlChar))stop("Garmin R10 registration failed");
            else events.bluetooth("Handshaking with Garmin R10…",true);
        });
    }

    public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        dispatch(()->{
            writing=false;
            if(status!=0){stop("LM write failed");return;}
            drainWrites();
        });
    }

    private void enqueueFrame(byte[] gfdiFrame){
        byte[] wire=wrapCobs(gfdiFrame);
        int chunkMax=19; // 20-byte ATT payload minus 1 handle byte
        for(int off=0;off<wire.length;off+=chunkMax){
            int n=Math.min(chunkMax,wire.length-off);
            byte[] chunk=new byte[1+n];
            chunk[0]=(byte)handle;
            System.arraycopy(wire,off,chunk,1,n);
            writeQueue.addLast(chunk);
        }
        drainWrites();
    }

    private void drainWrites(){
        if(closed||writing||gatt==null||dataChar==null||writeQueue.isEmpty())return;
        byte[] next=writeQueue.pollFirst();
        if(next==null)return;
        writing=true;
        dataChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        dataChar.setValue(next);
        if(!gatt.writeCharacteristic(dataChar)){
            writing=false;
            stop("LM write failed");
        }
    }

    public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
        byte[] v=c.getValue().clone();
        dispatch(()->onNotify(v));
    }
    public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] v){
        dispatch(()->onNotify(v));
    }

    private void onNotify(byte[] chunk){
        if(chunk==null||chunk.length==0)return;
        if(!registered){
            if(chunk.length>=15&&chunk[1]==1&&(chunk[12]&0xff)==0){
                handle=chunk[13]&0xff;
                registered=true;
                main.removeCallbacks(timeout);
                events.bluetooth("Connected · Waiting for handshake…",true);
            }
            return;
        }
        if((chunk[0]&0xff)!=handle)return;
        if(streamBuf.size()+chunk.length>65536)streamBuf.reset();
        streamBuf.write(chunk,1,chunk.length-1);
        extractFrames();
    }

    private void extractFrames(){
        byte[] buf=streamBuf.toByteArray();
        int pos=0;
        while(true){
            int s=-1;
            for(int i=pos;i<buf.length;i++)if(buf[i]==0){s=i;break;}
            if(s<0)break;
            int e=-1;
            for(int i=s+1;i<buf.length;i++)if(buf[i]==0){e=i;break;}
            if(e<0)break;
            if(e>s+1){
                byte[] decoded=cobsDecode(buf,s+1,e-(s+1));
                if(decoded!=null&&decoded.length>=6)handleGfdiFrame(decoded);
            }
            pos=e+1;
        }
        if(pos>0){
            streamBuf.reset();
            if(pos<buf.length)streamBuf.write(buf,pos,buf.length-pos);
        }
    }

    private void handleGfdiFrame(byte[] frame){
        int crcRecv=(frame[frame.length-2]&0xff)|((frame[frame.length-1]&0xff)<<8);
        if(crcRecv!=crc16(frame,0,frame.length-2))return;
        int msgType=((frame[3]&0x80)!=0)?((frame[2]&0xff)+5000):((frame[2]&0xff)|((frame[3]&0xff)<<8));
        byte[] payload=Arrays.copyOfRange(frame,4,frame.length-2);

        if(msgType==MSG_DEVICE_INFO){
            enqueueFrame(buildDeviceInfoResponse());
        }else if(msgType==MSG_CONFIG){
            enqueueFrame(buildAck(MSG_CONFIG,0,new byte[0]));
            if(!capsSent){
                capsSent=true;
                enqueueFrame(buildHostCapabilities());
            }
        }else if(msgType==MSG_ACK){
            if(payload.length>=3){
                int orig=(payload[0]&0xff)|((payload[1]&0xff)<<8);
                int st=payload[2]&0xff;
                if(st==0&&orig==MSG_CONFIG&&!subscribed){
                    subscribed=true;
                    enqueueFrame(buildProtobufRequest(reqId++,encodeSubscribe()));
                }
            }
        }else if(msgType==MSG_FIT_DEF||msgType==MSG_FIT_DATA){
            enqueueFrame(buildAck(msgType,0,new byte[]{0}));
        }else if(msgType==MSG_PB_REQ||msgType==MSG_PB_RESP){
            enqueueFrame(buildAck(msgType,0,new byte[0]));
            if(payload.length>14){
                int chunkSize=(payload[10]&0xff)|((payload[11]&0xff)<<8)|((payload[12]&0xff)<<16)|((payload[13]&0xff)<<24);
                int pbLen=Math.min(payload.length-14,Math.max(0,chunkSize));
                DecodedEvent ev=decodeEnvelope(payload,14,pbLen);
                if(ev.subscribed&&!armed){
                    armed=true;
                    enqueueFrame(buildProtobufRequest(reqId++,encodeWakeup()));
                }
                if(ev.wakeStatus==0||ev.wakeStatus==1||ev.phase==2){
                    events.bluetooth("LM ready",true);
                }else if(ev.phase==0&&armed){
                    events.bluetooth("Waking LM…",true);
                    enqueueFrame(buildProtobufRequest(reqId++,encodeWakeup()));
                }else if(ev.phase==3||ev.phase==4){
                    events.bluetooth("Analysing shot…",true);
                }
                if(ev.shot!=null){
                    long now=SystemClock.elapsedRealtime();
                    seenShots.entrySet().removeIf(en->now-en.getValue()>60_000L);
                    if(ev.shotNumber<0||!seenShots.containsKey(ev.shotNumber)){
                        if(ev.shotNumber>=0)seenShots.put(ev.shotNumber,now);
                        events.shot(ev.shot,events.club(),events.left());
                    }
                }
            }
        }
    }

    @Override public void stop(String reason){
        if(closed)return;
        closed=true;
        main.removeCallbacksAndMessages(null);
        writeQueue.clear();
        if(picker!=null)picker.dismiss();
        try{
            if(scanner!=null)scanner.stopScan(scanCb);
            if(gatt!=null){gatt.disconnect();gatt.close();}
        }catch(RuntimeException ignored){}
        events.bluetooth(reason,false);
    }
}
