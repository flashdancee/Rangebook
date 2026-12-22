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
    static final int SAGE=0xffe7efdb, CLAY=0xffa23d1b, BORDER=0xffd5dfd0;
    private static final int TODAY=0, DRILLS=1, BAG=2, STATS=3, HISTORY=4;
    private static final String[] SECTIONS={"Today","Drills","Bag","Stats","History"};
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
    private int section,category,request;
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
        section=category=0;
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
            boolean rejected=e instanceof Studio.RejectedMessage;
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
        if(started||finished||op.equals("start"))section=TODAY;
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
        sections.setPadding(a.dp(6),a.dp(2),a.dp(6),0);
        parent.addView(sections,-1,a.dp(56));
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
        Button open=a.button(text+"   ›",SAGE,()->{section=TODAY;hub.train();});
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
        choices(sections,SECTIONS,section,this::select);
        feed.removeAllViews();
        LinearLayout head=a.line(true);
        TextView name=hub.title(hub.golfer,21);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        a.add(head,name,1,-2);
        if(data!=null)head.addView(a.button("Profile",PAPER,forms::profile),a.dp(76),a.dp(48));
        Button update=a.button(saving?"Saving…":"Refresh",Color.WHITE,this::refresh);
        update.setEnabled(!saving);
        head.addView(update,a.dp(88),a.dp(48));
        feed.addView(head);
        if(!error.isEmpty())feed.addView(a.text(error+(data==null?"":" Showing the last saved details."),14,CLAY));
        if(data==null){
            if(error.isEmpty())feed.addView(a.text("Loading your training plan…",15,MUTED));
            return;
        }
        if(section!=TODAY&&active()!=null)
            action(feed,str(active(),"name")+"   ·   "+progress(active())+"   ›",INK,()->select(TODAY));
        switch(section){
            case TODAY: today();break;
            case DRILLS: catalog();break;
            case BAG: stats.bag(feed);break;
            case STATS: stats.stats(feed,filter.equals(loadedFilter));break;
            case HISTORY: history();break;
        }
        ScrollView current=scroll;
        current.post(()->{if(current==scroll)current.scrollTo(0,previous);});
    }
    void choices(LinearLayout parent,String[] labels,int selected,IntConsumer callback){
        for(int i=0;i<labels.length;i++){
            int index=i;
            Button b=a.button(labels[i],i==selected?GREEN:PAPER,()->callback.accept(index));
            b.setPadding(a.dp(1),0,a.dp(1),0);
            b.setSelected(i==selected);
            b.setTextSize(labels.length>4?12:14);
            a.add(parent,b,1,48);
        }
    }
    LinearLayout card(LinearLayout parent,int color){
        LinearLayout panel=hub.panel();
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(a.dp(16));
        bg.setColor(color);
        if(color==Color.WHITE)bg.setStroke(a.dp(1),BORDER);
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
        if(dark)n.setTextColor(PAPER);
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
            TextView heading=a.text("YOUR GOAL",11,GREEN);
            heading.setLetterSpacing(.1f);
            goal.addView(heading);
            TextView title=hub.title(str(profile,"goal"),25);
            title.setTextColor(PAPER);
            goal.addView(title);
            goal.addView(a.text(profile.optInt("minutes")+" min   ·   "+profile.optInt("days")+" days a week",14,PAPER));
            if(!str(profile,"focus").isEmpty())goal.addView(a.text(str(profile,"focus"),14,PAPER));
            if(!str(profile,"cue").isEmpty())goal.addView(a.text("Cue   ·   "+str(profile,"cue"),14,GREEN));
            action(goal,"Explore drills, games & combine",GREEN,()->select(DRILLS));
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
            title.setTextColor(PAPER);hero.addView(title);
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
            hero.addView(a.text(str(step,"tip"),14,PAPER));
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
            (a.local()?"Square advances this session when a matching shot is saved on this phone.":"Square advances this session after each upload."):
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
        if(active()!=null&&section==TODAY)render(false);
    }
    private void catalog(){
        LinearLayout bar=a.line(true);
        choices(bar,new String[]{"Drills","Games","Combine"},category,i->{category=i;render(true);});
        feed.addView(bar);
        if(active()!=null)feed.addView(a.text("Finish your current session before starting another.",14,MUTED));
        JSONArray drills=rows("drills");
        for(int i=0;i<drills.length();i++){
            JSONObject drill=drills.optJSONObject(i);
            if(!CATEGORIES[category].equals(str(drill,"type")))continue;
            LinearLayout card=card(feed,Color.WHITE);
            String club=str(drill,"club");
            card.addView(hub.caption(drill.optInt("count")+" SHOTS   ·   "+(club.isEmpty()?"Choose your club":club(club))));
            card.addView(hub.title(str(drill,"name"),21));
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
        if(a.local())feed.addView(a.text("Best completed game and Combine scores for golfers on this phone.",14,MUTED));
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
