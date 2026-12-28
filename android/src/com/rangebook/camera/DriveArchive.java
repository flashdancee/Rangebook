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

/** Zero-dependency Google Drive v3 archive (drive.file scope) using Android OAuth PKCE and AndroidKeyStore AES-GCM. */
final class DriveArchive {
    private static final String ALIAS="rangebook.drive.v1";
    private static final String AUTH_URL="https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL="https://oauth2.googleapis.com/token";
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
    private volatile boolean syncing;
    private volatile AuthListener pendingListener;
    private JSONObject record=new JSONObject();

    DriveArchive(Context context){
        app=context.getApplicationContext();
        vault=app.getSharedPreferences("drive_archive",Context.MODE_PRIVATE);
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

    synchronized String folderName(){return record.optString("folderName",DriveConfig.DEFAULT_FOLDER);}
    synchronized String email(){return record.optString("email","");}
    synchronized String clientId(){return Defaults.GOOGLE_CLIENT_ID;}
    synchronized boolean autoArchive(){return configured()&&record.optBoolean("autoArchive",true);}
    synchronized boolean wifiOnly(){return record.optBoolean("wifiOnly",true);}
    synchronized boolean hasRefreshToken(){return !record.optString("refreshToken","").isEmpty();}
    synchronized boolean configured(){
        return !record.optString("accessToken","").isEmpty()||hasRefreshToken();
    }
    boolean isSyncing(){return syncing;}

    synchronized void saveSettings(String rawFolder,boolean auto,boolean wifi)throws Exception{
        String folder=DriveConfig.folderName(rawFolder);
        JSONObject next=new JSONObject(record.toString());
        if(!folder.equals(record.optString("folderName",DriveConfig.DEFAULT_FOLDER))){
            next.remove("folderId");
        }
        next.put("folderName",folder).put("autoArchive",auto).put("wifiOnly",wifi);
        save(next);
    }

    synchronized void disconnect(){
        pendingListener=null;
        vault.edit().clear().apply();
        record=new JSONObject();
    }

    void cancelSignIn(){pendingListener=null;}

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

    void startSignIn(Context ui,String rawFolder,boolean auto,boolean wifi,AuthListener listener){
        String cid=clientId();
        if(cid.isEmpty()){listener.onAuthDone("Google Drive OAuth is not configured in this build.");return;}
        String folder,redirect;
        try{
            folder=DriveConfig.folderName(rawFolder);
            redirect=DriveConfig.redirectUri(cid);
        }catch(IllegalArgumentException e){listener.onAuthDone(e.getMessage());return;}

        try{
            String verifier=randomToken(),state=randomToken();
            String challenge=Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)),B64);
            synchronized(this){
                JSONObject next=new JSONObject(record.toString());
                next.put("pendingVerifier",verifier)
                    .put("pendingState",state)
                    .put("pendingFolder",folder)
                    .put("pendingAuto",auto)
                    .put("pendingWifi",wifi);
                save(next);
            }
            pendingListener=listener;
            String url=AUTH_URL+"?"+form(
                "client_id",cid,"redirect_uri",redirect,"response_type","code",
                "scope",DriveConfig.SCOPE,"access_type","offline","prompt","consent",
                "code_challenge",challenge,"code_challenge_method","S256","state",state);
            Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ui.startActivity(intent);
        }catch(Exception e){
            pendingListener=null;
            listener.onAuthDone("Could not open browser for Google sign-in.");
        }
    }

    /** Handles the com.googleusercontent.apps.<id>:/oauth2redirect callback delivered to MainActivity. */
    boolean handleRedirect(Uri uri,AuthListener fallbackListener){
        if(uri==null||uri.getScheme()==null)return false;
        String cid=clientId();
        if(cid.isEmpty())return false;
        String expectedScheme;
        try{expectedScheme=DriveConfig.redirectScheme(cid);}
        catch(IllegalArgumentException e){return false;}
        if(!expectedScheme.equals(uri.getScheme())||!"/oauth2redirect".equals(uri.getPath()))return false;

        AuthListener listener=pendingListener!=null?pendingListener:fallbackListener;
        pendingListener=null;
        String code=uri.getQueryParameter("code");
        String returnedState=uri.getQueryParameter("state");
        String authError=uri.getQueryParameter("error");

        worker.execute(()->{
            try{
                if(authError!=null)throw invalid("Google sign-in declined ("+authError+").");
                String verifier,expectedState,folder;
                boolean auto,wifi;
                synchronized(this){
                    verifier=record.optString("pendingVerifier","");
                    expectedState=record.optString("pendingState","");
                    folder=record.optString("pendingFolder",DriveConfig.DEFAULT_FOLDER);
                    auto=record.optBoolean("pendingAuto",true);
                    wifi=record.optBoolean("pendingWifi",true);
                }
                if(code==null||verifier.isEmpty()||expectedState.isEmpty()||!expectedState.equals(returnedState)){
                    throw invalid("Sign-in session expired. Tap Sign in with Google again.");
                }
                String redirect=DriveConfig.redirectUri(cid);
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
                    if(status/100!=2){
                        String detail=extractOAuthError(resp);
                        throw invalid("Google sign-in failed (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
                    }
                    tok=new JSONObject(resp);
                }finally{c.disconnect();}

                String access=tok.optString("access_token","");
                if(access.isEmpty())throw invalid("No access token returned by Google.");
                long expiresAt=System.currentTimeMillis()+Math.max(60,tok.optLong("expires_in",3600))*1000L;
                String accountEmail=fetchEmail(access);
                synchronized(this){
                    JSONObject next=new JSONObject(record.toString());
                    if(!folder.equals(record.optString("folderName",DriveConfig.DEFAULT_FOLDER)))next.remove("folderId");
                    next.remove("pendingVerifier");next.remove("pendingState");
                    next.remove("pendingFolder");next.remove("pendingAuto");next.remove("pendingWifi");
                    next.put("folderName",folder).put("autoArchive",auto).put("wifiOnly",wifi)
                        .put("accessToken",access).put("expiresAt",expiresAt);
                    if(!accountEmail.isEmpty())next.put("email",accountEmail);
                    if(!tok.optString("refresh_token","").isEmpty())next.put("refreshToken",tok.getString("refresh_token"));
                    save(next);
                }
                if(listener!=null)listener.onAuthDone(null);
            }catch(Exception e){
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Google sign-in failed. Check internet connection.";
                if(listener!=null)listener.onAuthDone(msg);
            }
        });
        return true;
    }

    private static String extractOAuthError(String raw){
        try{
            JSONObject o=new JSONObject(raw);
            String desc=o.optString("error_description","");
            return !desc.isEmpty()?desc:o.optString("error","");
        }catch(Exception ignored){return "";}
    }

    private String fetchEmail(String token){
        try{
            HttpsURLConnection c=open(DriveConfig.ABOUT_URL,"GET",token,12000);
            try{
                if(c.getResponseCode()==200){
                    JSONObject about=new JSONObject(readBody(c.getInputStream(),32768));
                    JSONObject user=about.optJSONObject("user");
                    return user!=null?user.optString("emailAddress",""):"";
                }
            }finally{c.disconnect();}
        }catch(Exception ignored){}
        return "";
    }

    private String ensureToken()throws Exception{
        String token,refresh,cid=clientId();
        long expiresAt;
        synchronized(this){
            token=record.optString("accessToken","");
            refresh=record.optString("refreshToken","");
            expiresAt=record.optLong("expiresAt",0L);
        }
        if(!token.isEmpty()&&(refresh.isEmpty()||expiresAt==0L||expiresAt>System.currentTimeMillis()+60_000L)){
            return token;
        }
        if(refresh.isEmpty()||cid.isEmpty()){
            if(!token.isEmpty())return token;
            throw invalid("Google Drive is not connected. Open Settings → Google Drive.");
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
            if(status/100!=2)throw invalid("Google Drive sign-in expired (HTTP "+status+"). Sign in again in Settings.");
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

    private String ensureFolderId(String token)throws Exception{
        String existing,name;
        synchronized(this){
            existing=record.optString("folderId","");
            name=folderName();
        }
        if(!existing.isEmpty())return existing;

        HttpsURLConnection search=open(DriveConfig.findFolderUrl(name),"GET",token,15000);
        try{
            int status=search.getResponseCode();
            String resp=readBody(status/100==2?search.getInputStream():search.getErrorStream(),65536);
            if(status==401)throw invalid("Google Drive sign-in expired (HTTP 401). Sign in again in Settings.");
            if(status/100==2){
                JSONArray files=new JSONObject(resp).optJSONArray("files");
                if(files!=null&&files.length()>0){
                    String id=files.getJSONObject(0).getString("id");
                    cacheFolderId(id);
                    return id;
                }
            }
        }finally{search.disconnect();}

        JSONObject meta=new JSONObject().put("name",name).put("mimeType",DriveConfig.FOLDER_MIME);
        byte[] bytes=meta.toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection create=open(DriveConfig.FILES_URL,"POST",token,15000);
        try{
            create.setDoOutput(true);
            create.setFixedLengthStreamingMode(bytes.length);
            create.setRequestProperty("Content-Type","application/json; charset=UTF-8");
            try(OutputStream out=create.getOutputStream()){out.write(bytes);}
            int status=create.getResponseCode();
            String resp=readBody(status/100==2?create.getInputStream():create.getErrorStream(),65536);
            if(status/100!=2)throw invalid("Couldn’t create Google Drive folder (HTTP "+status+").");
            String id=new JSONObject(resp).getString("id");
            cacheFolderId(id);
            return id;
        }finally{create.disconnect();}
    }

    private static final class FolderMissing extends Exception {}

    private synchronized void clearFolderId()throws Exception{
        JSONObject next=new JSONObject(record.toString());
        next.remove("folderId");
        save(next);
    }

    private synchronized void cacheFolderId(String id)throws Exception{
        JSONObject next=new JSONObject(record.toString()).put("folderId",id);
        save(next);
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
                if(!configured())throw invalid("Sign in with Google first.");
                String token=ensureToken();
                HttpsURLConnection c=open(DriveConfig.ABOUT_URL,"GET",token,15000);
                try{
                    int status=c.getResponseCode();
                    String resp=readBody(status/100==2?c.getInputStream():c.getErrorStream(),32768);
                    if(status==200){
                        JSONObject user=new JSONObject(resp).optJSONObject("user");
                        String mail=user!=null?user.optString("emailAddress",""):"";
                        if(!mail.isEmpty()){
                            synchronized(this){save(new JSONObject(record.toString()).put("email",mail));}
                        }
                        listener.onAuthDone(null);
                        return;
                    }
                    if(status==401)throw invalid("Google Drive sign-in expired (HTTP 401). Sign in again.");
                    if(status==403)throw invalid("Google Drive access denied (HTTP 403). Make sure Google Drive API is enabled.");
                    throw invalid("Google Drive returned HTTP "+status+".");
                }finally{c.disconnect();}
            }catch(Exception e){
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Could not reach Google Drive. Check internet connection.";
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
                    error=manual?(wifiOnly()?"Waiting for Wi-Fi (change in Google Drive settings).":"No internet connection."):null;
                    return;
                }
                List<String[]> items=lib.unarchived();
                if(items.isEmpty())return;
                String token=ensureToken();
                String folderId=ensureFolderId(token);
                for(String[] item:items){
                    String id=item[0];
                    int ownerId=Integer.parseInt(item[1]);
                    File file=lib.file(id);
                    if(!file.isFile()||file.length()<8)continue;
                    token=ensureToken();
                    String driveFileId;
                    try{
                        driveFileId=uploadMultipart(token,folderId,DriveConfig.fileName(ownerId,id),file);
                    }catch(FolderMissing stale){
                        clearFolderId();
                        folderId=ensureFolderId(token);
                        driveFileId=uploadMultipart(token,folderId,DriveConfig.fileName(ownerId,id),file);
                    }
                    lib.markArchived(id,driveFileId);
                    uploaded++;
                }
            }catch(Exception e){
                error=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Google Drive backup paused. Check connection and retry.";
            }finally{
                syncing=false;
                int remaining=lib.pendingArchiveCount();
                if(listener!=null)listener.onSyncUpdate(uploaded,remaining,error);
            }
        });
    }

    private String uploadMultipart(String token,String folderId,String fileName,File file)throws Exception{
        String boundary="rangebook-"+UUID.randomUUID().toString().replace("-","");
        JSONObject meta=new JSONObject()
            .put("name",fileName)
            .put("parents",new JSONArray().put(folderId));
        byte[] head=("--"+boundary+"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"+
            meta.toString()+"\r\n--"+boundary+"\r\nContent-Type: video/mp4\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        long totalLen=head.length+file.length()+tail.length;

        HttpsURLConnection c=open(DriveConfig.UPLOAD_URL,"POST",token,120000);
        try{
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(totalLen);
            c.setRequestProperty("Content-Type","multipart/related; boundary="+boundary);
            try(OutputStream out=c.getOutputStream();InputStream in=new FileInputStream(file)){
                out.write(head);
                byte[] buf=new byte[65536];
                int n;
                while((n=in.read(buf))!=-1)out.write(buf,0,n);
                out.write(tail);
            }
            int status=c.getResponseCode();
            String resp=readBody(status/100==2?c.getInputStream():c.getErrorStream(),65536);
            if(status==401)throw invalid("Google Drive sign-in expired (HTTP 401). Sign in again in Settings.");
            if(status==403)throw invalid("Google Drive permission denied or quota full (HTTP 403).");
            if(status==404)throw new FolderMissing();
            if(status/100!=2)throw invalid("Google Drive upload failed (HTTP "+status+").");
            String fileId=new JSONObject(resp).optString("id","");
            if(fileId.isEmpty())throw invalid("Google Drive did not return a file ID.");
            return fileId;
        }finally{c.disconnect();}
    }

    void download(PhoneLibrary lib,String id,String fileId,DownloadListener listener){
        worker.execute(()->{
            File temp=null;
            try{
                if(!configured())throw invalid("Connect Google Drive in Settings to download archived videos.");
                String url=DriveConfig.downloadUrl(fileId);
                String token=ensureToken();
                HttpsURLConnection c=open(url,"GET",token,120000);
                try{
                    int status=c.getResponseCode();
                    if(status==401)throw invalid("Google Drive sign-in expired (HTTP 401). Sign in again in Settings.");
                    if(status==404)throw invalid("Archived video not found in Google Drive (HTTP 404).");
                    if(status/100!=2)throw invalid("Google Drive download failed (HTTP "+status+").");
                    temp=File.createTempFile("drive-restore-",".mp4",lib.folder);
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
                String msg=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Could not download video from Google Drive.";
                listener.onComplete(msg);
            }
        });
    }
}
