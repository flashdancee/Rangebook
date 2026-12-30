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

/** One private SQLite store and local recording spool, with optional Google Drive archive metadata. */
final class PhoneLibrary extends SQLiteOpenHelper {
    static final String LOCAL="device";
    static final int MAX_REVIEWS=50;
    static final class Rejected extends IOException {
        final int status;
        Rejected(int status){this.status=status;}
    }
    static final class RejectedMessage extends IOException {
        RejectedMessage(String message){super(message);}
    }
    static void queue(File file,JSONObject envelope)throws Exception{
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
    private static PhoneLibrary instance;
    static synchronized PhoneLibrary get(Context c){
        if(instance==null)instance=new PhoneLibrary(c.getApplicationContext());
        return instance;
    }
    final File folder;
    final GeminiAccount gemini;
    final PhoneCoach coach;
    final DriveArchive drive;
    final SharedPreferences aiPrefs;
    PhoneLibrary(Context c){
        super(c,"phone.db",null,2);
        folder=new File(c.getFilesDir(),"recordings");
        folder.mkdirs();
        aiPrefs=c.getApplicationContext().getSharedPreferences("ai_provider",Context.MODE_PRIVATE);
        gemini=new GeminiAccount(c);
        coach=new PhoneCoach(this);
        drive=new DriveArchive(c);
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE local_profiles(id INTEGER PRIMARY KEY,name TEXT UNIQUE COLLATE NOCASE,hand TEXT,rev INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE local_swings(id TEXT PRIMARY KEY,owner INTEGER,added INTEGER,video TEXT,data TEXT,pinned INTEGER NOT NULL DEFAULT 0,cloud_object TEXT)");
        db.execSQL("CREATE INDEX local_by_owner ON local_swings(owner,added)");
        db.execSQL("CREATE TABLE local_reviews(id TEXT PRIMARY KEY,owner INTEGER,data TEXT)");
        db.execSQL("CREATE TABLE local_retired(id TEXT PRIMARY KEY)");
        db.execSQL("CREATE TABLE local_files(id TEXT PRIMARY KEY)");
        db.execSQL("CREATE TABLE local_config(keep INTEGER)");
        db.execSQL("INSERT INTO local_config VALUES(100)");
        LocalTraining.initialize(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int from,int to){
        if(from<2){
            db.execSQL("ALTER TABLE local_swings ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE local_swings ADD COLUMN cloud_object TEXT");
        }
    }

    static RejectedMessage invalid(String message){return new RejectedMessage(message);}
    static int number(SQLiteDatabase db,String sql,String... args){
        try(Cursor c=db.rawQuery(sql,args)){return c.moveToFirst()?c.getInt(0):0;}
    }
    synchronized int limit(){return number(getReadableDatabase(),"SELECT keep FROM local_config");}
    synchronized int count(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE video IS NOT NULL");}
    synchronized int unpinnedCount(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE video IS NOT NULL AND pinned=0");}
    synchronized int pinnedCount(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE video IS NOT NULL AND pinned=1");}
    synchronized int archivedCount(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE cloud_object IS NOT NULL");}
    synchronized int pendingArchiveCount(){return number(getReadableDatabase(),"SELECT count(*) FROM local_swings WHERE video IS NOT NULL AND cloud_object IS NULL");}
    synchronized String space(){
        long bytes=0;
        try(Cursor c=getReadableDatabase().rawQuery("SELECT video FROM local_swings WHERE video IS NOT NULL",null)){
            while(c.moveToNext())bytes+=new File(folder,c.getString(0)).length();
        }
        int pinned=pinnedCount(),archived=archivedCount();
        String extra=(pinned>0?" · "+pinned+" pinned":"")+(archived>0?" · "+archived+" in Drive":"");
        return String.format(Locale.US,"%d / %d on phone%s   ·   %.1f MB\n%.1f GB free on phone",count(),limit(),extra,bytes/1e6,folder.getUsableSpace()/1e9);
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
        db.execSQL("UPDATE local_swings SET video=NULL,pinned=0 WHERE id=?",new Object[]{id});
    }
    private void trim(SQLiteDatabase db){trim(db,null);}
    private void trim(SQLiteDatabase db,String protectId){
        // Pinned swings never roll off. Among unpinned swings, roll off already-archived videos first, oldest first.
        ArrayList<String> ids=new ArrayList<>();
        String sql=protectId==null
            ?"SELECT id FROM local_swings WHERE video IS NOT NULL AND pinned=0 ORDER BY CASE WHEN cloud_object IS NOT NULL THEN 1 ELSE 0 END, rowid DESC LIMIT -1 OFFSET (SELECT keep FROM local_config)"
            :"SELECT id FROM local_swings WHERE video IS NOT NULL AND pinned=0 AND id!=? ORDER BY CASE WHEN cloud_object IS NOT NULL THEN 1 ELSE 0 END, rowid DESC LIMIT -1 OFFSET max(0,(SELECT keep FROM local_config)-1)";
        String[] args=protectId==null?null:new String[]{protectId};
        try(Cursor c=db.rawQuery(sql,args)){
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
        queue(movie,meta);
        index(meta);
    }
    synchronized void recover()throws Exception{
        sweep();
        for(File entry:pending(folder)){
            JSONObject meta=new JSONObject(new String(Files.readAllBytes(entry.toPath()),"UTF-8"));
            if(!entry.getName().equals(meta.getString("id")+".mp4.json")||!LOCAL.equals(meta.optString("host")))throw invalid("Invalid recording.");
            index(meta);
        }
    }
    synchronized List<String[]> unarchived(){
        ArrayList<String[]> items=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(
            "SELECT id,owner FROM local_swings WHERE video IS NOT NULL AND cloud_object IS NULL ORDER BY rowid ASC",null)){
            while(c.moveToNext())items.add(new String[]{c.getString(0),String.valueOf(c.getInt(1))});
        }
        return items;
    }
    synchronized void markArchived(String id,String objectName){
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            db.execSQL("UPDATE local_swings SET cloud_object=? WHERE id=?",new Object[]{objectName,id});
            db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=(SELECT owner FROM local_swings WHERE id=?)",new Object[]{id});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    synchronized void restoreVideo(String id,File tempFile)throws Exception{
        File dest=file(id);
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            if(number(db,"SELECT 1 FROM local_swings WHERE id=?",id)==0)throw invalid("Swing no longer exists.");
            Files.move(tempFile.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING);
            db.delete("local_files","id=?",new String[]{id});
            db.execSQL("UPDATE local_swings SET video=? WHERE id=?",new Object[]{dest.getName(),id});
            db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=(SELECT owner FROM local_swings WHERE id=?)",new Object[]{id});
            trim(db,id);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        sweep();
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
                    .put("source",m.has("reading")?m.getJSONObject("reading").optString("source","Launch monitor"):"Phone camera").put("fps",numbersOnly?0:m.getDouble("fps"))
                    .put("size",numbersOnly?0:movie.length()).put("shared",1).put("numbersOnly",numbersOnly)
                    .put("number",number(db,"SELECT count(*) FROM local_swings WHERE owner=?",""+owner)+1);
                if(m.has("reading")){
                    JSONObject r=new JSONObject(m.getJSONObject("reading").toString()).put("id",id).put("time",added/1000.)
                        .put("hand",m.getString("hand")).put("club",m.getString("club")).put("view",m.getString("view"));
                    entry.put("monitor",r).put("hasData",true);
                    if(m.optDouble("lead",0)>.75)entry.put("impact",m.getDouble("lead")-.45);
                }
                db.execSQL("INSERT INTO local_swings(id,owner,added,video,data,pinned,cloud_object) VALUES(?,?,?,?,?,0,NULL)",
                    new Object[]{id,owner,added,numbersOnly?null:movie.getName(),entry.toString()});
                db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=?",new Object[]{owner});
                LocalTraining.shot(db,owner,entry);
                trim(db);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        if(!numbersOnly)Files.deleteIfExists(new File(movie.getPath()+".json").toPath());
        sweep();
    }

    synchronized boolean updateClubSpeed(int owner,String id,ClubSpeedMath.Result r)throws Exception{
        if(r==null)return false;
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try{
            JSONObject entry=shot(owner,id);
            JSONObject m=entry.optJSONObject("monitor");
            boolean createdMonitor=false;
            if(m==null){
                m=new JSONObject().put("id",id).put("hand",entry.optString("hand"))
                    .put("club",entry.optString("club")).put("view",entry.optString("view"));
                if(Double.isFinite(r.ballSpeedMps))m.put("speed",r.ballSpeedMps);
                entry.put("monitor",m).put("hasData",true);
                createdMonitor=true;
            }
            if(!m.has("clubSpeed"))m.put("clubSpeed",r.clubSpeedMps);
            if(!m.has("smash")&&Double.isFinite(r.smash))m.put("smash",r.smash);
            m.put("clubSpeedSource",r.calibratedByLm?"Camera · LM-calibrated":"Camera");
            if(r.impactSec>0 && (entry.optJSONArray("marks")==null||entry.optJSONArray("marks").isNull(2)))
                entry.put("impact",r.impactSec);
            db.execSQL("UPDATE local_swings SET data=? WHERE owner=? AND id=?",new Object[]{entry.toString(),owner,id});
            db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=?",new Object[]{owner});
            db.setTransactionSuccessful();
            return createdMonitor||m.has("clubSpeed");
        }finally{db.endTransaction();}
    }

    synchronized JSONObject shot(int owner,String id)throws Exception{
        try(Cursor c=getReadableDatabase().rawQuery("SELECT data FROM local_swings WHERE owner=? AND id=? AND video IS NOT NULL",new String[]{""+owner,id})){
            if(!c.moveToFirst())throw invalid("Recording not on this phone. Download from cloud first.");
            return new JSONObject(c.getString(0));
        }
    }
    private JSONObject anyShot(int owner,String id)throws Exception{
        try(Cursor c=getReadableDatabase().rawQuery("SELECT data FROM local_swings WHERE owner=? AND id=? AND (video IS NOT NULL OR cloud_object IS NOT NULL)",new String[]{""+owner,id})){
            if(!c.moveToFirst())throw invalid("Swing no longer available. Refresh Swings.");
            return new JSONObject(c.getString(0));
        }
    }
    private void remove(int owner,JSONObject action)throws Exception{
        SQLiteDatabase db=getWritableDatabase();
        String kind=action.getString("action");
        boolean delete="delete".equals(kind),detach="detach".equals(kind),pin="pin".equals(kind),unpin="unpin".equals(kind);
        if(!delete&&!detach&&!pin&&!unpin)throw invalid("Choose an action.");
        db.beginTransaction();
        try{
            if(action.getLong("rev")!=number(db,"SELECT rev FROM local_profiles WHERE id=?",""+owner))throw new Rejected(409);
            JSONArray keys=action.getJSONArray("keys");
            for(int i=0;i<keys.length();i++){
                String id=keys.getString(i);
                if(pin||unpin){
                    shot(owner,id);
                    db.execSQL("UPDATE local_swings SET pinned=? WHERE id=? AND owner=?",new Object[]{pin?1:0,id,owner});
                    db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=?",new Object[]{owner});
                    if(unpin)trim(db);
                    continue;
                }
                anyShot(owner,id);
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
    synchronized boolean togglePin(int owner,String id)throws Exception{
        SQLiteDatabase db=getWritableDatabase();
        boolean next;
        db.beginTransaction();
        try{
            int cur=-1;
            try(Cursor c=db.rawQuery("SELECT pinned FROM local_swings WHERE id=? AND owner=? AND video IS NOT NULL",new String[]{id,""+owner})){
                if(c.moveToFirst())cur=c.getInt(0);
            }
            if(cur<0)throw invalid("Download this swing to your phone before starring it.");
            next=cur==0;
            db.execSQL("UPDATE local_swings SET pinned=? WHERE id=? AND owner=?",new Object[]{next?1:0,id,owner});
            db.execSQL("UPDATE local_profiles SET rev=rev+1 WHERE id=?",new Object[]{owner});
            if(!next)trim(db);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        sweep();
        return next;
    }
    synchronized JSONArray reviews(int owner)throws Exception{
        JSONArray items=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT data FROM local_reviews WHERE owner=? ORDER BY rowid DESC LIMIT ?",
                new String[]{""+owner,""+MAX_REVIEWS})){
            while(c.moveToNext())items.put(new JSONObject(c.getString(0)));
        }
        return items;
    }
    synchronized void trimReviews(int owner){
        getWritableDatabase().execSQL(
            "DELETE FROM local_reviews WHERE owner=? AND rowid NOT IN ("+
            "SELECT rowid FROM local_reviews WHERE owner=? ORDER BY rowid DESC LIMIT ?)",
            new Object[]{owner,owner,MAX_REVIEWS});
    }
    synchronized int nextSessionNumber(int owner){
        String key="session_seq_"+owner;
        int cur=aiPrefs.getInt(key,0);
        if(cur<=0){
            cur=number(getReadableDatabase(),"SELECT count(*) FROM local_reviews WHERE owner=?",""+owner);
        }
        int next=cur+1;
        aiPrefs.edit().putInt(key,next).apply();
        return next;
    }
    private static boolean clubMatches(String filter,String club){
        if(filter==null||filter.isEmpty()||"ALL".equalsIgnoreCase(filter))return true;
        if(filter.equalsIgnoreCase(club))return true;
        String normFilter=filter.trim().toUpperCase(Locale.ROOT);
        String normClub=club==null?"":club.trim().toUpperCase(Locale.ROOT);
        if(normFilter.equals(normClub))return true;
        for(int i=0;i<Square.CLUBS.length;i++){
            if(Square.CLUBS[i].equals(normFilter)&&normClub.startsWith(Square.CLUBS[i]))return true;
        }
        return false;
    }
    synchronized String profileHand(int owner){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT hand FROM local_profiles WHERE id=?",new String[]{""+owner})){
            if(c.moveToFirst()&&"LH".equalsIgnoreCase(c.getString(0)))return "LH";
        }
        return "RH";
    }
    synchronized List<CoachPhysics.Shot> sessionShots(int owner,long sinceMs,String clubCode,int maxCount){
        ArrayList<CoachPhysics.Shot> rows=new ArrayList<>();
        HashSet<String> seen=new HashSet<>();
        SQLiteDatabase db=getReadableDatabase();
        String activeHand=profileHand(owner);
        // 1. Read from local_swings (Square shots with/without video + camera-only video swings)
        String swingSql=sinceMs>0
            ?"SELECT id,video,data FROM local_swings WHERE owner=? AND added>=? ORDER BY rowid ASC"
            :"SELECT id,video,data FROM local_swings WHERE owner=? ORDER BY rowid DESC LIMIT "+Math.max(10,maxCount*4);
        String[] swingArgs=sinceMs>0?new String[]{""+owner,""+sinceMs}:new String[]{""+owner};
        try(Cursor c=db.rawQuery(swingSql,swingArgs)){
            while(c.moveToNext()){
                try{
                    String id=c.getString(0);
                    String clipId=c.isNull(1)?null:id;
                    JSONObject entry=new JSONObject(c.getString(2));
                    String club=entry.optString("club","");
                    if(!clubMatches(clubCode,club))continue;
                    String hand=activeHand;
                    String view=entry.optString("view","");
                    double impact=entry.isNull("impact")?Double.NaN:entry.optDouble("impact",Double.NaN);
                    JSONObject m=entry.optJSONObject("monitor");
                    if(m!=null&&m.has("speed")){
                        double speed=m.optDouble("speed",Double.NaN);
                        double vla=m.optDouble("vla",Double.NaN);
                        double hla=m.optDouble("hla",Double.NaN);
                        double spin=m.optDouble("spin",Double.NaN);
                        double axis=m.optDouble("axis",Double.NaN);
                        double back=m.optDouble("back",Double.NaN);
                        double side=m.optDouble("side",Double.NaN);
                        CoachPhysics.Shot s=CoachPhysics.Shot.fromMonitor(club,hand,speed,vla,hla,spin,axis,back,side,clipId,impact,view);
                        if(m.has("path")||m.has("face")||m.has("attack")||m.has("loft")||m.has("clubSpeed")||m.has("smash")){
                            s=s.withClubData(m.optDouble("path",Double.NaN),m.optDouble("face",Double.NaN),
                                m.optDouble("faceToPath",Double.NaN),m.optDouble("attack",Double.NaN),
                                m.optDouble("loft",Double.NaN),m.optDouble("clubSpeed",Double.NaN),
                                m.optDouble("smash",Double.NaN));
                        }
                        rows.add(s);
                        seen.add(id);
                    }else if(clipId!=null){
                        rows.add(new CoachPhysics.Shot(club,hand,Double.NaN,Double.NaN,Double.NaN,
                            Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,clipId,impact,view));
                        seen.add(id);
                    }
                    if(sinceMs<=0&&rows.size()>=maxCount)break;
                }catch(Exception ignored){}
            }
        }
        // 2. Also include training_points (manual shots or readings whose local_swings row is absent)
        if(sinceMs>0||rows.size()<maxCount){
            double sinceSec=sinceMs/1000.;
            String tpSql=sinceMs>0
                ?"SELECT id,clip,club,data FROM training_points WHERE owner=? AND at>=? ORDER BY rowid ASC"
                :"SELECT id,clip,club,data FROM training_points WHERE owner=? ORDER BY at DESC,rowid DESC LIMIT "+Math.max(10,maxCount*4);
            String[] tpArgs=sinceMs>0?new String[]{""+owner,""+sinceSec}:new String[]{""+owner};
            try(Cursor c=db.rawQuery(tpSql,tpArgs)){
                while(c.moveToNext()){
                    try{
                        String id=c.getString(0);
                        String clip=c.isNull(1)?null:c.getString(1);
                        if(seen.contains(id)||(clip!=null&&seen.contains(clip)))continue;
                        String club=c.getString(2);
                        if(!clubMatches(clubCode,club))continue;
                        JSONObject p=new JSONObject(c.getString(3));
                        String hand=activeHand;
                        double speedMs=p.isNull("speed")?Double.NaN:p.optDouble("speed",Double.NaN);
                        double speedMph=Double.isFinite(speedMs)?speedMs/.44704:Double.NaN;
                        double vla=p.isNull("vla")?Double.NaN:p.optDouble("vla",Double.NaN);
                        double hla=p.isNull("hla")?Double.NaN:p.optDouble("hla",Double.NaN);
                        double spin=p.isNull("spin")?Double.NaN:p.optDouble("spin",Double.NaN);
                        double axis=p.isNull("axis")?Double.NaN:p.optDouble("axis",Double.NaN);
                        double carry=p.isNull("carry")?Double.NaN:p.optDouble("carry",Double.NaN);
                        double offline=p.isNull("side")?Double.NaN:p.optDouble("side",Double.NaN);
                        double back=Double.isFinite(spin)&&Double.isFinite(axis)?spin*Math.cos(Math.toRadians(axis)):Double.NaN;
                        double side=Double.isFinite(spin)&&Double.isFinite(axis)?spin*Math.sin(Math.toRadians(axis)):Double.NaN;
                        rows.add(new CoachPhysics.Shot(club,hand,speedMph,vla,hla,spin,back,side,axis,carry,offline,null,Double.NaN));
                        seen.add(id);
                        if(sinceMs<=0&&rows.size()>=maxCount)break;
                    }catch(Exception ignored){}
                }
            }
        }
        if(sinceMs<=0)Collections.reverse(rows);
        if(sinceMs<=0&&rows.size()>maxCount)return new ArrayList<>(rows.subList(rows.size()-maxCount,rows.size()));
        return rows;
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
        try(Cursor c=db.rawQuery("SELECT s.data,s.video,s.pinned,s.cloud_object,(SELECT count(*) FROM local_reviews r WHERE r.owner=s.owner AND instr(r.data,s.id)>0) FROM local_swings s WHERE s.owner=? AND (s.video IS NOT NULL OR s.cloud_object IS NOT NULL) ORDER BY s.rowid DESC",new String[]{""+owner})){
            while(c.moveToNext()){
                JSONObject item=new JSONObject(c.getString(0))
                    .put("onDevice",!c.isNull(1))
                    .put("pinned",c.getInt(2)!=0)
                    .put("archived",!c.isNull(3))
                    .put("historyCount",c.getInt(4));
                if(!c.isNull(3))item.put("cloudObject",c.getString(3));
                list.put(item);
            }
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
        }catch(Rejected|RejectedMessage e){throw e;}
        catch(IllegalArgumentException e){throw invalid(e.getMessage()==null?"Check your selections.":e.getMessage());}
        catch(Exception e){throw invalid("Couldn’t complete this phone action. Try again.");}
    }
}
