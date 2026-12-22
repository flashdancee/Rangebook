package com.rangebook.camera;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.LocalDrills.*;
import static com.rangebook.camera.TrainingMath.format;

/** Per-golfer state. The phone library owns the transaction containing the swing and its score. */
final class LocalTraining {
    static void initialize(SQLiteDatabase db){
        db.execSQL("CREATE TABLE IF NOT EXISTS training_settings(owner INTEGER PRIMARY KEY,generation INTEGER NOT NULL DEFAULT 0,profile TEXT,equipment TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS training_runs(id TEXT PRIMARY KEY,owner INTEGER NOT NULL,drill TEXT NOT NULL,"+
            "created REAL NOT NULL,config TEXT NOT NULL,status TEXT NOT NULL,score INTEGER,summary TEXT NOT NULL)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS training_active ON training_runs(owner) WHERE status='active'");
        db.execSQL("CREATE INDEX IF NOT EXISTS training_history ON training_runs(owner,status,created)");
        // A retained reading belongs to the golfer even if its movie has rolled off the phone.
        db.execSQL("CREATE TABLE IF NOT EXISTS training_points(owner INTEGER NOT NULL,id TEXT NOT NULL,clip TEXT,run TEXT,"+
            "club TEXT NOT NULL,at REAL NOT NULL,stock INTEGER NOT NULL,calibration INTEGER NOT NULL,data TEXT NOT NULL,"+
            "PRIMARY KEY(owner,id),UNIQUE(owner,clip))");
        db.execSQL("CREATE INDEX IF NOT EXISTS training_session ON training_points(owner,run)");
        db.execSQL("CREATE INDEX IF NOT EXISTS training_recent ON training_points(owner,at)");
        db.execSQL("CREATE INDEX IF NOT EXISTS training_club ON training_points(owner,club,at)");
        db.execSQL("CREATE INDEX IF NOT EXISTS training_stock ON training_points(owner,stock,club,at)");
    }
    private static double now(){return System.currentTimeMillis()/1000.;}
    private static Cursor query(SQLiteDatabase db,String sql,Object... values){
        String[] args=new String[values.length];
        for(int i=0;i<values.length;i++)args[i]=String.valueOf(values[i]);
        return db.rawQuery(sql,args);
    }
    private static JSONObject pulse(SQLiteDatabase db,int owner){
        try(Cursor c=query(db,"SELECT g.rev,coalesce(t.generation,0),"+
            "(SELECT id FROM local_swings WHERE owner=g.id AND video IS NOT NULL ORDER BY rowid DESC LIMIT 1),"+
            "(SELECT count(*) FROM training_runs WHERE status='complete') "+
            "FROM local_profiles g LEFT JOIN training_settings t ON t.owner=g.id WHERE g.id=?",owner)){
            if(!c.moveToFirst())throw new IllegalArgumentException("Select a golfer.");
            long rev=c.getLong(0);
            return obj("rev",rev,"latest",c.isNull(2)?"":c.getString(2),
                "seq",rev+"."+c.getLong(1)+"."+c.getLong(3)+"."+monday(now()));
        }
    }
    private static void changed(SQLiteDatabase db,int owner){
        db.execSQL("INSERT OR IGNORE INTO training_settings(owner) VALUES(?)",new Object[]{owner});
        db.execSQL("UPDATE training_settings SET generation=generation+1 WHERE owner=?",new Object[]{owner});
    }
    private static final class Settings {
        JSONObject profile,equipment;
        Settings(SQLiteDatabase db,int owner)throws JSONException{
            try(Cursor c=query(db,"SELECT profile,equipment FROM training_settings WHERE owner=?",owner)){
                if(c.moveToFirst()){
                    if(!c.isNull(0))profile=new JSONObject(c.getString(0));
                    if(!c.isNull(1))equipment=new JSONObject(c.getString(1));
                }
            }
            if(profile==null)profile=obj("goal","All-round game","days",3,"minutes",30,"focus","","cue","","handicap",null,"target",null);
            if(equipment==null){
                equipment=new JSONObject();
                for(String club:"DR 3W 5W 4I 5I 6I 7I 8I 9I PW GW SW LW".split(" "))equipment.put(club,obj("label","","loft",null));
            }
        }
        private String clean(Object value,int length){
            if(!(value instanceof String)||((String)value).length()>length)throw new IllegalArgumentException("Use up to "+length+" characters.");
            return ((String)value).trim().replaceAll("\\s+"," ");
        }
        void edit(JSONObject body)throws JSONException{
            if("profile".equals(body.optString("op"))){
                JSONObject p=body.optJSONObject("profile");
                if(p==null)throw new IllegalArgumentException("Select training preferences.");
                if(p.has("goal"))profile.put("goal",choice(p.opt("goal"),GOALS.keySet()));
                if(p.has("days"))profile.put("days",required(p.opt("days"),1,7,true));
                if(p.has("minutes"))profile.put("minutes",required(p.opt("minutes"),10,90,true));
                for(String key:new String[]{"focus","cue"})if(p.has(key))profile.put(key,clean(p.opt(key),100));
                for(String key:new String[]{"handicap","target"})if(p.has(key))
                    profile.put(key,p.isNull(key)?JSONObject.NULL:required(p.opt(key),-10,54,false));
            }else{
                String code=choice(body.opt("club"),CLUBS.keySet());
                if("removeClub".equals(body.optString("op")))equipment.remove(code);
                else equipment.put(code,obj("label",body.has("label")?clean(body.opt("label"),60):"",
                    "loft",body.isNull("loft")?null:required(body.opt("loft"),0,75,false)));
            }
        }
    }
    private static JSONObject active(SQLiteDatabase db,int owner)throws JSONException{
        try(Cursor c=query(db,"SELECT config FROM training_runs WHERE owner=? AND status='active'",owner)){
            return c.moveToFirst()?new JSONObject(c.getString(0)):null;
        }
    }
    private static List<JSONObject> runPoints(SQLiteDatabase db,int owner,String run)throws JSONException{
        List<JSONObject> points=new ArrayList<>();
        try(Cursor c=query(db,"SELECT data FROM training_points WHERE owner=? AND run=? ORDER BY rowid",owner,run)){
            while(c.moveToNext())points.add(new JSONObject(c.getString(0)));
        }
        return points;
    }
    private static void save(SQLiteDatabase db,int owner,JSONObject config,List<JSONObject> points,boolean ended)throws JSONException{
        JSONObject s=summarize(config,points,ended);
        String id=s.getString("id");
        // Empty streak/ladder sessions display zero while running. They should not displace history.
        Object score=s.isNull("score")||s.getInt("count")==0?null:s.getInt("score");
        db.execSQL("INSERT INTO training_runs(id,owner,drill,created,config,status,score,summary) VALUES(?,?,?,?,?,?,?,?) "+
            "ON CONFLICT(id) DO UPDATE SET status=excluded.status,score=excluded.score,summary=excluded.summary",
            new Object[]{id,owner,s.getString("drill"),s.getDouble("created"),config.toString(),s.getString("status"),score,s.toString()});
        // A deletion can shift the remaining targets or complete a streak early.
        for(int i=0;i<points.size();i++){
            JSONObject p=points.get(i);
            boolean counted=i<s.getInt("count");
            if(!counted){
                for(String field:new String[]{"radius","lane","title","calibration","partial","score","hit","miss"})p.remove(field);
                p.put("target",0).put("length","Full");
            }
            db.execSQL("UPDATE training_points SET run=?,data=?,stock=?,calibration=? WHERE owner=? AND id=?",
                new Object[]{counted?id:null,p.toString(),!p.optBoolean("partial")&&"Full".equals(p.optString("length"))?1:0,
                    p.optBoolean("calibration")?1:0,owner,p.getString("id")});
        }
    }
    private static void append(SQLiteDatabase db,int owner,JSONObject point,String clip,JSONObject config)throws JSONException{
        db.execSQL("INSERT INTO training_points(owner,id,clip,club,at,stock,calibration,data) VALUES(?,?,?,?,?,1,0,?)",
            new Object[]{owner,point.getString("id"),clip,point.getString("club"),point.getDouble("at"),point.toString()});
        if(config!=null){
            List<JSONObject> rows=runPoints(db,owner,config.getString("id"));
            rows.add(point);
            save(db,owner,config,rows,false);
        }
        changed(db,owner);
    }
    private static boolean recorded(SQLiteDatabase db,int owner,String id,String clip){
        try(Cursor c=query(db,"SELECT 1 FROM training_points WHERE owner=? AND (id=? OR clip=?) LIMIT 1",owner,id,clip)){
            return c.moveToFirst();
        }
    }
    static void shot(SQLiteDatabase db,int owner,JSONObject swing)throws JSONException{
        JSONObject p=LocalStats.monitor(swing);
        if(p==null)return;
        String clip=swing.getString("id");
        if(recorded(db,owner,p.getString("id"),clip))return;
        JSONObject config=active(db,owner);
        if(config!=null&&(p.getDouble("at")<config.getDouble("created")||!qualifies(config,p)))config=null;
        append(db,owner,p,clip,config);
    }
    static void delete(SQLiteDatabase db,int owner,String clipId)throws JSONException{
        if(clipId==null||clipId.isEmpty())return;
        JSONObject config=null;
        boolean ended=false;
        try(Cursor c=query(db,"SELECT r.config,r.status FROM training_points p LEFT JOIN training_runs r ON p.run=r.id AND r.owner=p.owner "+
            "WHERE p.owner=? AND p.clip=?",owner,clipId)){
            if(!c.moveToFirst())return;
            if(!c.isNull(0))config=new JSONObject(c.getString(0));
            ended=!"active".equals(c.getString(1));
        }
        db.execSQL("DELETE FROM training_points WHERE owner=? AND clip=?",new Object[]{owner,clipId});
        if(config!=null)save(db,owner,config,runPoints(db,owner,config.getString("id")),ended);
        changed(db,owner);
    }
    private static void mutate(SQLiteDatabase db,int owner,Settings settings,JSONObject body)throws JSONException{
        String op=body.optString("op");
        if(op.equals("profile")||op.equals("bag")||op.equals("removeClub")){
            settings.edit(body);
            changed(db,owner);
            db.execSQL("UPDATE training_settings SET profile=?,equipment=? WHERE owner=?",
                new Object[]{settings.profile.toString(),settings.equipment.toString(),owner});
            return;
        }
        JSONObject config=active(db,owner);
        if(op.equals("start")){
            if(config!=null)throw new IllegalArgumentException("A session is already running. Resume or end it first.");
            save(db,owner,start(body,now()),Collections.emptyList(),false);
            changed(db,owner);
            return;
        }
        String token=body.optString("token","");
        if(op.equals("manual")){
            if(!(body.opt("token") instanceof String)||!token.matches("[a-zA-Z0-9_-]{12,64}"))throw new IllegalArgumentException("Invalid shot ID.");
            if(recorded(db,owner,"manual-"+token,""))return;
        }else if(!op.equals("end"))throw new IllegalArgumentException("Unknown training action.");
        if(config==null||!config.getString("id").equals(body.optString("session")))
            throw new IllegalArgumentException("Session changed. Refresh to see the latest shots.");
        if(op.equals("end")){
            save(db,owner,config,runPoints(db,owner,config.getString("id")),true);
            changed(db,owner);
            return;
        }
        try(Cursor c=query(db,"SELECT g.hand,(SELECT count(*) FROM training_points WHERE owner=g.id AND run=?) FROM local_profiles g WHERE g.id=?",
                config.getString("id"),owner)){
            if(!c.moveToFirst()||!(body.opt("index") instanceof Integer||body.opt("index") instanceof Long)||c.getLong(1)!=body.optLong("index"))
                throw new IllegalArgumentException("Another shot arrived. Check the new target and try again.");
            JSONObject p=obj("id","manual-"+token,"hand",c.getString(0),"club",choice(body.opt("club"),CLUBS.keySet()),
                "carry",required(body.opt("carry"),0,450,false),"side",required(body.opt("side"),-250,250,false),
                "at",now(),"estimated",false,"shape","Entered","axis",null,"speed",null,"length","Full");
            if(!qualifies(config,p))throw new IllegalArgumentException("Match the calibration club or use a launch monitor for Nine windows.");
            append(db,owner,p,null,config);
        }
    }

