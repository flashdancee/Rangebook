package com.rangebook.camera;

import java.util.*;
import org.json.*;
import static com.rangebook.camera.LocalDrills.*;
import static com.rangebook.camera.TrainingMath.*;

/** Launch readings, equipment calibration and descriptive coaching. Never reads video. */
final class LocalStats {
    private static String code(String name){
        String value=name.replace(" ","").toUpperCase(Locale.US);
        if(CLUBS.containsKey(value))return value;
        if(value.length()==2&&Character.isDigit(value.charAt(1))){
            String reversed=""+value.charAt(1)+value.charAt(0);
            if(CLUBS.containsKey(reversed))return reversed;
        }
        for(Map.Entry<String,String> e:CLUBS.entrySet())
            if(e.getValue().replace(" ","").equalsIgnoreCase(value))return e.getKey();
        return "";
    }
    static JSONObject monitor(JSONObject swing){
        JSONObject m=swing.optJSONObject("monitor");
        if(m==null||swing.optBoolean("course")||!"full".equals(m.optString("kind")))return null;
        String club=code(swing.optString("club"));
        if(club.isEmpty())club=code(m.optString("club"));
        String clip=swing.optString("id","");
        if(club.isEmpty()||clip.isEmpty())return null;
        for(String key:new String[]{"speed","vla","hla","spin","axis"})if(!(m.opt(key) instanceof Number))return null;
        double at=m.optDouble("time",swing.optLong("added")/1000.);
        if(!(at>0&&at<=4102444800L))return null;
        double speed=m.optDouble("speed"),launch=m.optDouble("vla"),start=m.optDouble("hla"),axis=m.optDouble("axis");
        double[] end=flight(speed,launch,start,m.optDouble("spin"),axis);
        if(end==null)return null;
        String hand=swing.optString("hand","");
        if(hand.isEmpty())hand=m.optString("hand","");
        int sign="LH".equals(hand)?-1:1;
        String curve=Math.abs(axis)<=3?"Straight":axis*sign>0?"Fade":"Draw";
        String shape=Math.abs(axis)<12?curve:axis*sign>0?"Slice":"Hook";
        if(Math.abs(start)>2)shape=(start*sign>0?"Push":"Pull")+(shape.equals("Straight")?"":" "+shape.toLowerCase(Locale.US));
        String id=m.opt("id") instanceof String?m.optString("id"):"";
        JSONObject out=obj("id",id.isEmpty()?clip:id,"hand",hand,"club",club,"at",at,"carry",end[0],"side",end[1],
            "speed",tenth(speed/.44704),"axis",axis,"launch",launch,"start",start,"estimated",true,"shape",shape,
            "curve",curve,"length","Full","target",0,"score",null,"hit",null,"miss",null);
        try{
            if(m.opt("path") instanceof Number)out.put("path",tenth(m.optDouble("path")));
            if(m.opt("face") instanceof Number)out.put("face",tenth(m.optDouble("face")));
            if(m.opt("faceToPath") instanceof Number)out.put("faceToPath",tenth(m.optDouble("faceToPath")));
            if(m.opt("attack") instanceof Number)out.put("attack",tenth(m.optDouble("attack")));
            if(m.opt("loft") instanceof Number)out.put("loft",tenth(m.optDouble("loft")));
            if(m.opt("clubSpeed") instanceof Number)out.put("clubSpeed",tenth(m.optDouble("clubSpeed")/.44704));
            if(m.opt("smash") instanceof Number)out.put("smash",Math.round(m.optDouble("smash")*100.)/100.);
        }catch(JSONException ignored){}
        return out;
    }

