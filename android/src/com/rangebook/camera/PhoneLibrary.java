package com.rangebook.camera;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.io.*;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

/** One private SQLite store and a separate recording spool. Never upload from this folder. */
final class PhoneLibrary extends SQLiteOpenHelper {
    static final String LOCAL="device";
    private static PhoneLibrary instance;
    static synchronized PhoneLibrary get(Context c){
        if(instance==null)instance=new PhoneLibrary(c.getApplicationContext());
        return instance;
    }
    final File folder;
    final PlanAccount account;
    final PhoneCoach coach;
    PhoneLibrary(Context c){
        super(c,"phone.db",null,1);
        folder=new File(c.getFilesDir(),"recordings");
        folder.mkdirs();
        account=new PlanAccount(c);
        coach=new PhoneCoach(this);
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE local_profiles(id INTEGER PRIMARY KEY,name TEXT UNIQUE COLLATE NOCASE,hand TEXT,rev INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE local_swings(id TEXT PRIMARY KEY,owner INTEGER,added INTEGER,video TEXT,data TEXT)");
        db.execSQL("CREATE INDEX local_by_owner ON local_swings(owner,added)");
        db.execSQL("CREATE TABLE local_reviews(id TEXT PRIMARY KEY,owner INTEGER,data TEXT)");
        db.execSQL("CREATE TABLE local_retired(id TEXT PRIMARY KEY)");
        db.execSQL("CREATE TABLE local_files(id TEXT PRIMARY KEY)");
        db.execSQL("CREATE TABLE local_config(keep INTEGER)");
        db.execSQL("INSERT INTO local_config VALUES(100)");
        LocalTraining.initialize(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int from,int to){throw new IllegalStateException("Unsupported backup");}

    static Studio.RejectedMessage invalid(String message){return new Studio.RejectedMessage(message);}
    static int number(SQLiteDatabase db,String sql,String... args){
        try(Cursor c=db.rawQuery(sql,args)){return c.moveToFirst()?c.getInt(0):0;}
    }
    synchronized int limit(){return number(getReadableDatabase(),"SELECT keep FROM local_config");}
    synchronized int count(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE video IS NOT NULL");}
    synchronized String space(){
        long bytes=0;
        try(Cursor c=getReadableDatabase().rawQuery("SELECT video FROM local_swings WHERE video IS NOT NULL",null)){
            while(c.moveToNext())bytes+=new File(folder,c.getString(0)).length();
        }
        return String.format(Locale.US,"%d / %d videos   ·   %.1f MB\n%.1f GB free on phone",count(),limit(),bytes/1e6,folder.getUsableSpace()/1e9);
    }
    synchronized JSONArray profiles()throws JSONException{
        JSONArray rows=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,name,hand FROM local_profiles ORDER BY id",null)){
            while(c.moveToNext())rows.put(new JSONObject().put("id",c.getInt(0)).put("name",c.getString(1)).put("hand",c.getString(2)));
        }
        return rows;
    }
    synchronized int profile(int id,String name,String hand)throws Exception{
        name=name.trim();
        if(name.isEmpty()||name.length()>32||!("LH".equals(hand)||"RH".equals(hand)))throw invalid("Choose a name up to 32 characters and a playing hand.");
        ContentValues v=new ContentValues();
        v.put("name",name);v.put("hand",hand);
        SQLiteDatabase db=getWritableDatabase();
        try{
            if(id==0)return (int)db.insertOrThrow("local_profiles",null,v);
            if(db.update("local_profiles",v,"id=?",new String[]{""+id})!=1)throw invalid("Golfer unavailable.");
            return id;
        }catch(SQLiteConstraintException ex){throw invalid("Choose a different name for this phone.");}
    }
    synchronized void copyNames(JSONArray names)throws Exception{
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            if(profiles().length()!=0)throw invalid("Local golfers already exist.");
            for(int i=0;i<names.length();i++){
                JSONObject o=names.getJSONObject(i);
                profile(0,o.getString("name"),o.getString("hand"));
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    File file(String id)throws IOException{
        if(!id.matches("[a-f0-9]{32}"))throw invalid("Invalid swing.");
        return new File(folder,id+".mp4");
    }
    private void retire(SQLiteDatabase db,String id){
        db.execSQL("INSERT OR IGNORE INTO local_files VALUES(?)",new Object[]{id});
        db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=(SELECT owner FROM local_swings WHERE id=?)",new Object[]{id});
        db.execSQL("UPDATE local_swings SET video=NULL WHERE id=?",new Object[]{id});
    }
    private void trim(SQLiteDatabase db){
        // Keep the newest successful saves. A same-millisecond burst uses insertion order.
        ArrayList<String> ids=new ArrayList<>();
        try(Cursor c=db.rawQuery("SELECT id FROM local_swings WHERE video IS NOT NULL ORDER BY rowid DESC LIMIT -1 OFFSET (SELECT keep FROM local_config)",null)){
            while(c.moveToNext())ids.add(c.getString(0));
        }
        for(String id:ids)retire(db,id);
    }
    private void sweep(){
        // First commit the new reading and file tombstone, then delete only its local MP4.
        SQLiteDatabase db=getWritableDatabase();
        ArrayList<String> ids=new ArrayList<>();
        try(Cursor c=db.rawQuery("SELECT id FROM local_files",null)){
            while(c.moveToNext())ids.add(c.getString(0));
        }
        for(String id:ids)try{
            Files.deleteIfExists(file(id).toPath());
            db.delete("local_files","id=?",new String[]{id});
        }catch(IOException ignored){ /* retry at next launch */ }
    }
    synchronized void limit(int value)throws Exception{
        if(value<1||value>10000)throw invalid("Enter 1 to 10,000 videos.");
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            db.execSQL("UPDATE local_config SET keep=?",new Object[]{value});
            trim(db);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        sweep();
    }
    synchronized void saved(File movie,JSONObject meta)throws Exception{
        if(!LOCAL.equals(meta.getString("host"))||!movie.equals(file(meta.getString("id"))))throw invalid("Wrong library.");
        Studio.queue(movie,meta);
        index(meta);
    }
    synchronized void recover()throws Exception{
        sweep();
        for(File entry:Studio.pending(folder)){
            JSONObject meta=new JSONObject(new String(Files.readAllBytes(entry.toPath()),"UTF-8"));
            if(!entry.getName().equals(meta.getString("id")+".mp4.json")||!LOCAL.equals(meta.optString("host")))throw invalid("Invalid recording.");
            index(meta);
        }
    }
    synchronized void reading(JSONObject m)throws Exception{
        if(!LOCAL.equals(m.optString("host"))||!m.has("reading"))throw invalid("Missing launch data.");
        index(m,true);
    }
    private void index(JSONObject m)throws Exception{index(m,false);}
    private void index(JSONObject m,boolean numbersOnly)throws Exception{
        String id=m.getString("id");
        int owner=m.getInt("owner");
        File movie=file(id);
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            if(number(db,"SELECT 1 FROM local_profiles WHERE id=?",""+owner)==0)throw invalid("Select a golfer.");
            if(number(db,"SELECT 1 FROM local_swings WHERE id=? UNION SELECT 1 FROM local_retired WHERE id=?",id,id)==0){
                if(!numbersOnly&&movie.length()<8)throw invalid("Recording unavailable.");
                OffsetDateTime t=OffsetDateTime.parse(m.getString("at"));
                long added=t.toInstant().toEpochMilli();
                JSONObject entry=new JSONObject().put("id",id).put("key",id).put("added",added)
                    .put("date",t.toLocalDate().toString()).put("time",t.format(DateTimeFormatter.ofPattern("HH:mm:ss")))
                    .put("club",m.getString("club")).put("hand",m.getString("hand")).put("view",m.getString("view"))
                    .put("source",m.has("reading")?"Square":"Phone camera").put("fps",numbersOnly?0:m.getDouble("fps"))
                    .put("size",numbersOnly?0:movie.length()).put("shared",1).put("numbersOnly",numbersOnly)
                    .put("number",number(db,"SELECT count(*) FROM local_swings WHERE owner=?",""+owner)+1);
                if(m.has("reading")){
                    JSONObject r=new JSONObject(m.getJSONObject("reading").toString()).put("id",id).put("time",added/1000.)
                        .put("hand",m.getString("hand")).put("club",m.getString("club")).put("view",m.getString("view"));
                    entry.put("monitor",r).put("hasData",true);
                    if(m.optDouble("lead",0)>.75)entry.put("impact",m.getDouble("lead")-.45);
                }
                db.execSQL("INSERT INTO local_swings VALUES(?,?,?,?,?)",new Object[]{id,owner,added,numbersOnly?null:movie.getName(),entry.toString()});
                db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=?",new Object[]{owner});
                LocalTraining.shot(db,owner,entry);
                trim(db);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        if(!numbersOnly)Files.deleteIfExists(new File(movie.getPath()+".json").toPath());
        sweep();
    }

    synchronized JSONObject shot(int owner,String id)throws Exception{
        try(Cursor c=getReadableDatabase().rawQuery("SELECT data FROM local_swings WHERE owner=? AND id=? AND video IS NOT NULL",new String[]{""+owner,id})){
            if(!c.moveToFirst())throw invalid("Recording no longer available. Refresh Swings.");
            return new JSONObject(c.getString(0));
        }
    }
    private void remove(int owner,JSONObject action)throws Exception{
        SQLiteDatabase db=getWritableDatabase();
        boolean delete="delete".equals(action.getString("action"));
        if(!delete&&!"detach".equals(action.getString("action")))throw invalid("Choose an action.");
        db.beginTransaction();
        try{
            if(action.getLong("rev")!=number(db,"SELECT rev FROM local_profiles WHERE id=?",""+owner))throw new Studio.Rejected(409);
            JSONArray keys=action.getJSONArray("keys");
            for(int i=0;i<keys.length();i++){
                String id=keys.getString(i);
                shot(owner,id);
                retire(db,id);
                if(delete){
                    db.execSQL("INSERT INTO local_retired VALUES(?)",new Object[]{id});
                    db.delete("local_swings","id=? AND owner=?",new String[]{id,""+owner});
                    LocalTraining.delete(db,owner,id);
                    db.delete("local_reviews","owner=? AND instr(data,?)>0",new String[]{""+owner,id});
                }
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        sweep();
    }
    synchronized JSONArray reviews(int owner)throws Exception{
        JSONArray items=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT data FROM local_reviews WHERE owner=? ORDER BY rowid DESC",new String[]{""+owner})){
            while(c.moveToNext())items.put(new JSONObject(c.getString(0)));
        }
        return items;
    }
    private synchronized JSONObject localRequest(int owner,String path,JSONObject body)throws Exception{
        SQLiteDatabase db=getWritableDatabase();
        if(path.startsWith("training")){
            db.beginTransaction();
            try{
                JSONObject response=LocalTraining.request(db,owner,path,body);
                if(response.has("error"))throw invalid(response.getString("error"));
                db.setTransactionSuccessful();
                return response;
            }finally{db.endTransaction();}
        }
        if(path.equals("coach/history")){
            return coach.history(owner);
        }
        if(!path.equals("swings"))throw invalid("Unavailable on this phone.");
        if(body!=null)remove(owner,body);
        JSONArray list=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT s.data,(SELECT count(*) FROM local_reviews r WHERE r.owner=s.owner AND instr(r.data,s.id)>0) FROM local_swings s WHERE s.owner=? AND s.video IS NOT NULL ORDER BY s.rowid DESC",new String[]{""+owner})){
            while(c.moveToNext())list.put(new JSONObject(c.getString(0)).put("historyCount",c.getInt(1)));
        }
        JSONObject latest=null;
        try(Cursor c=db.rawQuery("SELECT data FROM local_swings WHERE owner=? ORDER BY rowid DESC LIMIT 1",new String[]{""+owner})){
            if(c.moveToFirst()){
                JSONObject row=new JSONObject(c.getString(0));
                if(row.optBoolean("numbersOnly"))latest=row;
            }
        }
        return new JSONObject().put("reading",latest).put("rev",number(db,"SELECT rev FROM local_profiles WHERE id=?",""+owner))
            .put("coach",true).put("swings",list);
    }
    JSONObject request(int owner,String path,JSONObject body)throws Exception{
        try{
            if(path.equals("coach"))return coach.request(owner,body);
            return localRequest(owner,path,body);
        }catch(Studio.Rejected|Studio.RejectedMessage e){throw e;}
        catch(IllegalArgumentException e){throw invalid(e.getMessage()==null?"Check your selections.":e.getMessage());}
        catch(Exception e){throw invalid("Couldn’t complete this phone action. Refresh and try again.");}
    }
}
