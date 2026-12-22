package com.rangebook.camera;

import java.util.*;
import org.json.*;
import static com.rangebook.camera.TrainingMath.*;

/** Phone rules for drills.py. Distances in yards, positive offsets to the right. */
final class LocalDrills {
    static final Map<String,String> CLUBS=new LinkedHashMap<>(), GOALS=new LinkedHashMap<>();
    static final List<String> LENGTHS=Arrays.asList("Hip","Shoulder","Three-quarter","Full");
    private static final Map<String,JSONObject> CATALOG=new LinkedHashMap<>();
    private static final Set<String> PARTIAL=new HashSet<>(Arrays.asList("warm","darts","ladder","pin","shuffle","nine","combine"));
    static {
        CLUBS.put("DR","Driver");
        for(int i:new int[]{3,5,7})CLUBS.put(i+"W",i+" wood");
        for(int i=3;i<=5;i++)CLUBS.put(i+"H",i+" hybrid");
        for(int i=3;i<=9;i++)CLUBS.put(i+"I",i+" iron");
        CLUBS.put("PW","Pitching wedge");CLUBS.put("GW","Gap wedge");
        CLUBS.put("SW","Sand wedge");CLUBS.put("LW","Lob wedge");
        GOALS.put("All-round game","iron");GOALS.put("Driving accuracy","driver");
        GOALS.put("Iron consistency","iron");GOALS.put("Wedge control","wedge");
        GOALS.put("Distance control","gapping");GOALS.put("Reduce curvature","curve");
        GOALS.put("Pressure play","pressure");GOALS.put("Contact and tempo","tempo");
        drill("warm","Warm up","Build from short pitches to your stock swing.",9,"",0,"Practice");
        drill("driver","Driving accuracy","Find a 30 yd fairway, then narrow the landing zone.",10,"DR",220,"Practice");
        drill("iron","Iron consistency","Measure a baseline, rehearse one change and retest.",15,"7I",150,"Practice");
        drill("curve","Control the curve","Start on line and reduce your finish error.",12,"7I",140,"Practice");
        drill("tempo","Contact and tempo","Use one rhythm and repeat a balanced finish.",9,"8I",130,"Practice");
        drill("gapping","Club gapping","Hit five stock shots to measure your typical carry.",5,"7I",150,"Practice");
        drill("wedge","Wedge matrix","Repeat one swing length with one wedge for five shots.",5,"SW",60,"Practice");
        drill("pin","Closest to the pin","Five shots to 100 yd. Finish as close as possible.",5,"PW",100,"Game");
        drill("fairway","Fairway finder","Ten drives. Carry 160 yd and stay within 15 yd either side.",10,"DR",160,"Game");
        drill("darts","Golf darts","Ten shots to 80 yd. Score 100, 75, 50 or 25 inside 2, 5, 10 or 15 yd.",10,"SW",80,"Game");
        drill("ladder","Distance ladder","Climb from 40 to 160 yd in 20 yd steps. A miss repeats the rung. Limit 15 shots.",15,"",0,"Game");
        drill("pressure","Three in a row","Land three in a row within 12 yd of 140. A miss resets your streak. Limit 12.",12,"7I",140,"Game");
        drill("shuffle","Random approach","Choose a club for each of nine surprise yardages.",9,"",0,"Game");
        drill("nine","Nine windows","Match low, mid and high shots with draws, straight shots and fades. Requires launch data.",9,"7I",150,"Game");
        drill("combine","Rangebook Combine","A standard 30-shot test of wedge control, approaches, long shots and driving.",30,"",0,"Assessment");
    }

