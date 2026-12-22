package com.rangebook.camera;

import android.app.AlertDialog;
import android.graphics.Color;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;
import static com.rangebook.camera.Training.*;

final class TrainingForms {
    private final Training t;
    private final MainActivity a;
    private final ReviewHub hub;
    private AlertDialog dialog;

    TrainingForms(Training training){t=training;hub=t.hub;a=t.a;}
    void reset(){if(dialog!=null)dialog.dismiss();dialog=null;}
    private interface Submit {JSONObject body() throws JSONException;}
    private void show(String title,LinearLayout form,String submit,Submit task){
        int scope=t.scope;
        AlertDialog sheet=new AlertDialog.Builder(a).setTitle(title).setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).setPositiveButton(submit,null).show();
        dialog=sheet;
        sheet.setOnDismissListener(d->{if(dialog==sheet)dialog=null;});
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(scope!=t.scope){sheet.dismiss();return;}
            if(!t.canWrite())return;
            try{
                JSONObject body=task.body();
                if(body!=null){sheet.dismiss();t.post(body);}
            }catch(IllegalArgumentException e){hub.note(e.getMessage());}
            catch(JSONException e){hub.note("Check your entries and try again.");}
        });
    }
    private static String[] strings(JSONArray values){
        String[] options=new String[values.length()];
        for(int i=0;i<options.length;i++)options[i]=values.optString(i);
        return options;
    }
    private final class Picker {
        final String[] codes,labels;
        final String name;
        final Button button;
        int selected;
        Picker(LinearLayout panel,String name,String[] values,String[] labels,String initial){
            this.codes=values;
            this.labels=labels;
            this.name=name;
            selected=Math.max(0,Arrays.asList(codes).indexOf(initial));
            button=t.action(panel,label(),Color.WHITE,this::choose);
        }
        void choose(){
            a.choose(name,labels,selected,i->{selected=i;button.setText(label());});
        }
        String label(){return name+"   ·   "+labels[selected]+"   ▾";}
        String code(){return codes[selected];}
    }
    private String[] clubCodes(boolean wedges){
        ArrayList<String> codes=new ArrayList<>();
        JSONArray clubs=t.rows("clubs");
        for(int i=0;i<clubs.length();i++){
            String code=str(clubs.optJSONObject(i),"code");
            if(!code.isEmpty()&&(!wedges||TrainingMath.wedge(code)))codes.add(code);
        }
        return codes.toArray(new String[0]);
    }
    private String[] clubNames(String[] codes){
        String[] labels=new String[codes.length];
        for(int i=0;i<codes.length;i++)labels[i]=t.club(codes[i]);
        return labels;
    }
    private Picker clubs(LinearLayout form,String initial,boolean wedge){
        String[] codes=clubCodes(wedge);
        return new Picker(form,"Club",codes,clubNames(codes),initial);
    }
    private EditText field(LinearLayout parent,String name,String value,int max,int type){
        TextView label=a.text(name,13,MUTED);
        EditText edit=new EditText(a);
        edit.setId(View.generateViewId());
        label.setLabelFor(edit.getId());
        edit.setTextColor(INK);
        edit.setMinHeight(a.dp(48));
        edit.setTextSize(16);
        edit.setSingleLine();
        edit.setInputType(type);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        edit.setText(value);
        edit.setSelectAllOnFocus(true);
        parent.addView(label);
        parent.addView(edit);
        return edit;
    }
    private EditText numeric(LinearLayout parent,String name,String initial,boolean decimal,boolean signed){
        return field(parent,name,initial,12,InputType.TYPE_CLASS_NUMBER|
            (decimal?InputType.TYPE_NUMBER_FLAG_DECIMAL:0)|(signed?InputType.TYPE_NUMBER_FLAG_SIGNED:0));
    }
    private Object read(EditText edit,int min,int max,boolean integer,boolean optional){
        try{
            Number value=TrainingMath.parse(edit.getText().toString(),min,max,integer,optional);
            return value==null?JSONObject.NULL:value;
        }catch(IllegalArgumentException e){
            edit.setError(e.getMessage());
            edit.requestFocus();
            throw e;
        }
    }
    void profile(){
        if(!t.canWrite())return;
        JSONObject p=t.data.optJSONObject("profile");
        LinearLayout form=hub.panel();
        form.addView(hub.caption(hub.golfer+"   ·   PERSONAL PLAN"));
        String[] goals=strings(t.rows("goals"));
        if(goals.length==0){hub.note("No goals available. Refresh training.");return;}
        Picker goal=new Picker(form,"Goal",goals,goals,str(p,"goal"));
        EditText minutes=numeric(form,"Minutes per session · 10–90",str(p,"minutes"),false,false);
        EditText days=numeric(form,"Practice days per week · 1–7",str(p,"days"),false,false);
        EditText focus=field(form,"Practice focus",str(p,"focus"),100,InputType.TYPE_CLASS_TEXT);
        EditText cue=field(form,"Swing cue",str(p,"cue"),100,InputType.TYPE_CLASS_TEXT);
        EditText current=numeric(form,"Current handicap · optional",str(p,"handicap"),true,true);
        EditText target=numeric(form,"Target handicap · optional",str(p,"target"),true,true);
        form.addView(a.text("Handicaps range from −10 to 54. Training details stay "+(a.local()?"on this phone":"at this studio")+" unless you include them in a confirmed AI review.",13,MUTED));
        show("Training profile",form,"Save profile",()->{
            if(!p.toString().equals(t.data.optJSONObject("profile").toString())){
                reset();hub.note("Profile updated elsewhere. Reopen it before editing.");return null;
            }
            return json("op","profile","profile",json("goal",goal.code(),"minutes",read(minutes,10,90,true,false),
                "days",read(days,1,7,true,false),"focus",focus.getText().toString().trim(),"cue",cue.getText().toString().trim(),
                "handicap",read(current,-10,54,false,true),"target",read(target,-10,54,false,true)));
        });
    }
    void addClub(){
        if(!t.canWrite())return;
        int scope=t.scope;
        String[] codes=clubCodes(false);
        a.choose("Add or edit equipment",clubNames(codes),-1,i->{if(scope==t.scope)equipment(codes[i]);});
    }
    void equipment(String code){
        if(!t.canWrite())return;
        JSONObject item=find(t.rows("bag"),"code",code);
        LinearLayout form=hub.panel();
        EditText label=field(form,"Equipment name",str(item,"label"),60,InputType.TYPE_CLASS_TEXT);
        label.setHint(t.club(code));
        EditText loft=numeric(form,"Loft in degrees · optional",str(item,"loft"),true,false);
        form.addView(a.text("Carry and gaps come from practice readings. Removing a club keeps its shots.",14,MUTED));
        if(item!=null){
            int scope=t.scope;
            Button remove=t.action(form,"Remove from bag",Color.WHITE,()->new AlertDialog.Builder(a)
                .setTitle("Remove "+t.club(code)+"?").setMessage("Remove this equipment entry from "+hub.golfer+"’s bag?")
                .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,i)->{
                    if(scope!=t.scope||!t.canWrite())return;
                    reset();
                    if(sameClub(item,code))t.post(json("op","removeClub","club",code));
                }).show());
            remove.setTextColor(CLAY);
        }
        show(t.club(code),form,"Save club",()->{
            if(!sameClub(item,code)){reset();return null;}
            String name=label.getText().toString().trim();
            return json("op","bag","club",code,"label",name.isEmpty()?t.club(code):name,"loft",read(loft,0,75,false,true));
        });
    }
    private boolean sameClub(JSONObject item,String code){
        JSONObject current=find(t.rows("bag"),"code",code);
        boolean same=(current==null)==(item==null)&&str(item,"label").equals(str(current,"label"))&&
            str(item,"loft").equals(str(current,"loft"));
        if(!same)hub.note("Equipment changed. Check the bag and try again.");
        return same;
    }
    void start(String id,String club,String length){
        if(!t.canWrite())return;
        if(t.active()!=null){hub.note("Finish the active session first.");t.select(0);return;}
        JSONObject drill=find(t.rows("drills"),"id",id);
        if(drill==null){hub.note("This drill is unavailable. Refresh training.");return;}
        LinearLayout form=hub.panel();
        form.addView(hub.caption(hub.golfer+"   ·   "+drill.optInt("count")+" SHOTS"));
        form.addView(a.text(str(drill,"description"),16,INK));
        boolean wedge=id.equals("wedge"),gap=id.equals("gapping"),custom=drill.optBoolean("custom");
        String initial=!club.isEmpty()?club:str(drill,"club");
        if(initial.isEmpty())initial=Square.CLUBS[a.club()];
        String[] lengths=strings(t.rows("lengths"));
        if((custom||gap||wedge)&&clubCodes(wedge).length==0||wedge&&lengths.length==0){
            hub.note("Missing training options. Refresh training.");return;
        }
        Picker selected=custom||gap||wedge?clubs(form,initial,wedge):null;
        Picker swing=wedge?new Picker(form,"Length",lengths,lengths,length.isEmpty()?"Full":length):null;
        boolean adjustable=custom&&!gap;
        EditText target=adjustable?numeric(form,"Target carry · 1–400 yd",drill.optInt("target")>0?
            String.valueOf(drill.optInt("target")):"",false,false):null;
        if(!adjustable&&!gap&&drill.optInt("target")>0)form.addView(hub.title(number(drill,"target"," yd"),20));
        if(id.equals("nine"))form.addView(a.text("Requires full monitor readings with launch angle and spin axis.",14,CLAY));
        if(gap||wedge)form.addView(a.text("Set the club in hand to match. Only readings from the requested club count.",14,CLAY));
        form.addView(a.text("New monitor shots for this golfer count automatically "+(a.local()?"on this phone":"across devices")+". Starting a drill leaves your actual club selection unchanged.",14,MUTED));
        show(str(drill,"name"),form,"Start session",()->{
            if(t.active()!=null){reset();hub.note("A session already started.");return null;}
            JSONObject body=json("op","start","drill",id);
            if(selected!=null)body.put("club",selected.code());
            if(swing!=null)body.put("length",swing.code());
            if(target!=null)body.put("target",read(target,1,400,true,false));
            return body;
        });
    }
    void manual(JSONObject session){
        if(!t.canWrite())return;
        String id=str(session,"id"),drill=str(session,"drill");
        if(a.squareConnected()||"nine".equals(drill)){hub.note("This session is using monitor readings.");return;}
        int count=session.optInt("count");
        JSONObject step=session.optJSONObject("step");
        String required=str(step,"club");
        boolean fixed=drill.equals("gapping")||drill.equals("wedge");
        LinearLayout form=hub.panel();
        form.addView(hub.caption(hub.golfer+"   ·   "+str(session,"name")));
        form.addView(hub.title(str(step,"title"),20));
        form.addView(a.text("Only enter a shot that a monitor has not recorded.",14,MUTED));
        if(clubCodes(drill.equals("wedge")).length==0){hub.note("No club options. Refresh training.");return;}
        String initial=!required.isEmpty()?required:Square.CLUBS[a.club()];
        Picker selected=clubs(form,initial,drill.equals("wedge"));
        EditText carry=numeric(form,"Carry in yards · 0–450","",true,false);
        EditText side=numeric(form,"Distance offline in yards · 0–250","0",true,false);
        int[] direction={1};
        LinearLayout bar=a.line(true);
        Runnable draw=new Runnable(){
            public void run(){
                bar.removeAllViews();
                t.choices(bar,new String[]{"Left","On line","Right"},direction[0],i->{
                    direction[0]=i;
                    if(i==1)side.setText("0");
                    run();
                });
            }
        };
        draw.run();
        form.addView(bar);
        String token=UUID.randomUUID().toString();
        show("Shot "+(count+1)+" of "+session.optInt("total"),form,"Record shot",()->{
            JSONObject current=t.active();
            if(a.squareConnected()||current==null||
                !TrainingMath.sameStep(id,count,str(current,"id"),current.optInt("count"))){
                reset();
                hub.note("The session changed. Check the latest shot before adding another.");
                return null;
            }
            if(fixed&&!required.isEmpty()&&!selected.code().equals(required))
                throw new IllegalArgumentException("Use "+t.club(required)+" for this session.");
            Object distance=read(carry,0,450,false,false);
            double yards=((Number)read(side,0,250,false,false)).doubleValue();
            if(yards>0&&direction[0]==1)throw new IllegalArgumentException("Choose left or right for an offline shot.");
            return json("op","manual","session",id,"index",count,"token",token,
                "club",selected.code(),"carry",distance,"side",yards*(direction[0]-1));
        });
    }
    void end(JSONObject session){
        if(!t.canWrite())return;
        LinearLayout form=hub.panel();
        form.addView(hub.title(str(session,"name"),20));
        form.addView(a.text("End "+hub.golfer+"’s session"+(a.local()?"":" across all devices")+"? "+session.optInt("count")+
            " of "+session.optInt("total")+" shots recorded."+(a.local()?" Wait for the last shot to save first.":" Allow pending uploads to finish first."),15,MUTED));
        show("End session?",form,"End session",()->{
            if(!str(session,"id").equals(str(t.active(),"id"))){
                reset();hub.note("This session has already ended.");return null;
            }
            return json("op","end","session",str(session,"id"));
        });
    }
}