    static double median(List<JSONObject> points,String field){
        return TrainingMath.median(points.stream().mapToDouble(p->p.optDouble(field)).filter(Double::isFinite).toArray());
    }
    static void equipment(JSONObject equipment,List<JSONObject> readings,JSONArray bag,JSONArray matrix)throws JSONException{
        Map<String,List<JSONObject>> stock=new HashMap<>(),wedges=new HashMap<>();
        for(JSONObject p:readings){
            String club=p.getString("club"),length=p.getString("length");
            if(p.optBoolean("calibration")&&wedge(club))
                wedges.computeIfAbsent(club+length,k->new ArrayList<>()).add(p);
            if(!length.equals("Full")||p.optBoolean("partial"))continue;
            List<JSONObject> group=stock.computeIfAbsent(club,k->new ArrayList<>());
            if(group.size()<30)group.add(p);
        }
        List<JSONObject> ranked=new ArrayList<>();
        for(String code:CLUBS.keySet()){
            if(wedge(code))for(String length:LENGTHS){
                List<JSONObject> group=wedges.get(code+length);
                if(group!=null)matrix.put(obj("club",code,"length",length,"n",group.size(),"carry",tenth(median(group,"carry"))));
            }
            JSONObject club=equipment.optJSONObject(code);
            if(club==null)continue;
            String label=club.optString("label");
            List<JSONObject> group=stock.getOrDefault(code,Collections.emptyList());
            double[] carries=group.stream().mapToDouble(p->p.optDouble("carry")).sorted().toArray();
            int n=carries.length,offset=(n-1)/10;
            double speed=median(group,"speed");
            JSONObject row=obj("code",code,"label",label.isEmpty()?CLUBS.get(code):label,"loft",club.opt("loft"),"n",n,
                "carry",n==0?null:tenth(TrainingMath.median(carries)),"low",n==0?null:carries[offset],"high",n==0?null:carries[n-1-offset],
                "speed",Double.isFinite(speed)?tenth(speed):null,"gap",null,"flag",n<5?"Need 5 shots":"",
                "estimated",group.stream().anyMatch(p->p.optBoolean("estimated")));
            bag.put(row);
            if(n>=5)ranked.add(row);
        }
        ranked.sort(Comparator.comparingDouble((JSONObject p)->p.optDouble("carry")).reversed());
        for(int i=1;i<ranked.size();i++){
            JSONObject above=ranked.get(i-1),row=ranked.get(i);
            double gap=tenth(above.getDouble("carry")-row.getDouble("carry"));
            row.put("gap",gap).put("above",above.getString("code")).put("flag",gap<7?"Overlap":gap>20?"Wide gap":"");
        }
    }