    static JSONObject obj(Object... fields){
        JSONObject item=new JSONObject();
        try{
            for(int i=0;i<fields.length;i+=2)
                item.put((String)fields[i],fields[i+1]==null?JSONObject.NULL:fields[i+1]);
        }catch(JSONException e){throw new IllegalArgumentException(e);}
        return item;
    }
    private static void drill(String id,String name,String description,int count,String club,int target,String type){
        CATALOG.put(id,obj("id",id,"name",name,"description",description,"count",count,"club",club,"target",target,
            "type",type,"custom",type.equals("Practice")&&!id.equals("warm")));
    }
    static boolean ranked(String id){return !"Practice".equals(CATALOG.get(id).optString("type"));}
    static JSONArray catalog(JSONArray bag)throws JSONException{
        JSONArray drills=new JSONArray();
        for(JSONObject spec:CATALOG.values()){
            JSONObject d=new JSONObject(spec.toString());
            if(Arrays.asList("iron","driver","tempo","curve").contains(d.optString("id"))){
                for(int i=0;i<bag.length();i++){
                    JSONObject row=bag.getJSONObject(i);
                    double carry=row.optDouble("carry");
                    if(row.optString("code").equals(d.optString("club"))&&row.optInt("n")>=5&&carry>=1&&carry<=400)
                        d.put("target",Math.rint(carry));
                }
            }
            drills.put(d);
        }
        return drills;
    }
    static String choice(Object value,Collection<String> options){
        if(!(value instanceof String)||!options.contains(value))throw new IllegalArgumentException("Choose an available option.");
        return (String)value;
    }
    static Number required(Object value,int low,int high,boolean integer){
        if(value instanceof Number&&(!integer||value instanceof Integer||value instanceof Long)){
            Number n=(Number)value;
            if(n.doubleValue()>=low&&n.doubleValue()<=high)return n;
        }
        throw new IllegalArgumentException("Enter a number between "+low+" and "+high+".");
    }
    static JSONObject start(JSONObject body,double now){
        String key=choice(body.opt("drill"),CATALOG.keySet());
        JSONObject spec=CATALOG.get(key);
        String club=spec.optString("club"),length="Full";
        Number target=spec.optInt("target");
        if(spec.optBoolean("custom")){
            if(body.has("club"))club=choice(body.opt("club"),CLUBS.keySet());
            if(body.has("target"))target=required(body.opt("target"),1,400,false);
            if(key.equals("wedge")){
                if(!wedge(club))throw new IllegalArgumentException("Choose a wedge.");
                if(body.has("length"))length=choice(body.opt("length"),LENGTHS);
            }
        }
        return obj("id",UUID.randomUUID().toString(),"created",now,"drill",key,"club",club,"target",target,"length",length);
    }
    static boolean qualifies(JSONObject config,JSONObject point){
        String key=config.optString("drill");
        if(key.equals("nine")&&!point.optBoolean("estimated"))return false;
        return !(key.equals("wedge")||key.equals("gapping"))||config.optString("club").equals(point.optString("club"));
    }

    private static JSONObject step(String name,String tip,double yd,int radius,String club,String mode){
        return obj("title",name,"tip",tip,"target",yd,"radius",radius,"club",club,"mode",mode,"length","Full");
    }
    private static void repeat(List<JSONObject> steps,int n,JSONObject stage){
        steps.addAll(Collections.nCopies(n,stage));
    }
    private static List<JSONObject> steps(JSONObject config)throws JSONException{
        String key=config.getString("drill"),club=config.getString("club");
        JSONObject spec=CATALOG.get(key);
        int count=spec.getInt("count");
        double yd=config.getDouble("target");
        List<JSONObject> steps=new ArrayList<>();
        switch(key){
            case "combine":
                int[] targets={40,60,80,100,125,150,175,200},radii={6,7,8,10,12,15,18,20};
                String[] blocks={"Wedges","Wedges","Wedges","Short irons","Short irons","Mid irons","Long irons","Long clubs"};
                for(int i=0;i<targets.length;i++)repeat(steps,3,step(blocks[i],"Pick a club and commit to the landing spot.",targets[i],radii[i],"","pin"));
                repeat(steps,6,step("Driving","Carry at least 180 yd inside the 30 yd fairway.",180,15,"DR","lane"));
                break;
            case "warm":
                repeat(steps,3,step("Pitch","Start with short, easy swings.",40,10,"SW","pin"));
                repeat(steps,3,step("Half swing","Make a smooth turn through the ball.",80,12,"PW","pin"));
                repeat(steps,3,step("Stock swing","Find a comfortable pace. Hold your finish.",130,16,"8I","pin"));
                break;
            case "driver":
                String tip="Pick a start line. Carry at least the target distance inside the fairway.";
                repeat(steps,5,step("Find the fairway",tip,yd,15,club,"lane"));
                repeat(steps,5,step("Narrow the lane",tip,yd,10,club,"lane"));
                break;
            case "iron":case "tempo":case "curve":
                String[] labels={"Baseline","Rehearse","Retest"};
                String[] tips=key.equals("iron")?new String[]{"Use your normal setup.","Aim at a small spot and hold the finish.","Reset your stance between shots."}:
                    key.equals("tempo")?new String[]{"Make an easy stock swing.","Count one, two, three back, then through.","Keep that rhythm without counting."}:
                    new String[]{"Note your usual starting line.","Pick a spot just ahead of the ball. Start over it.","Repeat the same start line at normal speed."};
                for(int i=0;i<3;i++)repeat(steps,count/3,step(labels[i],tips[i],yd,Math.max(6,(int)Math.rint(.08*yd)),club,"pin"));
                break;
            case "wedge":
                String length=config.getString("length");
                repeat(steps,count,step(length+" · "+CLUBS.get(club),"Repeat the same backswing length and measure carry before roll.",
                    yd,Math.max(5,(int)Math.rint(.1*yd)),club,"pin").put("length",length));
                break;
            case "gapping":
                repeat(steps,count,step("Stock carry","Use the same club. Make five normal swings, including misses.",yd,12,club,"gap"));
                break;
            case "ladder":
                for(int i=0;i<7;i++)steps.add(step("Rung "+(i+1),"Land inside the ring to advance.",40+20*i,10,"","pin"));
                break;
            case "shuffle":
                List<Integer> choices=new ArrayList<>();
                for(int d=50;d<=180;d+=5)choices.add(d);
                // Derive a repeatable sequence from the saved session, including after a restart.
                Collections.shuffle(choices,new Random(config.getString("id").hashCode()));
                for(int d:choices.subList(0,count))steps.add(step("Random approach","Pick the club you would use on the course.",d,Math.max(6,(int)Math.rint(d*.09)),"","pin"));
                break;
            case "nine":
                for(String height:new String[]{"Low","Mid","High"})for(String shape:new String[]{"Draw","Straight","Fade"})
                    steps.add(step(height+" "+shape.toLowerCase(Locale.US),"Launch below 14°, 14–20° or above 20°. ±3° spin axis counts as straight.",
                        yd,20,club,"window").put("height",height).put("shape",shape));
                break;
            default:
                int radius=key.equals("fairway")?15:key.equals("pressure")?12:key.equals("pin")?10:5;
                String mode=key.equals("fairway")?"lane":key.equals("darts")?"darts":"pin";
                repeat(steps,count,step(spec.getString("name"),spec.getString("description"),yd,radius,club,mode));
        }
        return steps;
    }

