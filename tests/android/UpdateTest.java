package com.rangebook.camera;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static com.rangebook.camera.LocalDrills.obj;

/** Offline release API contract. No GitHub traffic or production signing material. */
final class UpdateTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError("Update contract");}
    private interface Attempt { void run()throws Exception; }
    private static void reject(Attempt action)throws Exception{
        try{action.run();throw new AssertionError("Expected rejection");}
        catch(IOException|JSONException expected){}
    }
    private static final String TAG="android-v4.2-b"+(Defaults.BUILD+1);
    private static final String APK="https://github.com/flashdancee/Rangebook/releases/download/"+TAG+"/Rangebook.apk";
    private static final String REDIRECT="https://release-assets.githubusercontent.com/example?signature=example";
    private static JSONObject asset(){
        return obj("state","uploaded","name","Rangebook.apk","size",3,"browser_download_url",APK,
            "digest","sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
    private static JSONObject release(JSONObject asset){
        return obj("tag_name",TAG,"draft",false,"prerelease",false,"assets",new JSONArray().put(asset));
    }
    private static HttpsURLConnection reply(URL url,int status,String location,String payload){
        return new HttpsURLConnection(url){
            public void connect(){}
            public void disconnect(){}
            public boolean usingProxy(){return false;}
            public String getCipherSuite(){return "QA";}
            public Certificate[] getLocalCertificates(){return null;}
            public Certificate[] getServerCertificates(){return null;}
            public String getHeaderField(String key){return "Location".equals(key)?location:null;}
            public long getContentLengthLong(){return -1;}
            public int getResponseCode(){
                check(!getInstanceFollowRedirects()&&getRequestProperty("Authorization")==null&&getRequestProperty("Cookie")==null);
                check("GET".equals(getRequestMethod())&&"Rangebook-Android".equals(getRequestProperty("User-Agent")));
                return status;
            }
            public InputStream getInputStream()throws IOException{return new ByteArrayInputStream(payload.getBytes("UTF-8"));}
        };
    }
    static void run(Context c)throws Exception{
        long day=86400000;
        check(AppUpdates.due(day,0)&&AppUpdates.due(day+1,1)&&!AppUpdates.due(day,1)&&AppUpdates.due(day,day+1));
        GitHubRelease.Connect network=url->{
            if(url.toString().equals(GitHubRelease.LATEST))return reply(url,200,null,release(asset()).toString());
            if(url.toString().equals(APK))return reply(url,302,REDIRECT,null);
            check(url.toString().equals(REDIRECT));return reply(url,200,null,"abc");
        };
        GitHubRelease r=GitHubRelease.latest(network);
        check(r.build==Defaults.BUILD+1&&"4.2".equals(r.version));
        check("abc".equals(new String(r.download(network),"UTF-8")));
        for(int code:new int[]{403,404,429,503})reject(()->GitHubRelease.latest(u->reply(u,code,null,"{}")));
        reject(()->GitHubRelease.latest(u->reply(u,302,REDIRECT,null)));
        for(String key:new String[]{"draft","prerelease"})reject(()->GitHubRelease.parse(release(asset()).put(key,true)));
        reject(()->GitHubRelease.parse(release(asset()).put("tag_name","android-v4.1-b0")));
        reject(()->GitHubRelease.parse(release(asset()).put("assets",new JSONArray().put(asset()).put(asset()))));
        reject(()->GitHubRelease.parse(release(asset().put("name","Other.apk"))));
        reject(()->GitHubRelease.parse(release(asset().put("browser_download_url",APK+"?ref=other"))));
        reject(()->GitHubRelease.parse(release(asset().put("digest",JSONObject.NULL))));
        reject(()->GitHubRelease.parse(release(asset().put("size",GitHubRelease.MAX_BYTES+1))));
        reject(()->GitHubRelease.parse(release(asset().put("state","starter"))));
        for(int build:new int[]{Defaults.BUILD,Defaults.BUILD-1}){
            String older="android-v4.1-b"+build;
            GitHubRelease old=GitHubRelease.parse(release(asset().put("browser_download_url",APK.replace(TAG,older))).put("tag_name",older));
            reject(()->old.download(url->{throw new AssertionError("Reinstall or downgrade");}));
        }
        for(String payload:new String[]{"ab","abd","abcd"})reject(()->r.download(u->reply(u,200,null,payload)));
        for(String redirect:new String[]{null,"http://release-assets.githubusercontent.com/test",REDIRECT.replace(".com/",".com.example/"),
                "https://u@objects.githubusercontent.com/test","https://example.org/asset","https://127.0.0.1/",
                REDIRECT.replace(".com/",".com:443/")})
            reject(()->r.download(u->{check(u.toString().equals(APK));return reply(u,302,redirect,null);}));
        reject(()->r.download(u->reply(u,302,REDIRECT,null)));
        reject(()->r.verify(c,new File(c.getApplicationInfo().sourceDir)));
        reject(()->r.verify(c,new File(c.getCacheDir(),"missing.apk")));
    }
}
