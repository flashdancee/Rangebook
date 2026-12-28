package com.rangebook.camera;

import android.app.AlertDialog;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;
import java.util.function.IntConsumer;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Per-golfer training snapshot from the selected phone or studio library. */
final class Training {
    static final int SAGE=0xff193428, CLAY=0xffff8c66, BORDER=0xff263d33;
    private static final int DRILLS_TAB=0, STATS=1, BAG=2;
    private static final String[] SECTIONS={"Drills","Stats","Bag"};
    private static final String[] DRILL_SUBS={"Plan","Drills","Games","Combine","History"};
    private static final String[] CATEGORIES={"Practice","Game","Assessment"};
    final MainActivity a;
    final ReviewHub hub;
    final LinearLayout prompt;
    final TrainingForms forms;
    private final TrainingStats stats;
    private LinearLayout feed,sections;
    private ScrollView scroll;
    private AlertDialog details;
    private LinearLayout detailBody;
    private String detailId;
    private int section,drillSub,request;
    private long libraryRev=-1;
    private boolean loading,saving,pulsing,rankings,recording,square;
    private String error="",filter="",loadedFilter="";
    private final Runnable pulse=this::check;
    JSONObject data;
    int scope;

    Training(ReviewHub hub){
        this.hub=hub;
        a=hub.a;
        prompt=a.line(false);
        forms=new TrainingForms(this);
        stats=new TrainingStats(this);
    }

