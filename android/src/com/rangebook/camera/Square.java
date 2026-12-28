package com.rangebook.camera;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.*;
import org.json.JSONObject;
import java.nio.*;
import java.util.*;

/** Square Home. Keep protocol, units and timing aligned with web/square.js. */
@SuppressLint("MissingPermission")
final class Square extends BluetoothGattCallback {
    private static UUID id(String code){return UUID.fromString("8660"+code+"-6b7e-439a-bdd1-489a3213e9bb");}
    private static final UUID SERVICE=id("1001"), COMMAND=id("2101"), DATA=id("2102");
    private static final UUID CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final String[] CLUBS="DR 3W 5W 7W 4I 5I 6I 7I 8I 9I PW GW SW LW PT".split(" ");
    static final int[][] CODES={{2,4},{3,5},{5,5},{7,5},{4,6},{5,6},{6,6},{7,6},{8,6},{9,6},{10,6},{11,6},{12,6},{11,6},{1,7}};

    static JSONObject decode(byte[] data){
        if(data.length<9 || data[0]!=0x11 || data[1]!=2)return null;
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        double speed=b.getShort(3)/100.,vla=b.getShort(5)/100.,hla=b.getShort(7)/100.;
        if(speed<=0||speed>110||Math.abs(vla)>90||Math.abs(hla)>90)return null;
        try{
            JSONObject result=new JSONObject().put("speed",speed).put("vla",vla).put("hla",hla);
            if(data[2]==0x13 && speed<=15)return result.put("kind","putt");
            if(data[2]!=0x37 || data.length<17)return null;
            int spin=b.getShort(9);
            double axis=-b.getShort(11)/100.;
            if(spin<0||spin>20000||Math.abs(axis)>180)return null;
            return result.put("kind","full").put("spin",spin).put("axis",axis)
                .put("back",b.getShort(13)).put("side",b.getShort(15));
        }catch(Exception e){return null;}
    }

    /** Decodes Square BLE 0x07 club-sticker metrics packet (19 bytes, answering 0x87). */
    static JSONObject decodeClub(byte[] data){
        if(data==null || data.length<19 || data[0]!=0x11 || data[1]!=0x07)return null;
        int mask=data[2]&0xff;
        if(mask==0)return null;
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        String[] names={"path","face","attack","loft","impactH","impactV","clubSpeed","smash"};
        try{
            JSONObject club=new JSONObject();
            for(int i=0;i<names.length;i++){
                if((mask&(1<<i))==0)continue;
                short raw=b.getShort(3+i*2);
                if(raw==-1)continue; // 0xFFFF sentinel = unmeasured
                club.put(names[i],raw/100.);
            }
            if(club.has("path")&&club.has("face")){
                double ftp=Math.round((club.getDouble("face")-club.getDouble("path"))*100.)/100.;
                club.put("faceToPath",ftp);
            }
            return club.length()>0?club:null;
        }catch(Exception e){return null;}
    }

    /** Decodes unsolicited Square BLE 0x91 battery notification (0-100, or -1 if unknown/external power). */
    static int decodeBattery(byte[] data){
        if(data==null || data.length<3 || (data[0]&0xff)!=0x91)return -1;
        int level=data[1]&0xff,state=data[2]&0xff;
        if(state==4||state==5||level>100)return -1;
        return level;
    }

    interface Events {
        void bluetooth(String state,boolean connected);
        void shot(JSONObject data,int club,boolean left);
        void battery(int percent);
        void paired(String address,String name);
        int club();
        boolean left();
    }
    private final Events events;
    private final Activity activity;
    private final Handler main=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic command;
    private final List<BluetoothDevice> devices=new ArrayList<>();
    private AlertDialog picker;
    private int sequence,applied=-1;
    private boolean closed,left,first=true;
    private long nextHeartbeat,rearm,lastAt;
    private String last="";
    private Runnable next;
    private JSONObject pendingShot;
    private int pendingClub=-1;
    private boolean pendingLeft,pendingClubQuery;
    private final Runnable emitPending=this::flushPendingShot;
    private final Runnable timeout=()->stop("Square timed out. Close other Square apps and retry.");

