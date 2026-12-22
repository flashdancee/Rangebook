package com.rangebook.camera;

import android.content.Context;
import android.content.pm.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Anonymous release checks. Never reuse Studio URLs, profile data or AI credentials. */
final class GitHubRelease {
    private static final String REPO="flashdancee/Rangebook";
    static final String LATEST="https://api.github.com/repos/"+REPO+"/releases/latest";
    private static final String DOWNLOAD="https://github.com/"+REPO+"/releases/download/";
    private static final Pattern TAG=Pattern.compile("android-v([0-9]{1,4}\\.[0-9]{1,4}(?:\\.[0-9]{1,4})?)-b([1-9][0-9]{0,8})");
    static final int MAX_BYTES=8*1024*1024;
    final int build,size;
    final String version,url,digest;

    static final class Problem extends IOException {
        Problem(String message){super(message);}
    }
    private static void require(boolean ok)throws Problem{
        if(!ok)throw new Problem("This release could not be verified. Nothing was installed.");
    }
    private GitHubRelease(Matcher tag,JSONObject asset)throws Exception{
        version=tag.group(1);
        build=Integer.parseInt(tag.group(2));
        url=DOWNLOAD+tag.group()+"/Rangebook.apk";
        require(url.equals(asset.getString("browser_download_url"))&&"uploaded".equals(asset.getString("state")));
        long bytes=asset.getLong("size");
        require(bytes>0&&bytes<=MAX_BYTES);
        size=(int)bytes;
        digest=asset.getString("digest");
        require(digest.matches("sha256:[a-f0-9]{64}"));
    }
    static GitHubRelease parse(JSONObject response)throws Exception{
        require(!response.getBoolean("draft")&&!response.getBoolean("prerelease"));
        Matcher tag=TAG.matcher(response.getString("tag_name"));
        require(tag.matches());
        JSONArray assets=response.getJSONArray("assets");
        GitHubRelease candidate=null;
        for(int i=0;i<assets.length();i++){
            JSONObject asset=assets.getJSONObject(i);
            if("Rangebook.apk".equals(asset.getString("name"))){
                require(candidate==null);
                candidate=new GitHubRelease(tag,asset);
            }
        }
        if(candidate==null)throw new Problem("The latest release has no Android download yet. Try again later.");
        return candidate;
    }

    interface Connect { HttpsURLConnection open(URL url)throws IOException; }
    static final Connect HTTPS=url->(HttpsURLConnection)url.openConnection();
    private static HttpsURLConnection open(Connect network,URL url,boolean metadata)throws IOException{
        HttpsURLConnection connection=network.open(url);
        connection.setRequestMethod("GET");
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent","Rangebook-Android");
        connection.setRequestProperty("Accept",metadata?"application/vnd.github+json":"application/octet-stream");
        return connection;
    }
    static GitHubRelease latest(Connect network)throws Exception{
        HttpsURLConnection c=open(network,new URL(LATEST),true);
        try{
            int code=c.getResponseCode();
            if(code==404)throw new Problem("No public Rangebook release is available yet. Check again later.");
            if(code==403||code==429)throw new Problem("GitHub limited update checks. Try again later.");
            if(code!=200)throw new IOException();
            try(InputStream in=c.getInputStream();ByteArrayOutputStream data=new ByteArrayOutputStream()){
                copy(in,data,512*1024);
                return parse(new JSONObject(data.toString("UTF-8")));
            }
        }finally{c.disconnect();}
    }
    private static void copy(InputStream in,OutputStream out,int limit)throws IOException{
        byte[] buffer=new byte[32768];
        int n;
        while((n=in.read(buffer))!=-1){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            require(n<=limit);
            out.write(buffer,0,n);
            limit-=n;
        }
    }
    // The first request uses the exact tag URL. GitHub redirects to signed, short-lived asset URLs.
    private static URL redirect(String location)throws IOException{
        require(location!=null);
        URL next=new URL(location);
        require("https".equals(next.getProtocol())&&next.getUserInfo()==null&&next.getPort()==-1&&next.getRef()==null);
        String host=next.getHost();
        require(host.equals("release-assets.githubusercontent.com")||host.equals("objects.githubusercontent.com"));
        return next;
    }
    byte[] download(Connect network)throws Exception{
        require(build>Defaults.BUILD);
        URL next=new URL(url);
        for(int count=0;count<4;count++){
            HttpsURLConnection c=open(network,next,false);
            try{
                int status=c.getResponseCode();
                if(status==301||status==302||status==303||status==307||status==308){
                    next=redirect(c.getHeaderField("Location"));continue;
                }
                if(status!=200)throw new IOException();
                require(c.getContentLengthLong()==-1||c.getContentLengthLong()==size);
                try(InputStream in=c.getInputStream();ByteArrayOutputStream data=new ByteArrayOutputStream(size)){
                    copy(in,data,size);
                    require(data.size()==size);
                    byte[] bytes=data.toByteArray();
                    StringBuilder expected=new StringBuilder("sha256:");
                    for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))
                        expected.append(Integer.toHexString(0x100|(b&255)).substring(1));
                    require(digest.contentEquals(expected));
                    return bytes;
                }
            }finally{c.disconnect();}
        }
        throw new Problem("GitHub redirected too many times.");
    }
    @SuppressWarnings("deprecation")
    void verify(Context context,File apk)throws Exception{
        PackageManager pm=context.getPackageManager();
        int flags=PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo current=pm.getPackageInfo(context.getPackageName(),flags);
        PackageInfo next=pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        require(next!=null&&current.packageName.equals(next.packageName)&&next.getLongVersionCode()==build
            &&build>current.getLongVersionCode()&&version.equals(next.versionName));
        require(current.signingInfo!=null&&next.signingInfo!=null);
        Signature[] old=current.signingInfo.getApkContentsSigners();
        Signature[] fresh=next.signingInfo.getApkContentsSigners();
        if(old==null||old.length==0||!Arrays.equals(old,fresh))
            throw new Problem("This APK has a different signing certificate. Keep your current installation.");
    }
}
