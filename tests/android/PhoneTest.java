package com.rangebook.camera;

import android.app.*;
import android.content.*;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.time.OffsetDateTime;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.LocalDrills.obj;

/** Included only in the independent emulator test package. No network calls. */
public final class PhoneTest extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private interface Attempt {void run() throws Exception;}
    private static void reject(Attempt op)throws Exception{
        try{op.run();throw new AssertionError("Expected rejection");}catch(Exception expected){}
    }
    @Override public void onStart(){
        Bundle results=new Bundle();
        try{
            Context context=getTargetContext();
            check(context.getPackageName().equals("com.rangebook.phoneqa"),"Must run in test sandbox");
            LocalTrainingTest.main(new String[0]);
            UpdateTest.run(context);
            protocols();
            library(context);
            results.putString("result","PHONE_TESTS_PASSED");
            finish(Activity.RESULT_OK,results);
        }catch(Throwable e){
            StringWriter writer=new StringWriter();e.printStackTrace(new PrintWriter(writer));
            results.putString("failure",writer.toString());
            finish(Activity.RESULT_CANCELED,results);
        }
    }
    private static void library(Context c)throws Exception{
        PhoneLibrary lib=new PhoneLibrary(c);
        check(lib.profiles().length()==0,"Use empty test installation");
        int one=lib.profile(0,"First","LH"),two=lib.profile(0,"Second","RH");
        check(lib.limit()==100,"default limit");
        reject(()->lib.profile(0,"first","LH"));
        reject(()->lib.limit(0));
        JSONArray ids=new JSONArray();
        byte[] mp4;
        try(InputStream in=c.getResources().openRawResource(R.raw.fixture);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            byte[] b=new byte[16384];int n;
            while((n=in.read(b))!=-1)bytes.write(b,0,n);
            mp4=bytes.toByteArray();
        }
        lib.request(one,"training",obj("op","start","drill","iron"));
        for(int i=0;i<101;i++){
            String id=UUID.randomUUID().toString().replace("-","");
            ids.put(id);
            File video=lib.file(id);
            Files.write(video.toPath(),mp4);
            JSONObject meta=obj("owner",i==0?two:one,"host",PhoneLibrary.LOCAL,"id",id,"at",OffsetDateTime.now().toString(),
                "fps",120,"lead",1.7,"hand",i==0?"RH":"LH","club","7I","view","Face on",
                "reading",obj("kind","full","speed",52,"spin",4200,"axis",3,"hla",2,"vla",15));
            if(i==55){PhoneLibrary.queue(video,meta);lib.recover();}
            else lib.saved(video,meta);
            if(i==97)lib.saved(video,meta);
        }
        lib.reading(obj("owner",two,"host",PhoneLibrary.LOCAL,"id",UUID.randomUUID().toString().replace("-",""),
            "at",OffsetDateTime.now().toString(),"club","7I","view","Face on","hand","RH",
            "reading",obj("kind","full","speed",50,"spin",4000,"axis",2,"hla",3,"vla",15)));
        check(lib.request(two,"swings",null).getJSONObject("reading").getBoolean("numbersOnly"),"camera-free");
        check(lib.count()==100&&!lib.file(ids.getString(0)).exists()&&lib.file(ids.getString(1)).exists(),"roll off oldest video");
        check(lib.request(two,"training",null).getJSONArray("points").length()==2,"reading survives across golfers");
        check(lib.request(two,"swings",null).getJSONArray("swings").length()==0,"video gone");
        check(lib.request(one,"training",null).getJSONArray("points").length()==100,"retry did not duplicate");
        check(lib.request(one,"training",null).getJSONArray("history").getJSONObject(0).getInt("count")==15,"automatic drill advancement");
        lib.limit(2);
        check(lib.count()==2&&!lib.file(ids.getString(98)).exists()&&lib.file(ids.getString(99)).exists(),"lower limit");
        JSONObject request=obj("op","preview","focus","Balance","clips",new JSONArray().put(
            obj("id",ids.getString(100),"hand","LH","club","7I","view","Face on","impact",1.25)));
        reject(()->lib.request(two,"coach",request));
        JSONObject preview=lib.request(one,"coach",request);
        check(preview.getString("training").isEmpty()&&!preview.getBoolean("connected"),"privacy defaults");
        check(preview.getJSONArray("sheets").getJSONObject(0).getJSONArray("offsets").length()==6,"six frames");
        String body=PhoneCoach.payload(preview).toString();
        check(!body.contains("First")&&!body.contains(ids.getString(100))&&body.contains("input_image"),"no golfer identifier");
        reject(()->lib.request(one,"coach",obj("op","confirm","confirmed",true,"ticket",preview.getString("ticket"))));
        check(lib.request(one,"coach",request.put("useProfile",true)).getString("training").contains("Practice"),"opt-in profile");
        check(lib.request(one,"coach/history",null).getString("advice").contains("median"),"statistical coaching");
        lib.getWritableDatabase().execSQL("INSERT INTO local_reviews VALUES(?,?,?)",
            new Object[]{"rev1",one,obj("id","rev1","focus","Balance","review","Keep tempo steady.","provider","Google Gemini","model","gemini-helium").toString()});
        ByteArrayOutputStream archive=new ByteArrayOutputStream();
        PhoneBackup.write(lib,archive);
        lib.close();
        check(c.deleteDatabase("phone.db"),"reset test library");
        Files.delete(lib.file(ids.getString(100)).toPath());
        Files.delete(lib.file(ids.getString(99)).toPath());
        PhoneLibrary copy=new PhoneLibrary(c);
        reject(()->PhoneBackup.read(copy,new ByteArrayInputStream(Arrays.copyOf(archive.toByteArray(),120))));
        check(copy.profiles().length()==0,"restore rollback");
        PhoneBackup.read(copy,new ByteArrayInputStream(archive.toByteArray()));
        check(copy.reviews(one).length()==1&&!copy.gemini.ready(),"saved reviews and credentials excluded");
        check(copy.profiles().length()==2&&copy.count()==2&&copy.limit()==2,"restore");
        check(Arrays.equals(mp4,Files.readAllBytes(copy.file(ids.getString(100)).toPath())),"movie intact");
        reject(()->PhoneBackup.read(copy,new ByteArrayInputStream(archive.toByteArray())));
        JSONObject swings=copy.request(one,"swings",null);
        String last=ids.getString(100);
        JSONObject remove=obj("rev",swings.getInt("rev"),"action","delete","keys",new JSONArray().put(last));
        copy.request(one,"swings",remove);
        reject(()->copy.request(one,"swings",remove));
        check(copy.count()==1&&!copy.file(last).exists(),"delete");
        check(copy.request(one,"training",null).getJSONArray("points").length()==99,"delete removes reading");
        copy.close();
    }

    private static void protocols()throws Exception{
        // 1. GeminiAccount thinking_level & token budget checks
        JSONObject ib=GeminiAccount.buildInteractionsBody("gemini-4-hydrogen","Reply with OK.","Ping",null,128,"low");
        JSONObject igc=ib.getJSONObject("generation_config");
        check(igc.getInt("max_output_tokens")>=1024,"interactions token floor");
        check("low".equals(igc.getString("thinking_level")),"interactions thinking_level low");
        JSONObject gb=GeminiAccount.buildGenerateContentBody("Reply with OK.","Ping",null,128,"low");
        JSONObject ggc=gb.getJSONObject("generationConfig");
        check(ggc.getInt("maxOutputTokens")>=1024,"generateContent token floor");
        check("LOW".equals(ggc.getJSONObject("thinkingConfig").getString("thinkingLevel")),"generateContent thinkingLevel LOW");
        check("OK".equals(GeminiAccount.extractText("{\"steps\":[{\"type\":\"model_output\",\"content\":[{\"type\":\"text\",\"text\":\"OK\"}]}]}")),"extractText steps");
        check("Hi".equals(GeminiAccount.extractText("{\"outputs\":[{\"type\":\"text\",\"text\":\"Hi\"}]}")),"extractText outputs");

        // 2. GarminR10 CRC-16/ARC, COBS, and Protobuf ShotReadout decode
        byte[] vec="123456789".getBytes(StandardCharsets.US_ASCII);
        check(GarminR10.crc16(vec,0,vec.length)==0xBB3D,"Garmin R10 CRC-16/ARC");
        byte[] raw=new byte[]{0x11,0x00,0x22,0x00,0x33};
        byte[] enc=GarminR10.cobsEncode(raw);
        check(Arrays.equals(raw,GarminR10.cobsDecode(enc,0,enc.length)),"Garmin R10 COBS roundtrip");
        // Build synthetic Envelope -> alerts(30) -> notification(3) -> monitor(1001) -> shot(2) -> ball(3) + club(4)
        java.nio.ByteBuffer ball=java.nio.ByteBuffer.allocate(25).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ball.put((byte)((1<<3)|5)).putFloat(13.5f);   // vla
        ball.put((byte)((2<<3)|5)).putFloat(-1.2f);   // hla
        ball.put((byte)((3<<3)|5)).putFloat(65.0f);   // speed m/s
        ball.put((byte)((4<<3)|5)).putFloat(4.5f);    // spin_tilt (R10 negated -> -4.5 axis)
        ball.put((byte)((5<<3)|5)).putFloat(2400f);   // spin rpm
        java.nio.ByteBuffer club=java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        club.put((byte)((1<<3)|5)).putFloat(45.0f);   // club head speed m/s
        club.put((byte)((2<<3)|5)).putFloat(1.5f);    // face
        club.put((byte)((3<<3)|5)).putFloat(-2.5f);   // path
        club.put((byte)((4<<3)|5)).putFloat(2.0f);    // attack
        ByteArrayOutputStream shot=new ByteArrayOutputStream();
        shot.write(0x08);shot.write(7); // shot_number=7
        shot.write(0x10);shot.write(1); // kind=REGULAR
        shot.write((3<<3)|2);shot.write(ball.array().length);shot.write(ball.array());
        shot.write((4<<3)|2);shot.write(club.array().length);shot.write(club.array());
        ByteArrayOutputStream report=new ByteArrayOutputStream();
        report.write((2<<3)|2);report.write(shot.size());report.write(shot.toByteArray());
        ByteArrayOutputStream notif=new ByteArrayOutputStream();
        // field 1001 wire type 2: (1001<<3)|2 = 8010 = 0xCA 0x3E
        notif.write(0xCA);notif.write(0x3E);notif.write(report.size());notif.write(report.toByteArray());
        ByteArrayOutputStream alerts=new ByteArrayOutputStream();
        alerts.write((3<<3)|2);alerts.write(notif.size());alerts.write(notif.toByteArray());
        ByteArrayOutputStream env=new ByteArrayOutputStream();
        // field 30 wire type 2: (30<<3)|2 = 242 -> 2-byte varint 0xF2 0x01
        env.write(0xF2);env.write(0x01);env.write(alerts.size());env.write(alerts.toByteArray());
        byte[] pb=env.toByteArray();
        GarminR10.DecodedEvent ev=GarminR10.decodeEnvelope(pb,0,pb.length);
        check(ev.shotNumber==7&&ev.shot!=null,"Garmin R10 protobuf shot");
        check(Math.abs(ev.shot.getDouble("speed")-65.0)<0.05&&Math.abs(ev.shot.getDouble("axis")+4.5)<0.05,"Garmin R10 ball fields");
        check(Math.abs(ev.shot.getDouble("faceToPath")-4.0)<0.05&&Math.abs(ev.shot.getDouble("smash")-1.44)<0.02,"Garmin R10 club fields");

        // 3. OpenConnectMonitor JSON parser
        String oc="{\"DeviceID\":\"MLM2PRO\",\"BallData\":{\"Speed\":145.0,\"VLA\":13.2,\"HLA\":1.4,\"TotalSpin\":2500,\"SpinAxis\":-6.5},"
            +"\"ClubData\":{\"Speed\":100.0,\"AngleOfAttack\":2.1,\"Path\":-3.0,\"FaceToTarget\":-1.0,\"Loft\":11.5}}";
        JSONObject ocShot=OpenConnectMonitor.parseShotJson(oc);
        check(ocShot!=null&&"MLM2PRO".equals(ocShot.getString("source")),"OpenConnect source");
        check(Math.abs(ocShot.getDouble("speed")-145.0*0.44704)<0.1&&Math.abs(ocShot.getDouble("faceToPath")-2.0)<0.05,"OpenConnect ball+club");
        check(Math.abs(ocShot.getDouble("smash")-1.45)<0.02,"OpenConnect smash");
        JSONObject bsOnly=OpenConnectMonitor.parseShotJson("{\"BallData\":{\"Speed\":120,\"VLA\":16,\"HLA\":0,\"BackSpin\":5000,\"SideSpin\":-500}}");
        check(bsOnly!=null&&bsOnly.getInt("spin")>5000&&bsOnly.getDouble("axis")<0,"OpenConnect back/side spin");
        check(OpenConnectMonitor.parseShotJson("{\"ShotDataOptions\":{\"ContainsBallData\":false}}")==null,"OpenConnect heartbeat ignored");
    }
}
