package com.rangebook.camera;

import java.nio.file.*;
import java.io.*;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import java.util.*;
import org.json.*;

/** Never redirect media, or send queued swings to another installation. */
final class Studio {
    static String origin(String text){
        String url=text.trim().replaceAll("/+$","");
        if(!url.startsWith("https://"))url="https://"+url;
        if(!url.matches("https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?"))throw new IllegalArgumentException();
        return url;
    }
    static HttpsURLConnection connection(String host,String path) throws IOException {
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin(host)+path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(5000);
        c.setReadTimeout(12000);
        c.setUseCaches(false);
        c.setRequestProperty("X-Rangebook","local");
        return c;
    }
    private static JSONObject response(HttpsURLConnection c) throws Exception {
        return response(c,256*1024);
    }
    static final class Rejected extends IOException {
        final int status;
        Rejected(int status){this.status=status;}
    }
    private static JSONObject response(HttpsURLConnection c,int limit) throws Exception {
        int status=c.getResponseCode();
        if(status/100!=2)throw new Rejected(status);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[8192];
            int n;
            while((n=in.read(b))!=-1){
                if(out.size()+n>limit)throw new IOException();
                out.write(b,0,n);
            }
            return new JSONObject(out.toString("UTF-8"));
        }
    }
    static JSONObject request(String host,int owner,String path,JSONObject body) throws Exception {
        HttpsURLConnection c=connection(host,"/api/p/"+owner+"/"+path);
        try{
            boolean coach=path.equals("coach");
            c.setReadTimeout(coach?55000:20000);
            if(body!=null){
                byte[] bytes=body.toString().getBytes("UTF-8");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            }
            if(path.equals("training")&&body!=null){
                int status=c.getResponseCode();
                if(status==400||status==409){
                    String message="";
                    try(InputStream in=c.getErrorStream()){
                        byte[] bytes=new byte[4096];
                        int n=0,read;
                        while(in!=null&&n<bytes.length&&(read=in.read(bytes,n,bytes.length-n))>0)n+=read;
                        if(n>0)message=new JSONObject(new String(bytes,0,n,"UTF-8")).optString("error");
                    }catch(JSONException ignored){}
                    throw new RejectedMessage(!message.isEmpty()?message:status==409?
                        "Session changed. Check the current shot.":"Check the training details.");
                }
            }
            JSONObject data=response(c,coach?3*1024*1024:8*1024*1024);
            if(data.has("error")&&!data.isNull("error"))throw new RejectedMessage(data.getString("error"));
            return data;
        }finally{c.disconnect();}
    }
    static final class RejectedMessage extends IOException {
        RejectedMessage(String message){super(message);}
    }
    static JSONObject status(String host) throws Exception {
        HttpsURLConnection c=connection(host,"/api/phone");
        try{return response(c);}finally{c.disconnect();}
    }
    static void preview(String host,int owner,byte[] jpeg) throws Exception {
        HttpsURLConnection c=connection(host,"/api/p/"+owner+"/phone/preview");
        try{
            c.setReadTimeout(3000);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(jpeg.length);
            c.setRequestProperty("Content-Type","image/jpeg");
            try(OutputStream out=c.getOutputStream()){out.write(jpeg);}
            response(c);
        }finally{c.disconnect();}
    }

    static void queue(File file,JSONObject envelope) throws Exception {
        Path tmp=new File(file.getPath()+".tmp").toPath();
        Files.write(tmp,envelope.toString().getBytes("UTF-8"));
        Files.move(tmp,new File(file.getPath()+".json").toPath(),StandardCopyOption.ATOMIC_MOVE);
    }
    static File[] pending(File dir){
        File[] files=dir.listFiles(f->f.getName().endsWith(".mp4.json"));
        if(files==null)return new File[0];
        Arrays.sort(files,Comparator.comparingLong(File::lastModified));
        return files;
    }
    static synchronized int send(File folder,String host) throws Exception {
        int sent=0;
        for(File entry:pending(folder)){
            JSONObject metadata=new JSONObject(new String(Files.readAllBytes(entry.toPath()),"UTF-8"));
            if(!host.equals(metadata.remove("host")))continue;
            metadata.remove("window");
            int owner=(Integer)metadata.remove("owner");
            String id=metadata.getString("id");
            File file=new File(folder,id+".mp4");
            HttpsURLConnection c=connection(host,"/api/p/"+owner+"/phone");
            try{
                c.setDoOutput(true);
                c.setReadTimeout(50000);
                c.setFixedLengthStreamingMode(file.length());
                c.setRequestProperty("Content-Type","video/mp4");
                c.setRequestProperty("X-Rangebook-Shot",metadata.toString());
                try(InputStream in=new FileInputStream(file);OutputStream out=c.getOutputStream()){
                    byte[] buf=new byte[65536];
                    int count;
                    while((count=in.read(buf))!=-1)out.write(buf,0,count);
                }
                if(!id.equals(response(c).getString("id")))throw new IOException();
                Files.delete(entry.toPath());
                Files.delete(file.toPath());
                sent++;
            }finally{c.disconnect();}
        }
        return sent;
    }
}