    // Resolve replay links at read time for both recent shots and old sessions.
    private static final String POINTS="SELECT p.data,s.id,p.run FROM training_points p "+
        "LEFT JOIN local_swings s ON s.owner=p.owner AND s.id=p.clip AND s.video IS NOT NULL WHERE p.owner=? ";
    private static JSONObject point(Cursor c)throws JSONException{
        return new JSONObject(c.getString(0)).put("clip",c.isNull(1)?"":c.getString(1));
    }
    private static JSONArray recent(SQLiteDatabase db,int owner,String club)throws JSONException{
        JSONArray points=new JSONArray();
        boolean filter=!club.isEmpty();
        try(Cursor c=query(db,POINTS+(filter?"AND p.club=? ":"")+"ORDER BY p.at DESC,p.rowid DESC LIMIT 300",
            filter?new Object[]{owner,club}:new Object[]{owner})){
            while(c.moveToNext())points.put(point(c));
        }
        return points;
    }
    private static List<JSONObject> sessions(SQLiteDatabase db,int owner,boolean completedOnly)throws JSONException{
        Map<String,JSONObject> runs=new LinkedHashMap<>();
        String selection=completedOnly?"status='complete' ORDER BY rowid DESC LIMIT 3":
            "(status='active' OR score IS NOT NULL) ORDER BY rowid DESC LIMIT 31";
        try(Cursor c=query(db,"SELECT summary FROM training_runs WHERE owner=? AND "+selection,owner)){
            while(c.moveToNext()){
                JSONObject s=new JSONObject(c.getString(0));
                if(s.optInt("count")>0||"active".equals(s.optString("status")))
                    runs.put(s.getString("id"),s.put("points",new JSONArray()));
            }
        }
        if(!runs.isEmpty()){
            List<Object> args=new ArrayList<>();
            args.add(owner);args.addAll(runs.keySet());
            String parameters=String.join(",",Collections.nCopies(runs.size(),"?"));
            try(Cursor c=query(db,POINTS+"AND p.run IN ("+parameters+") ORDER BY p.rowid",args.toArray())){
                while(c.moveToNext())runs.get(c.getString(2)).getJSONArray("points").put(point(c));
            }
        }
        return new ArrayList<>(runs.values());
    }
    private static JSONArray plan(SQLiteDatabase db,int owner,JSONObject profile)throws JSONException{
        double now=now();
        long start=monday(now);
        List<JSONObject> summaries=new ArrayList<>();
        // Completed this week, five prior results and the latest earlier Combine.
        try(Cursor c=query(db,"SELECT summary FROM training_runs WHERE owner=? AND status='complete' AND (created>=? OR "+
            "rowid IN (SELECT rowid FROM training_runs WHERE owner=? AND status='complete' AND created<? ORDER BY rowid DESC LIMIT 5) OR "+
            "rowid=(SELECT max(rowid) FROM training_runs WHERE owner=? AND drill='combine' AND status='complete' AND created<?)) "+
            "ORDER BY rowid DESC",owner,start,owner,start,owner,start)){
            while(c.moveToNext())summaries.add(new JSONObject(c.getString(0)));
        }
        return weekly(profile,summaries,now);
    }
    private static JSONArray leaderboard(SQLiteDatabase db){
        JSONArray result=new JSONArray();
        try(Cursor c=query(db,"SELECT g.name,r.drill,max(r.score) FROM training_runs r JOIN local_profiles g ON g.id=r.owner "+
            "WHERE r.status='complete' GROUP BY r.drill,r.owner ORDER BY max(r.score) DESC,g.name")){
            while(c.moveToNext())if(ranked(c.getString(1)))
                result.put(obj("golfer",c.getString(0),"drill",c.getString(1),"score",c.getInt(2)));
        }
        return result;
    }
    private static List<JSONObject> calibration(SQLiteDatabase db,int owner)throws JSONException{
        List<JSONObject> measurements=new ArrayList<>();
        // Keep JSON decoding bounded for golfers who retain thousands of stock readings.
        try(Cursor c=query(db,"SELECT data FROM training_points WHERE owner=? AND (calibration=1 OR rowid IN "+
            "(SELECT x FROM (SELECT rowid AS x,row_number() OVER (PARTITION BY club ORDER BY at DESC,rowid DESC) AS n "+
            "FROM training_points WHERE owner=? AND stock=1) WHERE n<=30)) ORDER BY at DESC,rowid DESC",owner,owner)){
            while(c.moveToNext())measurements.add(new JSONObject(c.getString(0)));
        }
        return measurements;
    }
    static JSONObject request(SQLiteDatabase db,int owner,String path,JSONObject body)throws JSONException{
        if("training/pulse".equals(path)&&body==null)return pulse(db,owner);
        String filter="";
        if(path.startsWith("training?club=")&&body==null)filter=choice(path.substring("training?club=".length()),CLUBS.keySet());
        else if(!"training".equals(path))throw new IllegalArgumentException("Unknown training request.");
        Settings settings=new Settings(db,owner);
        if(body!=null)mutate(db,owner,settings,body);
        JSONArray clubs=new JSONArray(),history=new JSONArray(),bag=new JSONArray(),matrix=new JSONArray();
        CLUBS.forEach((code,name)->clubs.put(obj("code",code,"name",name)));
        JSONObject active=null;
        for(JSONObject s:sessions(db,owner,false)){
            if("active".equals(s.getString("status")))active=s;
            else if(history.length()<30)history.put(s);
        }
        LocalStats.equipment(settings.equipment,calibration(db,owner),bag,matrix);
        return pulse(db,owner).put("profile",settings.profile).put("goals",new JSONArray(GOALS.keySet()))
            .put("lengths",new JSONArray(LENGTHS)).put("clubs",clubs).put("bag",bag).put("matrix",matrix)
            .put("drills",catalog(bag)).put("active",active==null?JSONObject.NULL:active).put("history",history)
            .put("plan",plan(db,owner,settings.profile)).put("leaderboard",leaderboard(db)).put("points",recent(db,owner,filter));
    }
    static String advice(SQLiteDatabase db,int owner)throws JSONException{
        return LocalStats.advice(recent(db,owner,""));
    }