    private static void score(JSONObject p,JSONObject step,String key)throws JSONException{
        String mode=step.getString("mode");
        boolean lane=mode.equals("lane");
        double yd=step.getDouble("target"),radius=step.getDouble("radius"),shortfall=yd-p.getDouble("carry");
        double miss=Math.hypot(lane?Math.max(0,shortfall):shortfall,p.getDouble("side"));
        boolean hit=miss<=radius&&(!lane||shortfall<=0);
        int value=Math.max(0,(int)Math.rint(100*(1-miss/(radius*3))));
        if(mode.equals("darts"))value=miss<=2?100:miss<=5?75:miss<=10?50:miss<=15?25:0;
        if(mode.equals("window")){
            double launch=p.getDouble("launch");
            String height=launch<14?"Low":launch>20?"High":"Mid";
            hit=height.equals(step.optString("height"))&&p.optString("curve").equals(step.optString("shape"));
        }
        if(mode.equals("window")||key.equals("fairway"))value=hit?100:0;
        p.put("score",value).put("hit",hit).put("target",mode.equals("gap")?0:yd).put("miss",tenth(miss))
            .put("length",step.getString("length")).put("title",step.getString("title")).put("radius",radius).put("lane",lane)
            .put("calibration",key.equals("wedge")).put("partial",PARTIAL.contains(key));
    }

