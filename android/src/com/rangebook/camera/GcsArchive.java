package com.rangebook.camera;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static com.rangebook.camera.PhoneLibrary.invalid;

/** Zero-dependency Google Cloud Storage archive using AndroidKeyStore AES-GCM and HTTPS streaming. */
final class GcsArchive {
    private static final String ALIAS="rangebook.gcs.v1";
    private static final String AUTH_URL="https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL="https://oauth2.googleapis.com/token";
    private static final String SCOPE="https://www.googleapis.com/auth/devstorage.read_write";
    private static final int B64=Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING;

    interface SyncListener {
        void onSyncUpdate(int uploaded,int remaining,String error);
    }
    interface DownloadListener {
        void onComplete(String error);
    }
    interface AuthListener {
        void onAuthDone(String error);
    }

    private final Context app;
    private final SharedPreferences vault;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile ServerSocket pending;
    private volatile boolean syncing;
    private JSONObject record=new JSONObject();

    GcsArchive(Context context){
        app=context.getApplicationContext();
        vault=app.getSharedPreferences("gcs_archive",Context.MODE_PRIVATE);
        load();
    }

    private synchronized void load(){
        try{
            String blob=vault.getString("cfg",null);
            if(blob!=null){
                byte[] bytes=Base64.decode(blob,B64);
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,bytes,0,12));
                record=new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
            }
        }catch(Exception ignored){record=new JSONObject();}
    }

    private SecretKey key()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    private synchronized void save(JSONObject next)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        ByteArrayOutputStream blob=new ByteArrayOutputStream();
        blob.write(cipher.getIV());
        blob.write(cipher.doFinal(next.toString().getBytes(StandardCharsets.UTF_8)));
        if(!vault.edit().putString("cfg",Base64.encodeToString(blob.toByteArray(),B64)).commit())throw new IOException();
        record=next;
    }

    synchronized String bucket(){return record.optString("bucket","");}
    synchronized String prefix(){return record.optString("prefix",GcsConfig.DEFAULT_PREFIX);}
    synchronized String clientId(){return record.optString("clientId","");}
    synchronized boolean autoArchive(){return configured()&&record.optBoolean("autoArchive",true);}
    synchronized boolean wifiOnly(){return record.optBoolean("wifiOnly",true);}
    synchronized boolean hasRefreshToken(){return !record.optString("refreshToken","").isEmpty();}
    synchronized boolean configured(){
        return !bucket().isEmpty()&&(!record.optString("accessToken","").isEmpty()||hasRefreshToken());
    }
    boolean isSyncing(){return syncing;}
    boolean isSigningIn(){return pending!=null;}

    synchronized void configure(String rawBucket,String rawPrefix,String clientId,String bearerToken,boolean auto,boolean wifi)throws Exception{
        String b=GcsConfig.bucket(rawBucket);
        String p=GcsConfig.prefix(rawPrefix);
        JSONObject next=new JSONObject(record.toString());
        next.put("bucket",b).put("prefix",p).put("autoArchive",auto).put("wifiOnly",wifi);
        if(clientId!=null)next.put("clientId",clientId.trim());
        if(bearerToken!=null&&!bearerToken.trim().isEmpty()){
            next.put("accessToken",bearerToken.trim());
            next.put("expiresAt",0L);
        }
        save(next);
    }

    synchronized void disconnect(){
        cancelSignIn();
        vault.edit().clear().apply();
        record=new JSONObject();
    }

    void cancelSignIn(){
        ServerSocket s=pending;
        pending=null;
        if(s!=null)try{s.close();}catch(IOException ignored){}
    }

    private static String randomToken(){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.encodeToString(bytes,B64);
    }

    private static String form(String... pairs)throws Exception{
        StringJoiner out=new StringJoiner("&");
        for(int i=0;i<pairs.length;i+=2)out.add(pairs[i]+"="+URLEncoder.encode(pairs[i+1],"UTF-8"));
        return out.toString();
    }

    private static HttpsURLConnection open(String url,String method,String bearer,int readTimeout)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(readTimeout);
        if(bearer!=null)c.setRequestProperty("Authorization","Bearer "+bearer);
        return c;
    }

    private static String readBody(InputStream in,int limit)throws IOException{
        if(in==null)return "";
        try(InputStream s=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=s.read(buf))!=-1){
                if(out.size()+n>limit)break;
                out.write(buf,0,n);
            }
            return out.toString("UTF-8");
        }
    }

    void startSignIn(Context ui,String rawBucket,String rawPrefix,String rawClientId,boolean auto,boolean wifi,AuthListener listener){
        String b,p,cid=rawClientId==null?"":rawClientId.trim();
        try{
            b=GcsConfig.bucket(rawBucket);
            p=GcsConfig.prefix(rawPrefix);
        }catch(IllegalArgumentException e){listener.onAuthDone(e.getMessage());return;}
        if(cid.isEmpty()){listener.onAuthDone("Enter your Google OAuth Desktop/Installed Client ID.");return;}
        cancelSignIn();
        worker.execute(()->{
            ServerSocket server=null;
            try{
                server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
                server.setSoTimeout(180000);
                pending=server;
                int port=server.getLocalPort();
                String redirect="http://127.0.0.1:"+port+"/callback";
                String verifier=randomToken(),state=randomToken();
                String challenge=Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)),B64);
                String url=AUTH_URL+"?"+form(
                    "client_id",cid,"redirect_uri",redirect,"response_type","code",
                    "scope",SCOPE,"access_type","offline","prompt","consent",
                    "code_challenge",challenge,"code_challenge_method","S256","state",state);
                Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ui.startActivity(intent);

                String code=null,returnedState=null,authError=null;
                try(Socket sock=server.accept()){
                    sock.setSoTimeout(10000);
                    BufferedReader r=new BufferedReader(new InputStreamReader(sock.getInputStream(),StandardCharsets.US_ASCII));
                    String line=r.readLine();
                    if(line!=null&&line.startsWith("GET ")){
                        String target=line.split(" ")[1];
                        Uri parsed=Uri.parse("http://127.0.0.1"+target);
                        code=parsed.getQueryParameter("code");
                        returnedState=parsed.getQueryParameter("state");
                        authError=parsed.getQueryParameter("error");
                    }
                    String html="<html><body style='font-family:sans-serif;padding:24px'><h3>Rangebook</h3><p>"+
                        (code!=null?"Google Cloud Storage connected. Return to Rangebook.":"Sign-in cancelled. Return to Rangebook.")+"</p></body></html>";
                    OutputStream out=sock.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n"+html).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                if(authError!=null)throw invalid("Google sign-in declined ("+authError+").");
                if(code==null||!state.equals(returnedState))throw invalid("Sign-in state mismatch. Try again.");

                String body=form("grant_type","authorization_code","code",code,"client_id",cid,
                    "redirect_uri",redirect,"code_verifier",verifier);
                HttpsURLConnection c=open(TOKEN_URL,"POST",null,20000);
                JSONObject tok;
                try{
                    byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(bytes.length);
                    c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                    try(OutputStream out=c.getOutputStream()){out.write(bytes);}
                    int status=c.getResponseCode();
                    String resp=readBody(status/100==2?c.getInputStream():c.getErrorStream(),65536);
                    if(status/100!=2)throw invalid("Google token exchange failed (HTTP "+status+").");
                    tok=new JSONObject(resp);
                }finally{c.disconnect();}

                String access=tok.optString("access_token","");
                if(access.isEmpty())throw invalid("No access token returned by Google.");
                long expiresAt=System.currentTimeMillis()+Math.max(60,tok.optLong("expires_in",3600))*1000L;
                synchronized(this){
                    JSONObject next=new JSONObject(record.toString());
                    next.put("bucket",b).put("prefix",p).put("clientId",cid)
                        .put("autoArchive",auto).put("wifiOnly",wifi)
                        .put("accessToken",access).put("expiresAt",expiresAt);
                    if(!tok.optString("refresh_token","").isEmpty())next.put("refreshToken",tok.getString("refresh_token"));
                    save(next);
                }
                listener.onAuthDone(null);
            }catch(Exception e){
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Google sign-in timed out or failed.";
                listener.onAuthDone(msg);
            }finally{
                if(pending==server)pending=null;
                if(server!=null)try{server.close();}catch(IOException ignored){}
            }
        });
    }

    private String ensureToken()throws Exception{
        String token,refresh,cid;
        long expiresAt;
        synchronized(this){
            token=record.optString("accessToken","");
            refresh=record.optString("refreshToken","");
            cid=record.optString("clientId","");
            expiresAt=record.optLong("expiresAt",0L);
        }
        if(!token.isEmpty()&&(refresh.isEmpty()||expiresAt==0L||expiresAt>System.currentTimeMillis()+60_000L)){
            return token;
        }
        if(refresh.isEmpty()||cid.isEmpty()){
            if(!token.isEmpty())return token;
            throw invalid("Cloud archive not signed in. Open Settings → Cloud archive.");
        }
        String body=form("grant_type","refresh_token","refresh_token",refresh,"client_id",cid);
        HttpsURLConnection c=open(TOKEN_URL,"POST",null,20000);
        try{
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(bytes.length);
            c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int status=c.getResponseCode();
            String resp=readBody(status/100==2?c.getInputStream():c.getErrorStream(),65536);
            if(status/100!=2)throw invalid("Google sign-in expired (HTTP "+status+"). Sign in again in Settings.");
            JSONObject tok=new JSONObject(resp);
            String fresh=tok.getString("access_token");
            long nextExp=System.currentTimeMillis()+Math.max(60,tok.optLong("expires_in",3600))*1000L;
            synchronized(this){
                JSONObject next=new JSONObject(record.toString());
                next.put("accessToken",fresh).put("expiresAt",nextExp);
                save(next);
            }
            return fresh;
        }finally{c.disconnect();}
    }

    private boolean networkAllowed(){
        ConnectivityManager cm=app.getSystemService(ConnectivityManager.class);
        if(cm==null)return true;
        Network net=cm.getActiveNetwork();
        if(net==null)return false;
        NetworkCapabilities caps=cm.getNetworkCapabilities(net);
        if(caps==null||!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))return false;
        return !wifiOnly()||caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    void testConnection(AuthListener listener){
        worker.execute(()->{
            try{
                if(!configured())throw invalid("Configure a bucket and credentials first.");
                String token=ensureToken();
                HttpsURLConnection c=open(GcsConfig.bucketUrl(bucket()),"GET",token,15000);
                try{
                    int status=c.getResponseCode();
                    if(status==200){listener.onAuthDone(null);return;}
                    if(status==401)throw invalid("Access token expired or invalid (HTTP 401).");
                    if(status==403)throw invalid("Access denied to bucket '"+bucket()+"' (HTTP 403). Check IAM permissions.");
                    if(status==404)throw invalid("Bucket '"+bucket()+"' not found (HTTP 404).");
                    throw invalid("Google Cloud Storage returned HTTP "+status+".");
                }finally{c.disconnect();}
            }catch(Exception e){
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Could not reach Google Cloud Storage. Check internet connection.";
                listener.onAuthDone(msg);
            }
        });
    }

    void sync(PhoneLibrary lib,boolean manual,SyncListener listener){
        if(!configured())return;
        if(!manual&&!autoArchive())return;
        if(syncing)return;
        syncing=true;
        worker.execute(()->{
            int uploaded=0;
            String error=null;
            try{
                if(!networkAllowed()){
                    error=manual?(wifiOnly()?"Waiting for Wi-Fi (change in Cloud archive settings).":"No internet connection."):null;
                    return;
                }
                List<String[]> items=lib.unarchived();
                if(items.isEmpty())return;
                String b=bucket(),p=prefix();
                for(String[] item:items){
                    String id=item[0];
                    int ownerId=Integer.parseInt(item[1]);
                    File file=lib.file(id);
                    if(!file.isFile()||file.length()<8)continue;
                    String objectName=GcsConfig.objectName(p,ownerId,id);
                    String token=ensureToken();
                    HttpsURLConnection c=open(GcsConfig.uploadUrl(b,objectName),"POST",token,90000);
                    try{
                        c.setDoOutput(true);
                        c.setFixedLengthStreamingMode(file.length());
                        c.setRequestProperty("Content-Type","video/mp4");
                        try(InputStream in=new FileInputStream(file);OutputStream out=c.getOutputStream()){
                            byte[] buf=new byte[65536];
                            int n;
                            while((n=in.read(buf))!=-1)out.write(buf,0,n);
                        }
                        int status=c.getResponseCode();
                        if(status/100!=2){
                            if(status==401)throw invalid("Cloud token expired (HTTP 401). Sign in again in Settings.");
                            if(status==403)throw invalid("Permission denied writing to bucket (HTTP 403).");
                            throw invalid("Upload failed (HTTP "+status+").");
                        }
                    }finally{c.disconnect();}
                    lib.markArchived(id,objectName);
                    uploaded++;
                }
            }catch(Exception e){
                error=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Cloud archive paused. Check connection and retry.";
            }finally{
                syncing=false;
                int remaining=lib.pendingArchiveCount();
                if(listener!=null)listener.onSyncUpdate(uploaded,remaining,error);
            }
        });
    }

    void download(PhoneLibrary lib,String id,String objectName,DownloadListener listener){
        worker.execute(()->{
            File temp=null;
            try{
                if(!configured())throw invalid("Configure Google Cloud Storage in Settings to restore archived videos.");
                if(objectName==null||objectName.isEmpty())throw invalid("Missing cloud object reference.");
                String token=ensureToken();
                HttpsURLConnection c=open(GcsConfig.downloadUrl(bucket(),objectName),"GET",token,90000);
                try{
                    int status=c.getResponseCode();
                    if(status==401)throw invalid("Cloud token expired (HTTP 401). Sign in again in Settings.");
                    if(status==404)throw invalid("Archived video not found in bucket (HTTP 404).");
                    if(status/100!=2)throw invalid("Download failed (HTTP "+status+").");
                    temp=File.createTempFile("gcs-restore-",".mp4",lib.folder);
                    try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(temp)){
                        byte[] buf=new byte[65536];
                        int n;
                        while((n=in.read(buf))!=-1)out.write(buf,0,n);
                    }
                }finally{c.disconnect();}
                if(temp.length()<8)throw invalid("Downloaded video was empty.");
                lib.restoreVideo(id,temp);
                temp=null;
                listener.onComplete(null);
            }catch(Exception e){
                if(temp!=null)temp.delete();
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Could not download video from Google Cloud Storage.";
                listener.onComplete(msg);
            }
        });
    }
}
