package com.rangebook.camera;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Data-only export. Never accept SQL, file paths, server addresses or sign-in state. */
final class PhoneBackup {
    private static final int VERSION=2;
    private static final int MAX_DATA=64*1024*1024;
    private static void require(boolean ok)throws IOException{if(!ok)throw new IOException("Invalid backup");}
    private static Map<String,List<String>> schema(SQLiteDatabase db){
        TreeMap<String,List<String>> tables=new TreeMap<>();
        try(Cursor c=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'",null)){
            while(c.moveToNext()){
                String name=c.getString(0);
                if(!name.matches("local_(profiles|swings|reviews|config)|training_[A-Za-z0-9_]+"))continue;
                try(Cursor cols=db.query(name,null,null,null,null,null,null,"0")){
                    tables.put(name,Arrays.asList(cols.getColumnNames()));
                }
            }
        }
        return tables;
    }
    private static JSONObject metadata(SQLiteDatabase db)throws Exception{
        JSONObject data=new JSONObject().put("version",VERSION);
        for(String table:schema(db).keySet()){
            JSONArray rows=new JSONArray();
            try(Cursor c=db.query(table,null,null,null,null,null,"rowid")){
                while(c.moveToNext()){
                    JSONObject row=new JSONObject();
                    for(int i=0;i<c.getColumnCount();i++){
                        String k=c.getColumnName(i);
                        switch(c.getType(i)){
                            case Cursor.FIELD_TYPE_INTEGER:row.put(k,c.getLong(i));break;
                            case Cursor.FIELD_TYPE_FLOAT:row.put(k,c.getDouble(i));break;
                            case Cursor.FIELD_TYPE_NULL:row.put(k,JSONObject.NULL);break;
                            case Cursor.FIELD_TYPE_STRING:row.put(k,c.getString(i));break;
                            default:throw new IOException();
                        }
                    }
                    rows.put(row);
                }
            }
            data.put(table,rows);
        }
        return data;
    }
    private static void rows(SQLiteDatabase db,JSONObject data)throws Exception{
        int version=data.getInt("version");
        require(version==1||version==VERSION);
        require(data.getJSONArray("local_profiles").length()>0&&data.getJSONArray("local_config").length()==1);
        db.delete("local_config",null,null);
        for(Map.Entry<String,List<String>> table:schema(db).entrySet()){
            JSONArray list=data.getJSONArray(table.getKey());
            for(int i=0;i<list.length();i++){
                JSONObject item=list.getJSONObject(i);
                ContentValues v=new ContentValues();
                for(String k:table.getValue()){
                    if(!item.has(k)){
                        if("pinned".equals(k))v.put(k,0);
                        else if("cloud_object".equals(k))v.putNull(k);
                        else throw new IOException();
                        continue;
                    }
                    Object value=item.get(k);
                    if(value instanceof String)v.put(k,(String)value);
                    else if(value instanceof Double)v.put(k,(Double)value);
                    else if(value instanceof Number)v.put(k,((Number)value).longValue());
                    else if(value==JSONObject.NULL)v.putNull(k);
                    else throw new IOException();
                }
                if(table.getKey().equals("local_swings")){
                    String id=item.getString("id");
                    require(id.matches("[a-f0-9]{32}")&&(item.isNull("video")||item.getString("video").equals(id+".mp4")));
                    JSONObject s=new JSONObject(item.getString("data"));
                    require(id.equals(s.getString("key"))&&id.equals(s.getString("id")));
                }
                if(table.getKey().equals("local_profiles"))require(item.getInt("id")>0&&!item.getString("name").isEmpty()
                    &&item.getString("name").length()<=32&&item.getString("hand").matches("LH|RH"));
                db.insertOrThrow(table.getKey(),null,v);
            }
        }
    }
    private static void copy(InputStream in,OutputStream out,long limit)throws IOException{
        byte[] chunk=new byte[65536];int n;
        while((n=in.read(chunk))!=-1){
            limit-=n;
            require(limit>=0);
            out.write(chunk,0,n);
        }
    }
    static void write(PhoneLibrary lib,OutputStream out)throws Exception{
        try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(out))){
            JSONObject data=metadata(lib.getReadableDatabase());
            byte[] bytes=data.toString().getBytes(StandardCharsets.UTF_8);
            require(bytes.length<=MAX_DATA);
            zip.putNextEntry(new ZipEntry("library.json"));
            zip.write(bytes);zip.closeEntry();
            zip.setLevel(0);
            JSONArray swings=data.getJSONArray("local_swings");
            for(int i=0;i<swings.length();i++){
                JSONObject s=swings.getJSONObject(i);
                if(s.isNull("video"))continue;
                File f=lib.file(s.getString("id"));
                require(f.length()==new JSONObject(s.getString("data")).getLong("size"));
                zip.putNextEntry(new ZipEntry(f.getName()));
                try(InputStream in=new FileInputStream(f)){copy(in,zip,f.length());}
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("complete"));zip.closeEntry();
        }
    }
    static void read(PhoneLibrary lib,InputStream in)throws Exception{
        SQLiteDatabase db=lib.getWritableDatabase();
        ArrayList<File> created=new ArrayList<>();
        require(lib.profiles().length()==0&&PhoneLibrary.pending(lib.folder).length==0);
        boolean success=false;
        try{
            db.beginTransaction();
            try(ZipInputStream zip=new ZipInputStream(new BufferedInputStream(in))){
                require(zip.getNextEntry().getName().equals("library.json"));
                ByteArrayOutputStream json=new ByteArrayOutputStream();
                copy(zip,json,MAX_DATA);
                JSONObject data=new JSONObject(json.toString("UTF-8"));
                rows(db,data);
                require(lib.limit()>0&&lib.limit()<=10000&&lib.unpinnedCount()<=lib.limit());
                JSONArray profiles=lib.profiles();
                for(int i=0;i<profiles.length();i++){
                    int owner=profiles.getJSONObject(i).getInt("id");
                    lib.reviews(owner);
                    LocalTraining.request(db,owner,"training",null);
                }
                JSONArray swings=data.getJSONArray("local_swings");
                for(int i=0;i<swings.length();i++){
                    JSONObject s=swings.getJSONObject(i);
                    if(s.isNull("video"))continue;
                    File file=lib.file(s.getString("id"));
                    require(zip.getNextEntry().getName().equals(file.getName()));
                    long size=new JSONObject(s.getString("data")).getLong("size");
                    require(size>=8&&size<lib.folder.getUsableSpace()-128L*1024*1024);
                    require(file.createNewFile());created.add(file);
                    try(OutputStream movie=new FileOutputStream(file)){copy(zip,movie,size);}
                    require(file.length()==size);
                }
                require(zip.getNextEntry().getName().equals("complete")&&zip.read()==-1&&zip.getNextEntry()==null);
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            success=true;
        }finally{if(!success)for(File f:created)Files.deleteIfExists(f.toPath());}
    }
    static void transfer(Context context,Uri uri,boolean export)throws Exception{
        PhoneLibrary lib=PhoneLibrary.get(context);
        synchronized(lib){
            ContentResolver resolver=context.getContentResolver();
            if(export){
                try(OutputStream out=resolver.openOutputStream(uri,"wt")){write(lib,out);}
            }else{
                try(InputStream in=resolver.openInputStream(uri)){read(lib,in);}
            }
        }
    }
}
