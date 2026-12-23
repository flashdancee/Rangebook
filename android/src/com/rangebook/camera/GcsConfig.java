package com.rangebook.camera;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Locale;

/** Pure-Java validation and URL builders for the Google Cloud Storage JSON API. */
final class GcsConfig {
    static final String DEFAULT_PREFIX="rangebook/";

    static String bucket(String raw){
        if(raw==null)throw new IllegalArgumentException("Enter a Google Cloud Storage bucket name.");
        String name=raw.trim().toLowerCase(Locale.ROOT);
        if(name.startsWith("gs://"))name=name.substring(5);
        while(name.endsWith("/"))name=name.substring(0,name.length()-1);
        if(name.length()<3||name.length()>63)
            throw new IllegalArgumentException("Bucket name must be 3 to 63 characters.");
        if(!name.matches("[a-z0-9][a-z0-9._-]*[a-z0-9]")||name.contains(".."))
            throw new IllegalArgumentException("Use lowercase letters, numbers, hyphens, underscores or dots.");
        if(name.matches("\\d+\\.\\d+\\.\\d+\\.\\d+"))
            throw new IllegalArgumentException("Bucket name cannot be an IP address.");
        return name;
    }

    static String prefix(String raw){
        if(raw==null)return "";
        String p=raw.trim();
        while(p.startsWith("/"))p=p.substring(1);
        while(p.endsWith("/"))p=p.substring(0,p.length()-1);
        if(p.isEmpty())return "";
        if(p.contains("..")||p.contains("\\")||p.contains("?")||p.contains("#"))
            throw new IllegalArgumentException("Prefix cannot contain '..', '\\', '?' or '#'.");
        return p+"/";
    }

    static String objectName(String prefix,int ownerId,String swingId){
        if(ownerId<=0||swingId==null||!swingId.matches("[a-f0-9]{32}"))
            throw new IllegalArgumentException("Invalid swing identifier.");
        return prefix(prefix)+"golfer-"+ownerId+"/"+swingId+".mp4";
    }

    static String encode(String value){
        try{
            return URLEncoder.encode(value,"UTF-8").replace("+","%20");
        }catch(UnsupportedEncodingException e){
            throw new AssertionError(e);
        }
    }

    static String bucketUrl(String bucket){
        return "https://storage.googleapis.com/storage/v1/b/"+bucket(bucket);
    }

    static String uploadUrl(String bucket,String objectName){
        return "https://storage.googleapis.com/upload/storage/v1/b/"+bucket(bucket)+
            "/o?uploadType=media&name="+encode(objectName);
    }

    static String downloadUrl(String bucket,String objectName){
        return "https://storage.googleapis.com/storage/v1/b/"+bucket(bucket)+
            "/o/"+encode(objectName)+"?alt=media";
    }
}