    /** A comparable five-shot set. Keep manual results, partial targets and handedness separate. */
    static final class Group {
        final String club,hand,length;
        final boolean monitor;
        final double target;
        final List<JSONObject> recent=new ArrayList<>(),prior=new ArrayList<>();
        boolean pinned;
        Group(JSONObject p){
            club=p.optString("club");hand=p.optString("hand","");
            length=p.optString("length","Full");monitor=p.optBoolean("estimated");
            target=p.optBoolean("partial")||p.optBoolean("calibration")?p.optDouble("target",0):0;
        }
        String label(){
            return CLUBS.getOrDefault(club,club)+(hand.isEmpty()?"":" · "+hand)+" · "+length+
                (target>0?" · "+format(target)+" yd":"");
        }
        boolean hasField(String field){
            return Double.isFinite(median(recent,field))||Double.isFinite(median(prior,field));
        }
        String metric(String field,String unit,boolean previous){
            List<JSONObject> points=previous?prior:recent;
            if(points.isEmpty()||previous&&points.size()<5)return "—";
            double value=median(points,field);
            if(!Double.isFinite(value))return "—";
            if(field.equals("side"))return side(tenth(value));
            if(field.equals("smash"))return String.format(Locale.US,"%.2f",value);
            return format(tenth(value))+unit;
        }
        String spread(String field,String unit){
            double center=median(recent,field);
            if(!Double.isFinite(center)||recent.size()<3)return "—";
            double[] distances=recent.stream().mapToDouble(p->Math.abs(p.optDouble(field)-center)).filter(Double::isFinite).toArray();
            return distances.length<3?"—":format(tenth(TrainingMath.median(distances)))+unit;
        }
        double radius(boolean previous){
            List<JSONObject> shots=previous?prior:recent;
            double x=median(shots,"side"),y=median(shots,"carry");
            double[] distances=shots.stream().mapToDouble(p->Math.hypot(p.optDouble("side")-x,p.optDouble("carry")-y)).toArray();
            return tenth(TrainingMath.median(distances));
        }
        String coaching(){
            if(recent.size()<5)return "Record "+(5-recent.size())+" more "+(recent.size()==4?"shot":"shots")+" like this to check your grouping.";
            double side=median(recent,"side"),carry=median(recent,"carry"),start=median(recent,"start"),axis=median(recent,"axis");
            double tolerance=Math.max(4,Math.rint(Math.abs(carry)*.05));
            long sameSide=recent.stream().filter(p->p.optDouble("side")*Math.signum(side)>tolerance).count();
            String range=format(tolerance)+" yd";
            if(sameSide>=4){
                String trend=sameSide+" of 5 finished more than "+range+" "+(side>0?"right":"left")+". ";
                if(monitor&&Math.abs(start)>=2&&Math.signum(start)==Math.signum(side))
                    return trend+"Median start was "+format(tenth(Math.abs(start)))+"° "+(side>0?"right":"left")+
                        ". Pick a spot just ahead of the ball. Try to start 3 of 5 within 2° of the line.";
                if(monitor&&Math.abs(axis)>3&&Math.signum(axis)==Math.signum(side))
                    return trend+"Median spin axis was "+format(tenth(Math.abs(axis)))+"° "+(side>0?"right":"left")+
                        ". Try Control the curve. Aim for 3 of 5 within ±3° of zero spin axis.";
                return trend+"Check the aim line and try to land 3 of 5 within "+range+" either side.";
            }
            double speed=median(recent,"speed");
            if(monitor&&recent.stream().filter(p->Math.abs(p.optDouble("speed")-speed)>3).count()>=3)
                return "Ball speed varied by more than 3 mph from your median on at least 3 shots. Try one easy rhythm and keep 3 of 5 within 3 mph of "+format(tenth(speed))+" mph.";
            if(radius(false)>tolerance)
                return "Try five more with one landing spot and a steady rhythm. Aim for at least 3 within "+range+" of the group centre.";
            return "Keep that rhythm. Pick a landing spot and try to finish 3 of 5 within "+range+" of it.";
        }
    }
    static List<Group> groups(JSONArray points,String pin){
        Map<String,Group> groups=new LinkedHashMap<>();
        for(int i=0;i<points.length();i++){
            JSONObject p=points.optJSONObject(i);
            if(p==null||p.optString("club").isEmpty()||!Double.isFinite(p.optDouble("carry"))||!Double.isFinite(p.optDouble("side")))continue;
            Group candidate=new Group(p);
            String key=candidate.club+"/"+candidate.hand+"/"+candidate.length+"/"+candidate.target+"/"+candidate.monitor;
            Group group=groups.computeIfAbsent(key,k->candidate);
            if(!pin.isEmpty()&&pin.equals(p.optString("clip")))group.pinned=true;
            if(group.recent.size()<5)group.recent.add(p);
            else if(group.prior.size()<5)group.prior.add(p);
        }
        List<Group> ordered=new ArrayList<>(groups.values());
        ordered.sort(Comparator.comparingInt(g->g.pinned?0:g.recent.size()==5?1:2));
        return ordered;
    }
    static String advice(JSONArray points){
        List<Group> groups=groups(points,"");
        if(groups.isEmpty())return "Hit five shots with the same club using a launch monitor, or enter five landings in Club gapping. Your first group will show carry and direction.";
        Group g=groups.get(0);
        String heading=g.label()+" · "+(g.monitor?"Estimated landings":"Entered landings");
        if(g.recent.size()<5)return heading+"\n"+g.coaching();
        String text=heading+"\nLast 5 medians · "+g.metric("carry"," yd",false)+" carry · "+g.metric("side","",false);
        if(g.monitor)text+="\n"+g.metric("speed"," mph",false)+" ball speed · "+g.metric("launch","°",false)+" launch";
        text+="\nMedian distance from group centre · "+format(g.radius(false))+" yd";
        if(g.prior.size()==5)text+=" (previous 5 · "+format(g.radius(true))+" yd)";
        return text+"\n\n"+g.coaching();
    }
}
