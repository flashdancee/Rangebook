package com.rangebook.camera;

import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.LocalDrills.*;

/** Run with the platform JSON and SQLite classes. Uses only a disposable in-memory database. */
public final class LocalTrainingTest {
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
    }
    private static JSONObject find(JSONArray a,String key,String value)throws Exception{
        for(int i=0;i<a.length();i++)if(value.equals(a.getJSONObject(i).optString(key)))return a.getJSONObject(i);
        throw new AssertionError("Missing "+value);
    }
    private static JSONObject request(SQLiteDatabase db,JSONObject body)throws Exception{
        return LocalTraining.request(db,1,"training",body);
    }
    private static void reject(SQLiteDatabase db,JSONObject body)throws Exception{
        try{request(db,body);throw new AssertionError("Unexpected acceptance of "+body.optString("op"));}
        catch(IllegalArgumentException expected){}
    }
    private static JSONObject swing(String clip,String club,double at){
        return obj("id",clip,"club",club,"hand","RH","monitor",obj("kind","full","id","monitor-"+clip,"time",at,
            "speed",50,"spin",4500,"vla",16,"hla",0,"axis",0));
    }
    private static JSONObject shot(double carry,double side){
        return obj("club","7I","length","Full","carry",carry,"side",side,"estimated",false);
    }
    private static void rules()throws Exception{
        JSONArray catalog=catalog(new JSONArray());
        check(catalog.length()==15,"catalog");
        for(int i=0;i<catalog.length();i++){
            JSONObject spec=catalog.getJSONObject(i);
            String drill=spec.getString("id");
            JSONObject config=start(obj("drill",drill),1);
            List<JSONObject> points=new ArrayList<>();
            Set<Integer> distances=new HashSet<>();
            JSONObject summary=summarize(config,points,false);
            while(summary.optString("status").equals("active")){
                JSONObject step=summary.getJSONObject("step");
                int target=step.getInt("target");
                distances.add(target);
                JSONObject p=shot(target,0);
                if(drill.equals("nine"))p.put("launch",points.size()<3?13:points.size()<6?20:21).put("curve",step.getString("shape"));
                points.add(p);
                summary=summarize(config,points,false);
                check(points.size()<=spec.getInt("count"),"bounded "+drill);
            }
            check(summary.getInt("score")==100&&summary.getString("status").equals("complete"),"perfect "+drill);
            check(points.size()==(drill.equals("ladder")?7:drill.equals("pressure")?3:spec.getInt("count")),"count "+drill);
            if(drill.equals("shuffle"))check(distances.size()==9,"unique targets");
            if(drill.equals("combine")){
                JSONArray blocks=summary.getJSONArray("blocks");
                check(blocks.length()==6&&blocks.getJSONObject(0).getInt("count")==9&&blocks.getJSONObject(5).getInt("count")==6,"combine blocks");
                blocks.getJSONObject(5).put("score",32);
                JSONObject prefs=obj("goal","Wedge control","days",3,"minutes",30,"cue","Smooth");
                JSONArray plan=weekly(prefs,Arrays.asList(summary),1700000000);
                check(plan.getJSONObject(1).getString("drill").equals("driver"),"weakest Combine block");
            }
        }
        JSONObject ladder=start(obj("drill","ladder"),1);
        JSONObject s=summarize(ladder,Arrays.asList(shot(40,0),shot(60,11)),false);
        check(s.getJSONObject("step").getInt("target")==60&&s.getInt("score")==14,"repeat missed rung");
        JSONObject pressure=start(obj("drill","pressure"),1);
        s=summarize(pressure,Arrays.asList(shot(140,0),shot(140,0),shot(140,13),shot(140,0)),false);
        check(s.getInt("score")==67&&s.optString("summary").contains("Streak 1"),"pressure reset and best");
        s=summarize(start(obj("drill","fairway"),1),Arrays.asList(shot(159,0),shot(202,15)),false);
        check(s.getInt("score")==50,"minimum carry and inclusive fairway edge");
        s=summarize(start(obj("drill","darts"),1),Arrays.asList(shot(80,2),shot(80,5),shot(80,10),shot(80,15),shot(80,16)),false);
        check(s.getInt("score")==50,"darts boundaries");
        List<JSONObject> gap=Arrays.asList(shot(100,0),shot(150,0),shot(155,0));
        s=summarize(start(obj("drill","gapping"),1),gap,false);
        check(s.getInt("score")==60&&gap.get(0).getInt("score")==0,"recompute gapping centre");
    }
    private static void equipment()throws Exception{
        List<JSONObject> points=new ArrayList<>();
        for(int i=0;i<40;i++){
            points.add(shot(i<30?160:200,0).put("club","7I"));
            points.add(shot(154,0).put("club","8I"));
            points.add(shot(130,0).put("club","9I"));
            points.add(shot(60,0).put("club","7I").put("partial",true));
        }
        JSONArray bag=new JSONArray(),matrix=new JSONArray();
        LocalStats.equipment(obj("7I",obj(),"8I",obj(),"9I",obj()),points,bag,matrix);
        check(bag.getJSONObject(0).getInt("n")==30&&bag.getJSONObject(0).getInt("carry")==160,"stock cap");
        check(bag.getJSONObject(1).getString("flag").equals("Overlap")&&bag.getJSONObject(1).getInt("gap")==6,"gap overlap");
        check(bag.getJSONObject(2).getString("flag").equals("Wide gap")&&bag.getJSONObject(2).getString("above").equals("8I"),"wide gap");
    }
    private static void coaching()throws Exception{
        JSONArray points=new JSONArray();
        for(int i=0;i<10;i++){
            JSONObject s=swing("A"+i,"7I",1000-i);
            s.getJSONObject("monitor").put("hla",3).put("axis",8);
            JSONObject p=LocalStats.monitor(s);
            check(p.getString("shape").equals("Push fade"),"RH shape");
            points.put(p);
            points.put(LocalStats.monitor(s.put("hand","LH")));
            points.put(shot(140,0));
        }
        List<LocalStats.Group> groups=LocalStats.groups(points,"");
        check(groups.size()==3,"separate hands and sources");
        check(groups.get(0).radius(false)==0&&groups.get(0).spread("speed"," mph").equals("0 mph"),"identical group");
        String coach=LocalStats.advice(points);
        check(coach.contains("previous 5")&&coach.contains("right")&&coach.contains("Median start"),"direction advice");
        check(LocalStats.monitor(obj("monitor",obj("kind","putt")))==null,"no putts");
        check(LocalStats.monitor(swing("a","7I",1).put("course",true))==null,"no course shots");
    }
    private static void database(SQLiteDatabase db)throws Exception{
        db.execSQL("CREATE TABLE local_profiles(id INTEGER PRIMARY KEY,name TEXT,hand TEXT,rev INTEGER)");
        db.execSQL("INSERT INTO local_profiles VALUES(1,'First','RH',0),(2,'Second','LH',0)");
        db.execSQL("CREATE TABLE local_swings(id TEXT PRIMARY KEY,owner INTEGER,added INTEGER,video TEXT,data TEXT)");
        LocalTraining.initialize(db);LocalTraining.initialize(db);
        JSONObject initial=request(db,null);
        check(initial.isNull("active")&&initial.getJSONArray("plan").length()==3,"defaults");
        reject(db,obj("op","profile","profile",obj("days",0)));
        reject(db,obj("op","profile","profile",obj("days",2.5)));
        request(db,obj("op","profile","profile",obj("goal","Distance control","focus","  short   game  ","days",4,"minutes",20)));
        check(LocalTraining.context(db,1).contains("short game")&&!LocalTraining.context(db,2).contains("short game"),"owner context");
        JSONObject settings=request(db,obj("op","bag","club","7I","loft",35,"label","Iron"));
        check(find(settings.getJSONArray("bag"),"code","7I").getString("label").equals("Iron"),"equipment");
        check(settings.getJSONArray("plan").length()==4&&settings.getJSONArray("plan").getJSONObject(3).getString("drill").equals("pin"),"short week");
        reject(db,obj("op","start","drill","wedge","club","7I"));
        JSONObject active=request(db,obj("op","start","drill","wedge","club","SW","length","Hip")).getJSONObject("active");
        reject(db,obj("op","start","drill","warm"));
        String session=active.getString("id");
        double now=active.getDouble("created");
        LocalTraining.shot(db,1,swing("old","SW",now-1));
        LocalTraining.shot(db,1,swing("wrong","7I",now+1));
        check(request(db,null).getJSONObject("active").getInt("count")==0,"late and wrong club");
        JSONObject manual=obj("op","manual","session",session,"index",0,"club","SW","token","test-token-000","carry",50,"side",1);
        request(db,manual);request(db,manual);
        reject(db,manual.put("token","test-token-001"));
        for(int i=1;i<5;i++)request(db,manual.put("token","test-token-00"+i).put("index",i).put("carry",50+i));
        JSONObject result=request(db,manual);
        check(result.isNull("active")&&result.getJSONArray("matrix").getJSONObject(0).getInt("carry")==52,"wedge and retried final shot");
        check(find(result.getJSONArray("bag"),"code","SW").getInt("n")==1,"exclude short wedges");
        check(result.getJSONArray("leaderboard").length()==0,"practice unranked");
        check(LocalTraining.request(db,2,"training",null).getJSONArray("points").length()==0,"owner isolation");
        active=request(db,obj("op","start","drill","nine")).getJSONObject("active");
        reject(db,manual.put("session",active.getString("id")).put("token","test-token-100").put("index",0));
        request(db,obj("op","end","session",active.getString("id")));
        active=request(db,obj("op","start","drill","gapping","club","7I")).getJSONObject("active");
        for(int i=0;i<5;i++){
            String id="swing"+i;
            db.execSQL("INSERT INTO local_swings VALUES(?,1,1,'clip.mp4','{}')",new Object[]{id});
            JSONObject shot=swing(id,"7I",active.getDouble("created")+1+i);
            LocalTraining.shot(db,1,shot);LocalTraining.shot(db,1,shot);
        }
        result=request(db,null);
        check(result.isNull("active")&&result.getJSONArray("history").getJSONObject(0).getInt("count")==5,"deduplicated and complete");
        check(find(result.getJSONArray("drills"),"id","iron").getInt("target")==157,"personalized carry");
        check(LocalTraining.advice(db,1).contains("157.1 yd"),"launch advice");
        check(LocalTraining.context(db,1).contains("Club gapping")&&!LocalTraining.context(db,1).contains("swing4"),"aggregate consent context");
        db.execSQL("UPDATE local_swings SET video=NULL WHERE id='swing4'");
        result=LocalTraining.request(db,1,"training?club=7I",null);
        check(result.getJSONArray("points").length()==6&&result.getJSONArray("points").getJSONObject(0).getString("clip").isEmpty(),"retain readings");
        JSONArray saved=result.getJSONArray("history").getJSONObject(0).getJSONArray("points");
        check(saved.getJSONObject(4).getString("clip").isEmpty()&&saved.getJSONObject(0).getString("clip").equals("swing0"),"live replay links");
        active=request(db,obj("op","start","drill","pin")).getJSONObject("active");
        for(int i=0;i<5;i++)LocalTraining.shot(db,1,swing("pin"+i,"PW",active.getDouble("created")+1+i));
        check(LocalTraining.request(db,2,"training",null).getJSONArray("leaderboard").length()==1,"local board");
        LocalTraining.delete(db,2,"pin2");
        check(request(db,null).getJSONArray("leaderboard").length()==1,"cross-owner delete ignored");
        LocalTraining.delete(db,1,"pin2");
        result=request(db,null);
        check(result.getJSONArray("leaderboard").length()==0&&result.isNull("active"),"unrank incomplete and never reopen");
        check(result.getJSONArray("history").getJSONObject(0).getInt("count")==4,"delete actual shot");
        active=request(db,obj("op","start","drill","ladder")).getJSONObject("active");
        LocalTraining.shot(db,1,swing("ladder1","7I",active.getDouble("created")+1));
        LocalTraining.delete(db,1,"ladder1");
        check(request(db,null).getJSONObject("active").getInt("count")==0,"correct active session after delete");
        request(db,obj("op","end","session",active.getString("id")));
        check(request(db,null).getJSONArray("history").length()==3,"skip empty ended sessions");
        check(!LocalTraining.request(db,1,"training/pulse",null).optString("seq").equals(initial.optString("seq")),"pulse changes");
    }
    public static void main(String[] args)throws Exception{
        rules();equipment();coaching();
        try(SQLiteDatabase db=SQLiteDatabase.create(null)){database(db);}
        System.out.println("Offline drills, coaching, calibration, SQLite history, retention and owner isolation passed.");
    }
}
