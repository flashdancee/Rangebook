package com.rangebook.camera;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** Pure-Java validation and URL builders for Google Drive REST API v3 (drive.file scope). */
final class DriveConfig {
    static final String SCOPE="https://www.googleapis.com/auth/drive.file";
    static final String DEFAULT_FOLDER="Rangebook";
    static final String FOLDER_MIME="application/vnd.google-apps.folder";
    static final String ABOUT_URL="https://www.googleapis.com/drive/v3/about?fields=user(emailAddress),storageQuota(usage,limit)";
    static final String FILES_URL="https://www.googleapis.com/drive/v3/files?fields=id,name";
    static final String UPLOAD_URL="https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name";

    static String folderName(String raw){
        if(raw==null||raw.trim().isEmpty())return DEFAULT_FOLDER;
        String name=raw.trim().replaceAll("\\s+"," ");
        if(name.length()>64)throw new IllegalArgumentException("Folder name must be 64 characters or fewer.");
        if(name.contains("/")||name.contains("\\")||name.contains("'")||name.contains("\""))
            throw new IllegalArgumentException("Folder name cannot contain slashes or quotes.");
        return name;
    }

    static String fileName(int ownerId,String swingId){
        if(ownerId<=0||swingId==null||!swingId.matches("[a-f0-9]{32}"))
            throw new IllegalArgumentException("Invalid swing identifier.");
        return "golfer-"+ownerId+"-"+swingId+".mp4";
    }

    static String encode(String value){
        try{
            return URLEncoder.encode(value,"UTF-8").replace("+","%20");
        }catch(UnsupportedEncodingException e){
            throw new AssertionError(e);
        }
    }

    static String findFolderUrl(String folderName){
        String safe=folderName(folderName);
        String q="name='"+safe+"' and mimeType='"+FOLDER_MIME+"' and trashed=false";
        return "https://www.googleapis.com/drive/v3/files?q="+encode(q)+"&fields=files(id,name)&spaces=drive&pageSize=1";
    }

    static String downloadUrl(String fileId){
        if(fileId==null||!fileId.matches("[a-zA-Z0-9_-]{8,128}"))
            throw new IllegalArgumentException("Invalid Google Drive file ID.");
        return "https://www.googleapis.com/drive/v3/files/"+fileId+"?alt=media";
    }

    static String redirectScheme(String clientId){
        if(clientId==null||!clientId.endsWith(".apps.googleusercontent.com"))
            throw new IllegalArgumentException("Invalid Google OAuth Client ID.");
        String prefix=clientId.substring(0,clientId.length()-".apps.googleusercontent.com".length());
        if(!prefix.matches("[a-zA-Z0-9_-]+"))
            throw new IllegalArgumentException("Invalid Google OAuth Client ID.");
        return "com.googleusercontent.apps."+prefix;
    }

    static String redirectUri(String clientId){
        return redirectScheme(clientId)+":/oauth2redirect";
    }
}
