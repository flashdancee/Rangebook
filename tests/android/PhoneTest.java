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
            auth();
            UpdateTest.run(context);
            library(context);
            results.putString("result","PHONE_TESTS_PASSED");
            finish(Activity.RESULT_OK,results);
        }catch(Throwable e){
            StringWriter writer=new StringWriter();e.printStackTrace(new PrintWriter(writer));
            results.putString("failure",writer.toString());
            finish(Activity.RESULT_CANCELED,results);
        }
    }
    private static String encode(byte[] value){return Base64.encodeToString(value,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE);}
    private static void auth()throws Exception{
        String addr="127.0.0.1:5555",line="GET /auth/callback?state=test&code=demo&client_id=oaiapp_test HTTP/1.1";
        check("oaiapp_test demo".equals(PlanAccount.callback(line,addr,addr,"test","dynamic_agent_client")),"dynamic client");
        check(PlanAccount.callback(line,addr,addr,"wrong","dynamic_agent_client")==null,"state");
        check(PlanAccount.callback(line,addr,addr,"test","another")==null,"registration");
        check(PlanAccount.callback(line,"other",addr,"test","dynamic_agent_client")==null,"host");
        String stream="data: {\"type\":\"response.output_text.delta\",\"delta\":\"Sample advice\"}\n";
        reject(()->PlanAccount.readReview(new BufferedReader(new StringReader(stream))));
        check(PlanAccount.readReview(new BufferedReader(new StringReader(stream+"data: {\"type\":\"response.completed\"}\n"))).equals("Sample advice"),"complete response");
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair keys=gen.generateKeyPair();
        RSAPublicKey pub=(RSAPublicKey)keys.getPublic();
        JSONArray jwks=new JSONArray().put(obj("kty","RSA","kid","one","n",encode(pub.getModulus().toByteArray()),"e",encode(pub.getPublicExponent().toByteArray())));
        String data=encode(obj("alg","RS256","kid","one").toString().getBytes(StandardCharsets.UTF_8))+"."+
            encode(obj("iss","https://auth.openai.com","nonce","challenge","exp",300,"aud","client","sub","subject").toString().getBytes(StandardCharsets.UTF_8));
        Signature signer=Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());signer.update(data.getBytes(StandardCharsets.US_ASCII));
        String jwt=data+"."+encode(signer.sign());
        check(PlanAccount.verify(jwt,"client","challenge",jwks,200).getString("sub").equals("subject"),"ID token");
        reject(()->PlanAccount.verify(jwt,"client","different",jwks,200));
        reject(()->PlanAccount.verify(jwt,"client","challenge",jwks,300));
        reject(()->PlanAccount.verify(jwt,"other","challenge",jwks,200));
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
        new TestPlan().run(c,lib,one,request);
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
        check(copy.reviews(one).length()==1&&!copy.account.ready(),"saved reviews and credentials excluded");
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
}