    // Re-evaluate every shot on a change. The gapping centre and ladder targets depend on other shots.
    static JSONObject summarize(JSONObject config,List<JSONObject> points,boolean ended)throws JSONException{
        String key=config.getString("drill");
        JSONObject spec=CATALOG.get(key);
        int total=spec.getInt("count"),hits=0,streak=0,best=0,n=0;
        boolean ladder=key.equals("ladder"),pressure=key.equals("pressure"),complete=false;
        List<JSONObject> steps=steps(config);
        Map<String,int[]> groups=new LinkedHashMap<>();
        if(!ladder)for(JSONObject s:steps)groups.computeIfAbsent(s.getString("title"),k->new int[3])[0]++;
        double closest=Double.POSITIVE_INFINITY;
        for(JSONObject p:points){
            score(p,steps.get(ladder?hits:n),key);
            n++;
            if(p.getBoolean("hit")){hits++;best=Math.max(best,++streak);}
            else streak=0;
            closest=Math.min(closest,p.getDouble("miss"));
            complete=n==total||ladder&&hits==7||pressure&&best==3;
            if(complete)break;
        }
        String info=n==0?spec.getString("description"):hits+" of "+n+" on target";
        if(key.equals("gapping")&&n>0){
            double center=LocalStats.median(points,"carry");
            info="Median carry "+format(center)+" yd";
            for(JSONObject p:points){
                double miss=tenth(Math.abs(p.getDouble("carry")-center));
                p.put("miss",miss).put("hit",miss<=10).put("score",Math.max(0,(int)Math.rint(100-4*miss)));
            }
        }
        int sum=0;
        for(JSONObject p:points.subList(0,n)){
            int value=p.getInt("score");
            sum+=value;
            if(!ladder){
                int[] group=groups.get(p.getString("title"));
                group[1]++;group[2]+=value;
            }
        }
        Integer value=n>0?(int)Math.rint((double)sum/n):null;
        if(ladder){info=hits+" of 7 rungs cleared · "+n+" attempts";value=(int)Math.rint(100.*hits/7);}
        if(pressure){info="Streak "+streak+" of 3 · Best "+best;value=(int)Math.rint(100.*best/3);}
        if(key.equals("pin")&&n>0){info="Closest "+format(closest)+" yd · "+info;value=Math.max(0,(int)Math.rint(100-closest*4));}
        JSONArray blocks=new JSONArray();
        groups.forEach((title,b)->blocks.put(obj("title",title,"total",b[0],"count",b[1],"score",b[1]>0?(int)Math.rint((double)b[2]/b[1]):null)));
        String status=ended?"ended":complete?"complete":"active";
        return obj("id",config.getString("id"),"name",spec.getString("name"),"drill",key,"created",config.getDouble("created"),
            "count",n,"total",total,"status",status,"score",value,"summary",info,"blocks",blocks,
            "step",status.equals("active")?steps.get(ladder?hits:n):null);
    }

    static long monday(double now){
        long day=(long)Math.floor(now/86400);
        return (day-Math.floorMod(day+3,7L))*86400;
    }
    static JSONArray weekly(JSONObject profile,List<JSONObject> completed,double now)throws JSONException{
        long start=monday(now);
        List<String> done=new ArrayList<>();
        JSONObject test=null,weak=null;
        int past=0;
        for(JSONObject s:completed){
            if(s.getDouble("created")>=start)done.add(s.getString("drill"));
            else{
                if(test==null&&s.optString("drill").equals("combine"))test=s;
                if(past++<5&&(weak==null||s.getInt("score")<weak.getInt("score")))weak=s;
            }
        }
        String primary=GOALS.get(profile.getString("goal")),secondary="tempo";
        String why="Build a repeatable rhythm before your next test.";
        if(test!=null){
            JSONArray blocks=test.getJSONArray("blocks");
            JSONObject lowest=blocks.getJSONObject(0);
            for(int i=1;i<blocks.length();i++)if(blocks.getJSONObject(i).getInt("score")<lowest.getInt("score"))lowest=blocks.getJSONObject(i);
            String name=lowest.getString("title");
            secondary=name.equals("Driving")?"driver":name.equals("Wedges")?"wedge":name.equals("Long clubs")?"gapping":"iron";
            why="Last Combine · "+name+" scored "+lowest.getInt("score")+"/100.";
        }else if(weak!=null){
            secondary=weak.getString("drill");
            why="Revisit "+weak.getString("name")+" after a "+weak.getInt("score")+"/100.";
        }
        String[] keys={primary,secondary,primary,"ladder","gapping","pressure","pin"};
        int days=profile.getInt("days"),minutes=profile.getInt("minutes");
        if(days>=3)keys[days-1]=minutes>=30?"combine":"pin";
        JSONArray plan=new JSONArray();
        for(int i=0;i<days;i++){
            String id=keys[i];
            String reason=i==1?why:id.equals("combine")?"Measure progress under the same rules.":profile.optString("cue");
            if(reason.isEmpty())reason="Work toward "+profile.getString("goal").toLowerCase(Locale.US)+".";
            if(id.equals("combine")&&minutes<30)id="pin";
            plan.put(obj("day",1+(int)Math.rint(i*6./Math.max(1,days-1)),"minutes",minutes,"drill",id,
                "title",CATALOG.get(id).getString("name"),"why",reason,"done",done.remove(id)));
        }
        return plan;
    }
}