    static JSONObject json(Object... pairs){
        JSONObject out=new JSONObject();
        try{
            for(int i=0;i<pairs.length;i+=2)out.put((String)pairs[i],pairs[i+1]);
        }catch(JSONException e){throw new IllegalArgumentException(e);}
        return out;
    }
    static JSONArray array(JSONObject obj,String field){
        JSONArray rows=obj==null?null:obj.optJSONArray(field);
        return rows==null?new JSONArray():rows;
    }
    JSONArray rows(String field){return array(data,field);}
    static JSONObject find(JSONArray rows,String key,String value){
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&value.equals(row.optString(key)))return row;
        }
        return null;
    }
    static String str(JSONObject obj,String field){
        return obj==null||obj.isNull(field)?"":obj.optString(field).trim();
    }
    static String number(JSONObject obj,String field,String unit){
        double value=obj==null?Double.NaN:obj.optDouble(field);
        return Double.isFinite(value)?TrainingMath.format(value)+unit:"—";
    }
    static String score(JSONObject obj){return number(obj,"score","");}
    static String date(JSONObject obj){
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
            .format(new Date(obj.optLong("created")*1000));
    }
    String club(String code){
        JSONObject c=find(rows("clubs"),"code",code);
        return c==null?(code.isEmpty()?"Any club":code):c.optString("name");
    }
    String drillName(String id){
        JSONObject drill=find(rows("drills"),"id",id);
        return drill==null?id:drill.optString("name");
    }
    JSONObject active(){return data==null?null:data.optJSONObject("active");}
    void reset(){
        ++scope;
        ++request;
        hub.main.removeCallbacks(pulse);
        prompt.removeAllViews();
        data=null;
        libraryRev=-1;
        scroll=null;feed=null;
        loading=saving=pulsing=rankings=false;
        section=drillSub=0;
        filter=loadedFilter=error="";
        stats.reset();
        forms.reset();
        if(details!=null)details.dismiss();
    }
    void libraryChanged(long rev){
        libraryRev=rev;
        if(data!=null&&rev>data.optLong("rev")&&visible()&&!loading)refresh();
    }
    private boolean visible(){
        return hub.foreground&&hub.owner>0&&(hub.trainingVisible()||hub.practiceVisible());
    }
    void resume(){if(visible())refresh();}
    void visibility(){
        hub.main.removeCallbacks(pulse);
        if(!visible())return;
        if(!loading&&!saving&&(data==null||hub.trainingVisible()||active()!=null))refresh();
        else schedule();
    }
    private void schedule(){
        hub.main.removeCallbacks(pulse);
        if(visible())hub.main.postDelayed(pulse,!error.isEmpty()?9000:
            active()!=null?1750:hub.trainingVisible()||a.recording()?4000:12000);
    }
    private void check(){
        if(!visible())return;
        if(loading||saving||pulsing){schedule();return;}
        if(data==null||!error.isEmpty()){refresh();return;}
        int token=request;
        pulsing=true;
        hub.call("training/pulse",null,signal->{
            pulsing=false;
            if(token!=request||!visible()){schedule();return;}
            if(!signal.optString("seq").equals(data.optString("seq"))||
               signal.optLong("rev")!=data.optLong("rev")||
               !signal.optString("latest").equals(data.optString("latest")))refresh();
            else schedule();
        },e->{
            pulsing=false;
            if(token==request)failed(e,false);
        });
    }
    String filter(){return filter;}
    void filter(String code){
        if(saving)return;
        filter=code;
        refresh();
        render(true);
    }
    void refresh(){
        if(saving||hub.owner<=0)return;
        int token=++request;
        loading=true;
        String selected=filter;
        String path=selected.isEmpty()?"training":"training?club="+android.net.Uri.encode(selected);
        hub.call(path,null,response->{
            if(token!=request)return;
            loading=false;
            apply(response,selected,"");
        },e->{
            if(token!=request)return;
            loading=false;
            failed(e,false);
        });
    }
    boolean canWrite(){
        if(saving){hub.note("Saving the previous change…");return false;}
        if(!error.isEmpty()||data==null){refresh();hub.note("Refresh training before making changes.");return false;}
        return true;
    }
    void post(JSONObject body){
        if(!canWrite())return;
        // A late pulse or GET may not overwrite this mutation, even on a slow connection.
        ++request;
        loading=false;
        saving=true;
        String op=body.optString("op");
        render(false);
        hub.call("training",body,response->{
            saving=false;
            apply(response,"",op);
            if(!filter.isEmpty())refresh();
        },e->{
            saving=false;
            failed(e,true);
            // A lost reply might have committed. Never replay a POST automatically.
            refresh();
        });
    }
    private void failed(Exception e,boolean write){
        error=ReviewHub.problem(e);
        if(write){
            boolean rejected=e instanceof PhoneLibrary.RejectedMessage;
            hub.note(rejected?error:"Couldn’t verify that change. Refresh and check before retrying.");
        }
        banner();
        render(false);
        schedule();
    }
    private void apply(JSONObject response,String selected,String op){
        if(response.optJSONArray("drills")==null||response.optJSONObject("profile")==null){
            failed(new IllegalArgumentException(),false);return;
        }
        JSONObject old=active();
        data=response;
        loadedFilter=selected;
        error="";
        JSONObject now=active();
        if(details!=null){
            JSONObject updated=detailId.equals(str(now,"id"))?now:find(rows("history"),"id",detailId);
            if(updated==null)details.dismiss();
            else fillDetail(updated);
        }
        boolean started=now!=null&&(old==null||!str(now,"id").equals(str(old,"id")));
        boolean finished=old!=null&&now==null;
        if(started||finished||op.equals("start")){section=DRILLS_TAB;drillSub=0;}
        if(finished&&hub.foreground){
            JSONObject saved=find(rows("history"),"id",str(old,"id"));
            if(saved!=null)hub.note(str(saved,"name")+" · "+str(saved,"status")+
                (saved.isNull("score")?"":" · Score "+score(saved)));
        }
        if(op.equals("profile"))hub.note("Training profile saved.");
        if(op.equals("bag")||op.equals("removeClub"))hub.note("Bag updated.");
        if(visible()&&data.optLong("rev")>libraryRev)hub.refresh();
        banner();
        render(started||finished);
        schedule();
    }

    void show(LinearLayout parent){
        sections=a.line(true);
        sections.setPadding(a.dp(12),a.dp(6),a.dp(12),a.dp(2));
        parent.addView(sections,-1,-2);
        feed=hub.panel();
        scroll=hub.scroll(feed);
        parent.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        render(true);
    }
    private void banner(){
        prompt.removeAllViews();
        JSONObject session=active();
        if(session==null)return;
        JSONObject step=session.optJSONObject("step");
        String text=str(session,"name")+"   ·   "+progress(session);
        if(!error.isEmpty())text+="   ·   Refresh";
        else if(step!=null&&str(step,"mode").equals("gap"))text+="   ·   "+str(step,"club");
        else if(step!=null&&str(step,"mode").equals("window"))text+="   ·   "+str(step,"title");
        else if(step!=null&&step.optDouble("target")>0)text+="   ·   "+number(step,"target"," yd");
        Button open=a.button(text+"   ›",SAGE,()->{section=DRILLS_TAB;drillSub=0;hub.train();});
        open.setContentDescription("Open active training. "+text);
        a.add(prompt,open,0,48);
    }
    void focusClip(String id){
        filter="";
        stats.focus(id);
        section=STATS;
        hub.train();
    }
    void select(int index){
        section=index;
        render(true);
    }
    void render(boolean top){
        if(!hub.trainingVisible()||feed==null)return;
        int previous=top?0:scroll.getScrollY();
        sections.removeAllViews();
        // Option 1: sleek 3-tab segmented switcher (Drills | Stats | Bag)
        LinearLayout seg=a.line(true);
        GradientDrawable segBg=new GradientDrawable();
        segBg.setCornerRadius(a.dp(14));
        segBg.setColor(SURFACE);
        segBg.setStroke(a.dp(1),BORDER);
        seg.setBackground(segBg);
        seg.setPadding(a.dp(4),a.dp(4),a.dp(4),a.dp(4));
        for(int i=0;i<SECTIONS.length;i++){
            int idx=i;
            Button b=a.button(SECTIONS[i],i==section?GREEN:PAPER,()->select(idx));
            b.setSelected(i==section);
            b.setTextSize(13);
            a.add(seg,b,1,38);
        }
        sections.addView(seg,-1,-2);
        feed.removeAllViews();
        if(!error.isEmpty())feed.addView(a.text(error+(data==null?"":" Showing the last saved details."),14,CLAY));
        if(data==null){
            if(error.isEmpty())feed.addView(a.text("Loading your training plan…",15,MUTED));
            return;
        }
        if((section!=DRILLS_TAB||drillSub!=0)&&active()!=null)
            action(feed,str(active(),"name")+"   ·   "+progress(active())+"   ›",INK,()->{section=DRILLS_TAB;drillSub=0;render(true);});
        switch(section){
            case DRILLS_TAB: drillsHub();break;
            case STATS: stats.stats(feed,filter.equals(loadedFilter));break;
            case BAG: stats.bag(feed);break;
        }
        ScrollView current=scroll;
        current.post(()->{if(current==scroll)current.scrollTo(0,previous);});
    }
    /** Lightweight underlined text sub-tabs (no heavy stacked button rows). */
    void subTabs(LinearLayout parent,String[] labels,int selected,IntConsumer callback){
        LinearLayout bar=a.line(true);
        bar.setPadding(a.dp(2),a.dp(2),a.dp(2),a.dp(2));
        for(int i=0;i<labels.length;i++){
            int idx=i;
            boolean on=i==selected;
            LinearLayout col=a.line(false);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClickable(true);
            col.setFocusable(true);
            col.setPadding(a.dp(4),a.dp(4),a.dp(4),0);
            TextView tv=a.text(labels[i],13,on?GREEN:MUTED);
            tv.setTypeface(Typeface.create("sans-serif-medium",on?Typeface.BOLD:Typeface.NORMAL));
            tv.setPadding(0,a.dp(2),0,a.dp(6));
            tv.setGravity(Gravity.CENTER);
            col.addView(tv);
            View underline=new View(a);
            underline.setBackgroundColor(on?GREEN:Color.TRANSPARENT);
            col.addView(underline,-1,a.dp(2));
            col.setOnClickListener(v->callback.accept(idx));
            a.add(bar,col,1,-2);
        }
        parent.addView(bar);
        separator(parent);
    }
    void choices(LinearLayout parent,String[] labels,int selected,IntConsumer callback){
        subTabs(parent,labels,selected,callback);
    }
    private void drillsHub(){
        subTabs(feed,DRILL_SUBS,drillSub,i->{drillSub=i;render(true);});
        if(drillSub==0)today();
        else if(drillSub<=3)catalog(drillSub-1);
        else history();
    }
    LinearLayout card(LinearLayout parent,int color){
        LinearLayout panel=hub.panel();
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(a.dp(16));
        int fill=color==Color.WHITE?SURFACE:(color==INK?EMERALD:color);
        bg.setColor(fill);
        bg.setStroke(a.dp(1),color==INK?0xff2e6b4f:BORDER);
        panel.setBackground(bg);
        a.add(parent,panel,0,-2);
        return panel;
    }
    Button action(LinearLayout parent,String name,int color,Runnable task){
        Button b=a.button(name,color,task);
        b.setMinHeight(a.dp(48));
        b.setPadding(a.dp(9),a.dp(9),a.dp(9),a.dp(9));
        a.add(parent,b,0,-2);
        return b;
    }
    void metric(LinearLayout row,String label,String value,boolean dark){
        LinearLayout col=a.line(false);
        col.addView(a.text(label,12,dark?0xffb7d4c9:MUTED));
        TextView n=hub.title(value,19);
        n.setTextColor(INK);
        col.addView(n);
        a.add(row,col,1,-2);
    }
    void separator(LinearLayout parent){
        View rule=new View(a);
        rule.setBackgroundColor(BORDER);
        a.add(parent,rule,0,1);
    }
    private void today(){
        JSONObject session=active(),profile=data.optJSONObject("profile");
        if(session!=null)live(session);
        else{
            LinearLayout goal=card(feed,INK);
            LinearLayout gTop=a.line(true);
            gTop.setGravity(Gravity.CENTER_VERTICAL);
            TextView heading=a.text("WEEKLY GOAL",11,GREEN);
            heading.setLetterSpacing(.1f);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            a.add(gTop,heading,1,-2);
            TextView editGoal=a.text("Edit goal ›",12,0xffc6ded3);
            editGoal.setTypeface(Typeface.DEFAULT_BOLD);
            editGoal.setPadding(a.dp(8),a.dp(2),a.dp(2),a.dp(2));
            editGoal.setOnClickListener(v->forms.profile());
            gTop.addView(editGoal);
            goal.addView(gTop);
            TextView title=hub.title(str(profile,"goal"),23);
            title.setTextColor(INK);
            goal.addView(title);
            goal.addView(a.text(profile.optInt("minutes")+" min   ·   "+profile.optInt("days")+" days a week",14,INK));
            if(!str(profile,"focus").isEmpty())goal.addView(a.text(str(profile,"focus"),14,INK));
            if(!str(profile,"cue").isEmpty())goal.addView(a.text("Cue   ·   "+str(profile,"cue"),14,GREEN));
            action(goal,"Explore drills, games & combine",GREEN,()->{drillSub=1;render(true);});
            JSONObject last=rows("history").optJSONObject(0);
            if(last!=null)sessionRow(feed,last,true);
        }
        feed.addView(hub.title("Your plan",23));
        JSONArray plan=rows("plan");
        if(plan.length()==0)feed.addView(a.text("Edit your training profile to plan the week.",14,MUTED));
        for(int i=0;i<plan.length();i++){
            JSONObject item=plan.optJSONObject(i);
            boolean done=item.optBoolean("done");
            LinearLayout block=card(feed,done?SAGE:Color.WHITE);
            block.addView(hub.caption("DAY "+item.optInt("day")+"   ·   "+item.optInt("minutes")+" MIN"+(done?"   ·   COMPLETE":"")));
            block.addView(hub.title(str(item,"title"),19));
            block.addView(a.text(str(item,"why"),14,MUTED));
            String id=str(item,"drill");
            if(session==null&&find(rows("drills"),"id",id)!=null)
                action(block,done?"Repeat drill":"Start "+drillName(id),done?Color.WHITE:INK,()->forms.start(id,"",""));
        }
        action(feed,"Edit training profile",Color.WHITE,forms::profile);
    }
    private String progress(JSONObject session){return session.optInt("count")+" / "+session.optInt("total");}
    private void live(JSONObject s){
        JSONObject step=s.optJSONObject("step");
        LinearLayout hero=card(feed,INK);
        hero.addView(a.text(str(s,"name")+"   ·   "+progress(s)+" shots",14,GREEN));
        ProgressBar progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff517566));
        progress.setMax(s.optInt("total",1));progress.setProgress(s.optInt("count"));
        a.add(hero,progress,0,12);
        if(step!=null){
            TextView title=hub.title(str(step,"title"),23);
            title.setTextColor(INK);hero.addView(title);
            LinearLayout numbers=a.line(true);
            String mode=str(step,"mode");
            boolean lane=step.optBoolean("lane")||mode.equals("lane");
            if(mode.equals("gap")){
                metric(numbers,"Club",str(step,"club"),true);
                metric(numbers,"Length",str(step,"length"),true);
            }else if(mode.equals("window")){
                metric(numbers,"Height",str(step,"height"),true);
                metric(numbers,"Shape",str(step,"shape"),true);
            }else{
                if(step.optDouble("target")>0)metric(numbers,lane?"Minimum":"Target",number(step,"target"," yd"),true);
                if(step.optDouble("radius")>0)metric(numbers,lane?"Either side":"Radius",number(step,"radius"," yd"),true);
            }
            metric(numbers,"Score",score(s),true);
            hero.addView(numbers);
            String length=str(step,"length");
            boolean fixed=mode.equals("gap")||str(s,"drill").equals("wedge");
            String required=str(step,"club");
            hero.addView(a.text((fixed?"Required":"Suggested")+"   ·   "+club(required)+
                (length.isEmpty()||length.equals("Full")?"":"   ·   "+length),15,GREEN));
            if(fixed&&a.squareConnected()&&!required.equals(Square.CLUBS[a.club()]))
                hero.addView(a.text(Arrays.asList(Square.CLUBS).contains(required)?
                    "Change your club in hand to count Square shots.":"Square has no matching club here. Disconnect to enter shots by hand.",14,0xffffd1ac));
            hero.addView(a.text(str(step,"tip"),14,INK));
        }
        if(s.optInt("count")>0)hero.addView(a.text(str(s,"summary"),15,GREEN));
        String cue=str(data.optJSONObject("profile"),"cue");
        if(!cue.isEmpty())hero.addView(a.text("Cue   ·   "+cue,14,GREEN));
        action(hero,"Club in hand   ·   "+a.clubs[a.club()]+"  ▾",PAPER,()->a.chooseClub(()->render(false)));
        LinearLayout controls=a.line(true);
        Button manual=a.button("Add shot",GREEN,()->forms.manual(s));
        boolean monitorOnly=str(s,"drill").equals("nine");
        manual.setEnabled(!saving&&!a.squareConnected()&&!monitorOnly);
        manual.setAlpha(manual.isEnabled()?1:.55f);
        a.add(controls,manual,1,48);
        a.add(controls,a.button("End session",Color.WHITE,()->forms.end(s)),1,48);
        feed.addView(controls);
        feed.addView(a.text(monitorOnly?"Nine Windows needs full monitor launch and spin axis readings.":a.squareConnected()?
            "Square advances this session when a matching shot is saved on this phone.":
            "Monitor readings count automatically. Use Add shot only without a monitor.",13,MUTED));
        action(feed,a.recording()?"Back to Practice":"Set up camera & Square",Color.WHITE,hub::practice);
        JSONArray points=array(s,"points");
        if(points.length()>0){
            LinearLayout previous=card(feed,SAGE);
            previous.addView(hub.caption("LAST SHOT"));
            point(previous,points.optJSONObject(points.length()-1));
        }
        blocks(feed,s);
        if(points.length()>1)action(feed,"View all "+points.length()+" shots",Color.WHITE,()->detail(s));
    }
    void cameraChanged(){
        if(recording==a.recording()&&square==a.squareConnected())return;
        recording=a.recording();square=a.squareConnected();
        if(active()!=null&&section==DRILLS_TAB&&drillSub==0)render(false);
    }
    private void catalog(int cat){
        if(active()!=null)feed.addView(a.text("Finish your current session before starting another.",14,MUTED));
        JSONArray drills=rows("drills");
        for(int i=0;i<drills.length();i++){
            JSONObject drill=drills.optJSONObject(i);
            if(!CATEGORIES[cat].equals(str(drill,"type")))continue;
            LinearLayout card=card(feed,Color.WHITE);
            String club=str(drill,"club");
            card.addView(hub.caption(drill.optInt("count")+" SHOTS   ·   "+(club.isEmpty()?"Choose your club":club(club))));
            card.addView(hub.title(str(drill,"name"),20));
            card.addView(a.text(str(drill,"description"),14,MUTED));
            if(active()==null)action(card,"Start "+str(drill,"name"),INK,()->forms.start(str(drill,"id"),"",""));
        }
    }
    private void blocks(LinearLayout parent,JSONObject s){
        JSONArray blocks=array(s,"blocks");
        if(blocks.length()==0)return;
        parent.addView(hub.title("Stages",20));
        for(int i=0;i<blocks.length();i++){
            JSONObject b=blocks.optJSONObject(i);
            LinearLayout row=a.line(true);
            a.add(row,a.text(str(b,"title"),14,INK),1,-2);
            row.addView(a.text(progress(b)+"   ·   "+score(b)+" pts",13,MUTED));
            parent.addView(row);
            separator(parent);
        }
    }
    void point(LinearLayout parent,JSONObject p){point(parent,p,null);}
    private void point(LinearLayout parent,JSONObject p,AlertDialog dialog){
        String clip=str(p,"clip");
        LinearLayout row=a.line(true);
        String outcome=p.isNull("hit")?"":p.optBoolean("hit")?"   ·   Hit":"   ·   Miss";
        a.add(row,hub.title(club(str(p,"club"))+outcome,17),1,-2);
        if(!p.isNull("score"))row.addView(a.text(score(p)+" pts",14,INK));
        parent.addView(row);
        String carry=number(p,"carry"," yd")+(p.optBoolean("estimated")?" est.":"");
        parent.addView(a.text(carry+" carry   ·   "+TrainingMath.side(p.optDouble("side"))+"   ·   "+str(p,"shape"),14,INK));
        ArrayList<String> values=new ArrayList<>();
        if(p.optDouble("target")>0)values.add(number(p,"target"," yd target"));
        if(!p.isNull("miss"))values.add(number(p,"miss"," yd away"));
        if(!p.isNull("speed"))values.add(number(p,"speed"," mph"));
        if(!p.isNull("axis"))values.add(number(p,"axis","° axis"));
        if(!p.isNull("launch"))values.add(number(p,"launch","° launch"));
        if(!p.isNull("start"))values.add(number(p,"start","° start"));
        if(!str(p,"length").isEmpty())values.add(str(p,"length"));
        if(!values.isEmpty())parent.addView(a.text(String.join("   ·   ",values),13,MUTED));
        if(!clip.isEmpty())action(parent,"Replay swing",Color.WHITE,()->{
            if(dialog!=null)dialog.dismiss();
            hub.trainingReplay(clip);
        });
    }
    private void history(){
        LinearLayout bar=a.line(true);
        choices(bar,new String[]{"Sessions","Leaderboard"},rankings?1:0,i->{rankings=i==1;render(true);});
        feed.addView(bar);
        if(!rankings){
            JSONArray history=rows("history");
            if(history.length()==0)feed.addView(a.text("Completed and ended sessions will appear here.",15,MUTED));
            for(int i=0;i<history.length();i++)sessionRow(feed,history.optJSONObject(i),false);
            return;
        }
        JSONArray board=rows("leaderboard");
        feed.addView(a.text("Best completed game and Combine scores for golfers on this phone.",14,MUTED));
        if(board.length()==0)feed.addView(a.text("Finish a game or Combine to get on the board.",15,MUTED));
        Map<String,List<JSONObject>> groups=new LinkedHashMap<>();
        for(int i=0;i<board.length();i++){
            JSONObject r=board.optJSONObject(i);
            groups.computeIfAbsent(str(r,"drill"),k->new ArrayList<>()).add(r);
        }
        for(String id:groups.keySet()){
            LinearLayout card=card(feed,Color.WHITE);
            card.addView(hub.title(drillName(id),19));
            List<JSONObject> group=groups.get(id);
            group.sort(Comparator.comparingInt((JSONObject item)->item.optInt("score")).reversed());
            int rank=0;
            for(int i=0;i<group.size();i++){
                JSONObject entry=group.get(i);
                if(i==0||entry.optInt("score")!=group.get(i-1).optInt("score"))rank=i+1;
                LinearLayout row=a.line(true);
                row.addView(a.text("#"+rank,14,MUTED));
                a.add(row,a.text(str(entry,"golfer"),16,INK),1,-2);
                row.addView(hub.title(score(entry),19));
                card.addView(row);
            }
        }
    }
    private void sessionRow(LinearLayout parent,JSONObject s,boolean latest){
        LinearLayout card=card(parent,Color.WHITE);
        card.addView(hub.caption((latest?"LAST SESSION   ·   ":"")+str(s,"status").toUpperCase(Locale.ROOT)));
        LinearLayout heading=a.line(true);
        a.add(heading,hub.title(str(s,"name"),19),1,-2);
        if(!s.isNull("score"))heading.addView(hub.title(score(s)+" pts",18));
        card.addView(heading);
        card.addView(a.text(date(s)+"   ·   "+progress(s)+" shots",13,MUTED));
        if(!str(s,"summary").isEmpty())card.addView(a.text(str(s,"summary"),14,INK));
        action(card,"Session details",SAGE,()->detail(s));
    }
    private void detail(JSONObject s){
        detailId=str(s,"id");
        detailBody=hub.panel();
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle(str(s,"name")).setView(hub.scroll(detailBody))
            .setNegativeButton("Close",null).create();
        details=dialog;
        dialog.setOnDismissListener(d->{
            if(details==dialog){details=null;detailBody=null;detailId=null;}
        });
        fillDetail(s);
        dialog.show();
    }
    // An open session sheet can outlive a retained clip or receive another Square reading.
    private void fillDetail(JSONObject s){
        LinearLayout body=detailBody;
        body.removeAllViews();
        body.addView(a.text(date(s)+"   ·   "+progress(s)+" shots",14,MUTED));
        body.addView(hub.title("Score   "+score(s),22));
        body.addView(a.text(str(s,"summary"),14,INK));
        blocks(body,s);
        JSONArray points=array(s,"points");
        body.addView(hub.title("Shots",20));
        for(int i=0;i<points.length();i++){
            JSONObject shot=points.optJSONObject(i);
            body.addView(hub.caption("SHOT "+(i+1)));
            point(body,shot,details);
            separator(body);
        }
    }
}