    /** Only included by the caller when the golfer explicitly requests training context. */
    static String context(SQLiteDatabase db,int owner)throws JSONException{
        JSONObject profile=new Settings(db,owner).profile;
        List<String> lines=new ArrayList<>();
        lines.add("Training goal · "+profile.getString("goal"));
        lines.add("Practice · "+profile.getInt("days")+" days per week, "+profile.getInt("minutes")+" min each");
        String[] fields={"focus","cue","handicap","target"},labels={"Priority","Swing thought","Handicap","Target handicap"};
        for(int i=0;i<fields.length;i++)if(!profile.isNull(fields[i])&&!profile.optString(fields[i]).isEmpty())
            lines.add(labels[i]+" · "+profile.optString(fields[i]));
        for(JSONObject s:sessions(db,owner,true)){
            lines.add(s.getString("name")+" · "+s.getInt("score")+"/100 · "+s.getString("summary"));
            if(s.getString("drill").equals("combine")){
                JSONArray blocks=s.getJSONArray("blocks");
                List<String> scores=new ArrayList<>();
                for(int i=0;i<blocks.length();i++){
                    JSONObject b=blocks.getJSONObject(i);
                    scores.add(b.getString("title")+" "+b.getInt("score")+"/100");
                }
                lines.add("Skills · "+String.join(", ",scores));
            }else if(s.getInt("count")>=3){
                JSONArray points=s.getJSONArray("points");
                boolean estimates=false;
                double[] offsets=new double[points.length()];
                for(int i=0;i<points.length();i++){
                    JSONObject p=points.getJSONObject(i);
                    estimates|=p.optBoolean("estimated");
                    offsets[i]=p.getDouble("side");
                }
                lines.add("Median lateral finish · "+format(TrainingMath.median(offsets))+" yd (positive right, "+
                    (estimates?"includes launch estimates":"entered")+")");
            }
        }
        return String.join("\n",lines);
    }
}
