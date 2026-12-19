package com.rangebook.camera;

import android.media.MediaDataSource;
import java.io.*;
import javax.net.ssl.HttpsURLConnection;

/** Random access without giving the platform player a redirectable studio URL. */
final class StudioVideo extends MediaDataSource {
    private final String host,path;
    private long size,position;
    private volatile HttpsURLConnection stream;
    private volatile boolean closed;
    private InputStream input;

    StudioVideo(String host,int golfer,String clip,long size){
        this.host=host;
        this.path="/api/p/"+golfer+"/clips/"+clip;
        this.size=size;
    }
    private void open(long offset) throws IOException {
        if(stream!=null)stream.disconnect();
        HttpsURLConnection c=Studio.connection(host,path);
        stream=c;
        input=null;
        if(closed)throw new IOException();
        c.setRequestProperty("Range","bytes="+offset+"-");
        c.setRequestProperty("Accept-Encoding","identity");
        if(c.getResponseCode()!=206)throw new IOException("Clip unavailable");
        long length=c.getContentLengthLong();
        if(length<=0)throw new IOException();
        size=length+offset;
        position=offset;
        input=new BufferedInputStream(c.getInputStream(),131072);
    }
    @Override public synchronized long getSize() throws IOException {
        if(size<=0)open(0);
        return size;
    }
    @Override public synchronized int readAt(long offset,byte[] buffer,int start,int length) throws IOException {
        if(closed||offset<0||offset>=getSize())return -1;
        if(length==0)return 0;
        if(input==null||offset!=position)open(offset);
        int n=input.read(buffer,start,length);
        if(n>0)position+=n;
        return n;
    }
    @Override public void close(){
        closed=true;
        HttpsURLConnection c=stream;
        if(c!=null)c.disconnect();
    }
}