    Square(Activity activity,Events events){this.activity=activity;this.events=events;}
    void scan(){scan(null);}
    void scan(String savedAddress){
        try{
            BluetoothAdapter adapter=activity.getSystemService(BluetoothManager.class).getAdapter();
            if(adapter==null){
                stop("Turn Bluetooth on, then try again.");return;
            }
            if(savedAddress!=null&&!savedAddress.isEmpty()&&BluetoothAdapter.checkBluetoothAddress(savedAddress)){
                events.bluetooth("Reconnecting to Square…",true);
                main.postDelayed(timeout,14000);
                try{
                    BluetoothDevice d=adapter.getRemoteDevice(savedAddress);
                    gatt=d.connectGatt(activity,false,this,BluetoothDevice.TRANSPORT_LE);
                    return;
                }catch(RuntimeException ignored){
                    main.removeCallbacks(timeout);
                }
            }
            events.bluetooth("Searching for Square…",true);
            if((scanner=adapter.getBluetoothLeScanner())==null){
                stop("Turn Bluetooth on, then try again.");return;
            }
            scanner.startScan(results);
            main.postDelayed(this::choose,4500);
        }catch(RuntimeException e){stop("Allow Nearby devices and turn on Bluetooth.");}
    }

    private final ScanCallback results=new ScanCallback(){
        public void onScanFailed(int error){main.post(()->stop("Bluetooth scan failed. Try again."));}
        public void onScanResult(int type,ScanResult result){
            ScanRecord record=result.getScanRecord();
            if(closed||record==null)return;
            String name=String.valueOf(record.getDeviceName()).toLowerCase(Locale.ROOT);
            if(name.matches("(square|sqg|sgo|bluez).*") ||
               (record.getServiceUuids()!=null && record.getServiceUuids().contains(new ParcelUuid(SERVICE)))){
                BluetoothDevice d=result.getDevice();
                if(!devices.contains(d))devices.add(d);
            }
        }
    };
    private void choose(){
        if(closed)return;
        try{
            scanner.stopScan(results);
            scanner=null;
            if(devices.isEmpty()){stop("No Square found. Check power and disconnect other apps.");return;}
            String[] names=new String[devices.size()];
            for(int i=0;i<names.length;i++){
                BluetoothDevice d=devices.get(i);
                names[i]=(d.getName()==null?"Square":d.getName())+"   ·   "+d.getAddress().substring(12);
            }
            picker=new AlertDialog.Builder(activity).setTitle("Connect to Square").setItems(names,(dialog,index)->{
                events.bluetooth("Connecting…",true);
                main.postDelayed(timeout,18000);
                try{gatt=devices.get(index).connectGatt(activity,false,this,BluetoothDevice.TRANSPORT_LE);}
                catch(RuntimeException e){stop("Connection failed. Try again.");}
            }).setOnCancelListener(d->stop("Square disconnected")).show();
        }catch(RuntimeException e){stop("Unable to scan. Check Bluetooth permissions.");}
    }
    private void dispatch(Runnable r){
        main.post(()->{
            if(closed)return;
            try{r.run();}catch(RuntimeException e){stop("Square connection failed. Reconnect to try again.");}
        });
    }
    public void onConnectionStateChange(BluetoothGatt g,int status,int state){
        dispatch(()->{
            if(status!=0||state!=BluetoothProfile.STATE_CONNECTED||!g.discoverServices())stop("Square disconnected");
        });
    }
    public void onServicesDiscovered(BluetoothGatt g,int status){
        dispatch(()->{
            BluetoothGattService service=g.getService(SERVICE);
            if(status!=0||service==null){stop("Square service unavailable");return;}
            command=service.getCharacteristic(COMMAND);
            BluetoothGattCharacteristic data=service.getCharacteristic(DATA);
            if(command==null||data==null||!g.setCharacteristicNotification(data,true)){
                stop("Square notifications unavailable");return;
            }
            BluetoothGattDescriptor descriptor=data.getDescriptor(CCC);
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if(!g.writeDescriptor(descriptor)){stop("Square setup failed");return;}
            BluetoothDevice dev=g.getDevice();
            if(dev!=null&&dev.getAddress()!=null)events.paired(dev.getAddress(),dev.getName()==null?"Square":dev.getName());
        });
    }
    public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
        dispatch(()->{
            if(status!=0){stop("Square setup failed");return;}
            beat(()->main.postDelayed(this::drive,2000));
        });
    }
    public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        dispatch(()->{
            main.removeCallbacks(timeout);
            if(next==null)return; // fire-and-forget (e.g. 0x87 club metrics query)
            if(status!=0){stop("Square write failed");return;}
            Runnable done=next;
            next=null;
            done.run();
            if(pendingClubQuery&&next==null){
                pendingClubQuery=false;
                requestClubMetrics();
            }
        });
    }
    public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
        byte[] value=c.getValue().clone();
        dispatch(()->notifyData(value));
    }
    public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
        dispatch(()->notifyData(value));
    }
    private void notifyData(byte[] data){
        int batt=decodeBattery(data);
        if(batt>=0){events.battery(batt);return;}
        if(applied<0)return;
        if(data.length>=5 && data[0]==0x11 && data[1]==1){
            if(rearm==0)events.bluetooth((data[3]==1||data[3]==2)&&data[4]==1?"Square ready":"Waiting for ball",true);
            return;
        }
        if(data.length>=19 && data[0]==0x11 && data[1]==0x07){
            if(pendingShot!=null){
                JSONObject club=decodeClub(data);
                if(club!=null){
                    Iterator<String> keys=club.keys();
                    while(keys.hasNext()){
                        String k=keys.next();
                        try{pendingShot.put(k,club.get(k));}catch(Exception ignored){}
                    }
                }
                flushPendingShot();
            }
            return;
        }
        JSONObject reading=decode(data);
        long now=SystemClock.elapsedRealtime();
        if(reading==null || (last.equals(reading.toString()) && now-lastAt<3000))return;
        flushPendingShot();
        last=reading.toString();
        lastAt=now;
        rearm=now+3000;
        events.bluetooth("Square rearming…",true);
        pendingShot=reading;
        pendingClub=applied;
        pendingLeft=left;
        requestClubMetrics();
        main.postDelayed(emitPending,450);
    }
    private void requestClubMetrics(){
        if(closed||gatt==null||command==null)return;
        if(next!=null){pendingClubQuery=true;return;}
        try{
            byte[] packet=new byte[]{0x11,(byte)0x87,(byte)(sequence++),0,0,0,0,0,0};
            command.setWriteType((command.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0?
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            command.setValue(packet);
            gatt.writeCharacteristic(command);
        }catch(RuntimeException ignored){}
    }
    private void flushPendingShot(){
        main.removeCallbacks(emitPending);
        if(pendingShot==null)return;
        JSONObject shot=pendingShot;
        int club=pendingClub;
        boolean hand=pendingLeft;
        pendingShot=null;
        events.shot(shot,club,hand);
    }
    private void write(int op,Runnable done,int... body){
        if(closed)return;
        byte[] packet=new byte[body.length+3];
        packet[0]=0x11;
        packet[1]=(byte)op;
        packet[2]=(byte)(sequence++);
        for(int i=0;i<body.length;i++)packet[i+3]=(byte)body[i];
        main.removeCallbacks(timeout);
        main.postDelayed(timeout,8000);
        next=done;
        command.setWriteType((command.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)!=0?
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        command.setValue(packet);
        if(!gatt.writeCharacteristic(command))stop("Square command failed");
    }
    private void beat(Runnable done){
        nextHeartbeat=SystemClock.elapsedRealtime()+5000;
        write(0x83,done,0,0,0,0,0);
    }
    private void drive(){dispatch(()->{
        long now=SystemClock.elapsedRealtime();
        int wanted=events.club();
        boolean hand=events.left();
        if(now>=nextHeartbeat)beat(this::drive);
        else if(applied!=wanted||left!=hand){
            events.bluetooth("Setting "+CLUBS[wanted]+"…",true);
            applied=-1;
            rearm=0;
            int[] code=CODES[wanted];
            write(0x81,()->write(0x82,()->main.postDelayed(()->{
                first=false;
                if(wanted==events.club() && hand==events.left()){
                    applied=wanted;
                    left=hand;
                    rearm=1;
                }
                drive();
            },first?3000:500),code[0],code[1],hand?1:0,0,0,0),0,0x11,0,0,0,0);
        }else if(rearm>0 && now>=rearm){
            rearm=0;
            events.bluetooth("Waiting for ball",true);
            write(0x81,this::drive,1,0x11,0,0,0,0);
        }else main.postDelayed(this::drive,180);
    });}
    void stop(String text){
        if(closed)return;
        flushPendingShot();
        closed=true;
        main.removeCallbacksAndMessages(null);
        if(picker!=null)picker.dismiss();
        try{
            if(scanner!=null)scanner.stopScan(results);
            if(gatt!=null){
                if(command!=null && next==null){
                    command.setValue(new byte[]{0x11,(byte)0x81,(byte)sequence,0,0x11,0,0,0,0});
                    gatt.writeCharacteristic(command);
                }
                new Handler(Looper.getMainLooper()).postDelayed(()->{
                    try{gatt.disconnect();gatt.close();}catch(RuntimeException ignored){}
                },350);
            }
        }catch(RuntimeException ignored){}
        events.bluetooth(text,false);
    }
}
