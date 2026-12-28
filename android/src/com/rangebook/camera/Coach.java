package com.rangebook.camera;

import android.app.AlertDialog;
import android.graphics.*;
import android.text.TextUtils;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** The only path to confirmation is a displayed, complete studio preview. */
final class Coach {
    private static final String[] GOALS={"General improvement","Contact","Direction","Distance and power",
        "Slice or hook","Balance","Tempo"};
    private final ReviewHub hub;
    private final MainActivity a;
    private final Set<String> watching=new HashSet<>();
    private JSONArray reviews=new JSONArray(),jobs=new JSONArray();
    private JSONObject progress;
    private ScrollView scroll;
    private LinearLayout feed;
    private int generation;
    private boolean loading,loaded;
    private String error="",advice="";
    private final Runnable poll=this::fetch;
    // Coach sub-navigation & collapsible UI state
    private int subTab=0; // 0 = Session, 1 = History
    private boolean hardwareExpanded=false,cueExpanded=false,statsExpanded=false;
    private final Set<String> expandedReviews=new HashSet<>();
    private String lastSessionReviewId="";
    // Active Coach Session state (multi-block coaching with voice-to-text feel)
    private boolean sessionActive,sessionBusy;
    private int sessionNumber=1,sessionBlock=1,sessionTarget=10;
    private long sessionBlockStart;
    private String sessionClub="ALL",sessionSport="None",sessionFeel="",sessionCue="";
    private CoachPhysics.BlockSummary priorBlockSummary;
    private boolean sessionUseRecent;
    // Live mini camera alignment preview in Coach tab
    private AlignmentPreview alignmentView;
    private Bitmap previewBuffer;
    private final Runnable previewTick=new Runnable(){
        public void run(){
            if(!hub.historyVisible()||!hub.foreground||!a.cameraRunning()||alignmentView==null)return;
            Bitmap frame=a.previewFrame(previewBuffer,420);
            if(frame!=null){
                if(previewBuffer!=null&&previewBuffer!=frame&&!previewBuffer.isRecycled())previewBuffer.recycle();
                previewBuffer=frame;
                alignmentView.setFrame(frame);
            }
            hub.main.postDelayed(this,120);
        }
    };

    Coach(ReviewHub hub){this.hub=hub;a=hub.a;}
    void reset(){
        watching.clear();
        stopPreview();
        if(previewBuffer!=null&&!previewBuffer.isRecycled())previewBuffer.recycle();
        previewBuffer=null;
        sessionActive=false;sessionBusy=false;sessionFeel="";sessionCue="";lastSessionReviewId="";priorBlockSummary=null;
        subTab=0;hardwareExpanded=false;cueExpanded=false;statsExpanded=false;expandedReviews.clear();
        invalidate();
    }
    void invalidate(){
        ++generation;
        hub.main.removeCallbacks(poll);
        stopPreview();
        reviews=new JSONArray();jobs=new JSONArray();
        progress=null;advice="";
        loaded=loading=false;
        error="";
    }
    private void stopPreview(){
        hub.main.removeCallbacks(previewTick);
        alignmentView=null;
    }
    private void startPreview(AlignmentPreview view){
        hub.main.removeCallbacks(previewTick);
        alignmentView=view;
        if(view!=null&&hub.historyVisible()&&hub.foreground&&a.cameraRunning()){
            hub.main.post(previewTick);
        }
    }
    void resume(){
        if(hub.owner>0&&(hub.historyVisible()||!watching.isEmpty()))fetch();
        if(alignmentView!=null&&hub.historyVisible()&&a.cameraRunning())startPreview(alignmentView);
    }
    void hardwareChanged(){if(hub.historyVisible())render();}
    void show(LinearLayout parent){
        feed=hub.panel();
        scroll=hub.scroll(feed);
        parent.addView(scroll,-1,-1);
        render();
        fetch();
    }
    private void schedule(){
        hub.main.removeCallbacks(poll);
        if(hub.foreground&&!watching.isEmpty())hub.main.postDelayed(poll,error.isEmpty()?3000:12000);
    }
    private void fetch(){
        if(loading)return;
        loading=true;
        int run=generation;
        hub.call("coach/history",null,data->{
            if(run!=generation)return;
            loading=false;
            loaded=true;
            error="";
            advice=data.optString("advice","");
            progress=data.optJSONObject("progress");
            reviews=data.optJSONArray("reviews");
            jobs=data.optJSONArray("jobs");
            if(reviews==null)reviews=new JSONArray();
            if(jobs==null)jobs=new JSONArray();
            for(int i=0;i<reviews.length();i++){
                if(watching.remove(reviews.optJSONObject(i).optString("id"))){
                    if(hub.foreground)hub.note("Your review is ready in Coach.");
                    hub.refresh();
                }
            }
            Set<String> active=new HashSet<>();
            for(int i=0;i<jobs.length();i++){
                JSONObject job=jobs.optJSONObject(i);
                String id=job.optString("id");
                if("failed".equals(job.optString("status"))){
                    if(watching.remove(id)&&hub.foreground)hub.note("Review failed. See Coach for details.");
                }else active.add(id);
            }
            watching.clear();
            watching.addAll(active);
            render();
            schedule();
        },e->{
            if(run!=generation)return;
            loading=false;
            error=ReviewHub.problem(e);
            render();
            schedule();
        });
    }
    private static String cleanText(String s){
        if(s==null)return "";
        return s.replaceAll("(?m)^#{1,6}\\s*","")
                .replace("**","")
                .replace("__","")
                .replace("`","")
                .replaceAll("(?m)^\\*\\s+","• ")
                .trim();
    }
    private static String label(JSONObject r){
        String stamp=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
            .format(new Date(r.optLong("created")*1000));
        return stamp+"   ·   "+r.optString("club")+"   "+r.optString("view");
    }
    private void progressRow(LinearLayout card,String metric,String latest,String prior,boolean heading){
        LinearLayout row=a.line(true);
        for(String value:new String[]{metric,latest,prior}){
            boolean label=row.getChildCount()==0;
            TextView cell=a.text(value,heading?12:14,heading?MUTED:INK);
            if(!label)cell.setGravity(Gravity.END);
            if(!heading&&!label)cell.setTypeface(Typeface.DEFAULT_BOLD);
            a.add(row,cell,label?1.18f:1,-2);
        }
        card.addView(row);
    }
    private static String reading(JSONObject group,String field){
        double value=group==null?Double.NaN:group.optDouble(field);
        if(!Double.isFinite(value))return "—";
        if(field.equals("speed"))return ReviewHub.fmt(value)+" mph";
        return ReviewHub.fmt(Math.abs(value))+"°"+(value==0?"":value>0?" R":" L");
    }
    private void snapshot(){
        // The studio groups and deduplicates the practice readings, including shots without video.
        if(progress==null||progress.optJSONObject("recent")==null)return;
        JSONObject recent=progress.optJSONObject("recent"),prior=progress.optJSONObject("prior");
        LinearLayout card=hub.panel();
        android.graphics.drawable.GradientDrawable background=new android.graphics.drawable.GradientDrawable();
        background.setCornerRadius(a.dp(14));
        background.setColor(0xffe8efda);
        card.setBackground(background);
        card.addView(hub.caption("LOCAL PRACTICE   ·   "+progress.optString("club")+"   ·   "+progress.optString("hand")));
        progressRow(card,"Median","Latest 5","Previous 5",true);
        progressRow(card,"Ball speed",reading(recent,"speed"),reading(prior,"speed"),false);
        progressRow(card,"Spin axis",reading(recent,"axis"),reading(prior,"axis"),false);
        card.addView(a.text("From practice readings only. No AI used.",12,MUTED));
        a.add(feed,card,0,-2);
    }
    private static String shortDate(JSONObject r){
        return DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT)
            .format(new Date(r.optLong("created")*1000));
    }
    private JSONObject findReview(String id){
        if(id==null||id.isEmpty())return null;
        for(int i=0;i<reviews.length();i++){
            JSONObject r=reviews.optJSONObject(i);
            if(r!=null&&id.equals(r.optString("id")))return r;
        }
        return null;
    }
    private void renderSubTabs(){
        LinearLayout bar=a.line(true);
        android.graphics.drawable.GradientDrawable segBg=new android.graphics.drawable.GradientDrawable();
        segBg.setCornerRadius(a.dp(14));
        segBg.setColor(SURFACE);
        segBg.setStroke(a.dp(1),BORDER);
        bar.setBackground(segBg);
        bar.setPadding(a.dp(4),a.dp(4),a.dp(4),a.dp(4));
        String sessionLabel=sessionActive?"Session  ●":"Session";
        String historyLabel="History ("+reviews.length()+")";
        Button sBtn=a.button(sessionLabel,subTab==0?GREEN:PAPER,()->{
            if(subTab!=0){subTab=0;render();}
        });
        Button hBtn=a.button(historyLabel,subTab==1?GREEN:PAPER,()->{
            if(subTab!=1){subTab=1;render();}
        });
        a.add(bar,sBtn,1,38);
        View gap=new View(a);
        bar.addView(gap,a.dp(6),1);
        a.add(bar,hBtn,1,38);
        a.add(feed,bar,0,-2);
    }
    private void renderProviderFooter(){
        PhoneCoach phoneCoach=a.phone.coach;
        GeminiAccount gem=a.phone.gemini;
        PlanAccount account=a.phone.account;
        LinearLayout row=a.line(true);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(13));
        bg.setColor(SURFACE);
        bg.setStroke(a.dp(1),BORDER);
        row.setBackground(bg);
        row.setPadding(a.dp(12),a.dp(8),a.dp(8),a.dp(8));
        row.setGravity(Gravity.CENTER_VERTICAL);
        String label=phoneCoach.connected()
            ?"AI: "+phoneCoach.providerName()+" · "+phoneCoach.activeModel()
            :"AI coach: Not connected";
        TextView info=a.text(label,13,phoneCoach.connected()?MUTED:WARN);
        info.setMaxLines(1);
        info.setEllipsize(TextUtils.TruncateAt.END);
        a.add(row,info,1,-2);
        Button btn=a.button(phoneCoach.connected()?"Switch":"Connect",phoneCoach.connected()?SURFACE2:GREEN,()->{
            ArrayList<String> opts=new ArrayList<>();
            opts.add(gem.ready()?"Google Gemini settings":"Connect Google Gemini");
            opts.add(account.ready()?"ChatGPT settings":account.active()?"ChatGPT (signing in…)":"Connect ChatGPT");
            if(account.ready())opts.add("Manage ChatGPT usage");
            a.choose("AI coach provider",opts.toArray(new String[0]),phoneCoach.useGemini()?0:1,i->{
                if(i==0)a.geminiOptions();
                else if(i==1)a.accountOptions();
                else if(i==2)new PlanMenu(a,()->{}).manage();
            });
        });
        row.addView(btn,a.dp(86),a.dp(34));
        a.add(feed,row,0,-2);
    }
    private void renderLocalStatsAccordion(){
        boolean hasAdvice=!advice.isEmpty();
        boolean hasProgress=progress!=null&&progress.optJSONObject("recent")!=null;
        if(!hasAdvice&&!hasProgress)return;
        LinearLayout card=hub.panel();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(14));
        bg.setColor(SURFACE);
        bg.setStroke(a.dp(1),BORDER);
        card.setBackground(bg);
        LinearLayout top=a.line(true);
        top.setGravity(Gravity.CENTER_VERTICAL);
        a.add(top,hub.caption("LOCAL PRACTICE STATS"),1,-2);
        TextView chev=a.text(statsExpanded?"Hide ▴":"Show ▾",13,GREEN);
        chev.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(chev);
        top.setOnClickListener(v->{statsExpanded=!statsExpanded;render();});
        card.addView(top);
        if(!statsExpanded){
            String summaryLine=hasAdvice?advice.split("\\n")[0]:progress.optString("club")+" · "+progress.optString("hand");
            TextView teaser=a.text(summaryLine,13,MUTED);
            teaser.setMaxLines(1);
            teaser.setEllipsize(TextUtils.TruncateAt.END);
            teaser.setOnClickListener(v->{statsExpanded=true;render();});
            card.addView(teaser);
        }else{
            if(hasAdvice)card.addView(a.text(advice,14,INK));
            if(hasProgress){
                JSONObject recent=progress.optJSONObject("recent"),prior=progress.optJSONObject("prior");
                card.addView(hub.caption(progress.optString("club")+"   ·   "+progress.optString("hand")));
                progressRow(card,"Median","Latest 5","Previous 5",true);
                progressRow(card,"Ball speed",reading(recent,"speed"),reading(prior,"speed"),false);
                progressRow(card,"Spin axis",reading(recent,"axis"),reading(prior,"axis"),false);
                card.addView(a.text("From practice readings only. No AI used.",12,MUTED));
            }
        }
        a.add(feed,card,0,-2);
    }
    private void renderHistoryTab(){
        stopPreview();
        for(int i=0;i<jobs.length();i++){
            JSONObject job=jobs.optJSONObject(i);
            boolean failed="failed".equals(job.optString("status"));
            LinearLayout jCard=hub.panel();
            android.graphics.drawable.GradientDrawable jBg=new android.graphics.drawable.GradientDrawable();
            jBg.setCornerRadius(a.dp(14));
            jBg.setColor(failed?0xff2b1616:SURFACE);
            jBg.setStroke(a.dp(1),failed?0xff6e322a:BORDER);
            jCard.setBackground(jBg);
            jCard.addView(hub.title(job.optString("focus","Review")+"  ·  "+job.optString("status"),16));
            jCard.addView(a.text(failed?job.optString("error","Review failed."):
                "Analysing your shots… your result will appear here.",13,failed?WARN:MUTED));
            a.add(feed,jCard,0,-2);
        }
        if(reviews.length()==0){
            LinearLayout empty=hub.panel();
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(a.dp(16));bg.setColor(SURFACE);bg.setStroke(a.dp(1),BORDER);empty.setBackground(bg);
            empty.addView(hub.title("No coaching sessions yet",18));
            empty.addView(a.text("Start an Active Coach Session or open any swing replay to get AI feedback. Past sessions and follow-up Q&As are saved here.",14,MUTED));
            a.add(empty,a.button("Go to Session",GREEN,()->{subTab=0;render();}),0,46);
            a.add(feed,empty,0,-2);
            return;
        }
        for(int i=0;i<reviews.length();i++){
            JSONObject review=reviews.optJSONObject(i);
            String id=review.optString("id");
            boolean open=expandedReviews.contains(id);
            JSONArray thread=review.optJSONArray("thread");
            int qaPairs=thread==null?0:thread.length()/2;

            LinearLayout card=hub.panel();
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(a.dp(15));
            bg.setColor(open?SURFACE2:SURFACE);
            bg.setStroke(a.dp(1),open?0xff347555:BORDER);
            card.setBackground(bg);

            // Tappable accordion header
            LinearLayout top=a.line(true);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titleCol=a.line(false);
            TextView heading=hub.title(review.optString("focus","Coaching note"),17);
            titleCol.addView(heading);
            String club=review.optString("club","");
            String meta=shortDate(review)+(club.isEmpty()?"":"  ·  "+club)
                +(qaPairs>0?"  ·  "+qaPairs+" Q&A"+(qaPairs==1?"":"s"):"");
            titleCol.addView(a.text(meta,12,MUTED));
            a.add(top,titleCol,1,-2);
            TextView toggle=a.text(open?"Collapse ▴":"Open ▾",13,GREEN);
            toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setPadding(a.dp(8),a.dp(4),a.dp(2),a.dp(4));
            top.addView(toggle);
            View.OnClickListener flip=v->{
                if(expandedReviews.contains(id))expandedReviews.remove(id);
                else expandedReviews.add(id);
                render();
            };
            top.setOnClickListener(flip);
            card.addView(top);

            String cleaned=cleanText(review.optString("review"));
            if(!open){
                TextView snippet=a.text(cleaned,13,MUTED);
                snippet.setMaxLines(2);
                snippet.setEllipsize(TextUtils.TruncateAt.END);
                snippet.setOnClickListener(flip);
                card.addView(snippet);
            }else{
                card.addView(a.text(review.optString("provider")+"  ·  "+review.optString("model"),12,MUTED));
                TextView result=a.text(cleaned,15,INK);
                result.setLineSpacing(a.dp(3),1);
                result.setTextIsSelectable(true);
                card.addView(result);

                // Follow-up conversation thread
                if(thread!=null&&thread.length()>0){
                    View div=new View(a);
                    div.setBackgroundColor(BORDER);
                    a.add(card,div,0,1);
                    card.addView(hub.caption("FOLLOW-UP Q&A"));
                    for(int t=0;t<thread.length();t++){
                        JSONObject turn=thread.optJSONObject(t);
                        if(turn==null)continue;
                        boolean isUser="user".equals(turn.optString("role"));
                        LinearLayout bubble=a.line(false);
                        android.graphics.drawable.GradientDrawable bBg=new android.graphics.drawable.GradientDrawable();
                        bBg.setCornerRadius(a.dp(11));
                        bBg.setColor(isUser?BADGE_BG:SURFACE);
                        bBg.setStroke(a.dp(1),isUser?0xff2e6b4f:BORDER);
                        bubble.setBackground(bBg);
                        bubble.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
                        TextView who=a.text(isUser?"You asked:":"Coach:",12,isUser?GREEN:MUTED);
                        who.setTypeface(Typeface.DEFAULT_BOLD);
                        bubble.addView(who);
                        TextView msg=a.text(cleanText(turn.optString("text")),14,INK);
                        msg.setLineSpacing(a.dp(2),1);
                        msg.setTextIsSelectable(true);
                        bubble.addView(msg);
                        a.add(card,bubble,0,-2);
                    }
                }

                // Follow-up reply button
                a.add(card,a.button("💬  Ask coach a follow-up",GREEN,()->openFollowUpDialog(review)),0,46);

                // Replay / compare clip buttons (open as popup window so you stay right in Coach)
                JSONArray ids=review.optJSONArray("clips");
                if(ids!=null&&ids.length()>0){
                    JSONObject first=hub.byId(ids.optString(0));
                    JSONObject second=hub.byId(ids.optString(1));
                    if(first!=null&&second!=null){
                        a.add(card,a.button("▶  Replay comparison",SURFACE2,()->hub.playPopup(first,second)),0,44);
                    }else if(first!=null){
                        JSONObject latest=ids.length()==1?hub.latestMatch(first,review):null;
                        if(latest!=null){
                            a.pair(card,
                                a.button("▶  Replay swing",SURFACE2,()->hub.playPopup(first)),
                                a.button("Compare latest",INK,()->hub.playPopup(first,latest)));
                        }else{
                            a.add(card,a.button("▶  Replay swing",SURFACE2,()->hub.playPopup(first)),0,44);
                        }
                    }
                }
            }
            a.add(feed,card,0,-2);
        }
        feed.addView(a.text("Keeps your last "+PhoneLibrary.MAX_REVIEWS+" coaching notes on this phone.",12,MUTED));
    }
    void render(){
        if(!hub.historyVisible()||feed==null)return;
        int y=scroll.getScrollY();
        feed.removeAllViews();
        LinearLayout header=a.line(true);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hTitle=a.line(false);
        hTitle.addView(hub.title("Coach",23));
        String handBadge=a.left()?"LH":"RH";
        hTitle.addView(hub.caption(hub.golfer+"   ·   "+handBadge+"   ·   "+reviews.length()+" SAVED"));
        a.add(header,hTitle,1,-2);
        header.addView(a.button("Refresh",Color.WHITE,()->{hub.refresh();fetch();}),a.dp(84),a.dp(42));
        feed.addView(header);
        renderSubTabs();
        if(!error.isEmpty())feed.addView(a.text(error,14,INK));
        else if(!loaded)feed.addView(a.text("Loading history…",14,MUTED));
        if(subTab==0){
            renderActiveSession();
            renderLocalStatsAccordion();
            renderProviderFooter();
        }else{
            renderHistoryTab();
        }
        if(y>0)scroll.post(()->scroll.scrollTo(0,y));
    }
    private Button pick(String name,String[] values,int[] choices,int field){
        Button b=a.button(name+"  ·  "+values[choices[field]]+"   ▾",Color.WHITE,()->{});
        b.setOnClickListener(v->a.choose(name,values,choices[field],index->{
            choices[field]=index;
            b.setText(name+"  ·  "+values[index]+"   ▾");
        }));
        return b;
    }
    private int match(String[] values,String text){
        for(int i=1;i<values.length;i++)if(values[i].equalsIgnoreCase(text))return i;
        return 0;
    }
    void setup(JSONObject[] shots,double[] hits){
        LinearLayout form=hub.panel();
        form.addView(hub.caption(hub.golfer+"   ·   PHONE PREVIEW"));
        form.addView(a.text("Choose what to work on. No frames go to an AI provider until you confirm the preview.",14,MUTED));
        int[] goal={0};
        a.add(form,pick("Focus",GOALS,goal,0),0,52);
        CheckBox training=new CheckBox(a);
        training.setText("Include training goals, cues and progress");
        training.setTextColor(INK);
        training.setTextSize(14);
        training.setMinHeight(a.dp(48));
        form.addView(training);
        form.addView(a.text("Optional for this review only. Check the exact details with the frames before sending.",13,MUTED));
        String[] previous={""};
        Button context=a.button("Previous review  ·  None   ▾",Color.WHITE,()->{});
        TextView quote=a.text("",13,MUTED);
        context.setOnClickListener(v->{
            if(!loaded){fetch();hub.note("Loading history. Try again shortly.");return;}
            if(reviews.length()==0){hub.note("No previous reviews for this golfer.");return;}
            JSONArray items=reviews;
            String[] labels=new String[items.length()+1];
            labels[0]="None";
            int selected=0;
            for(int i=0;i<items.length();i++){
                JSONObject r=items.optJSONObject(i);
                labels[i+1]=r.optString("focus")+"\n"+label(r);
                if(r.optString("id").equals(previous[0]))selected=i+1;
            }
            a.choose("Include one previous review",labels,selected,i->{
                JSONObject r=i==0?null:items.optJSONObject(i-1);
                previous[0]=r==null?"":r.optString("id");
                context.setText("Previous review  ·  "+(r==null?"None":r.optString("focus"))+"   ▾");
                quote.setText(r==null?"":r.optString("review"));
            });
        });
        a.add(form,context,0,52);
        form.addView(quote);
        String[] hands={"Omit","RH","LH"},views={"Omit","Face on","Down the line"};
        String[] clubs=new String[a.clubs.length+1];
        clubs[0]="Omit";
        System.arraycopy(a.clubs,0,clubs,1,a.clubs.length);
        int[][] fields=new int[shots.length][3];
        for(int i=0;i<shots.length;i++){
            JSONObject shot=shots[i];
            form.addView(hub.title((shots.length>1?(i==0?"A   ·   ":"B   ·   "):"")+ReviewHub.date(shot),17));
            int[] f=fields[i];
            f[0]=match(clubs,shot.optString("club"));
            if(f[0]==0)f[0]=Arrays.asList(Square.CLUBS).indexOf(shot.optString("club"))+1;
            f[1]=match(hands,shot.optString("hand"));
            if(f[1]==0)f[1]=a.left()?2:1;
            f[2]=match(views,shot.optString("view"));
            a.pair(form,pick("Club",clubs,f,0),pick("Hand",hands,f,1));
            a.add(form,pick("View",views,f,2),0,48);
            form.addView(a.text(hits[i]<0?"Even spacing across the clip":String.format(Locale.US,"Impact cue   ·   %.3f s",hits[i]),13,MUTED));
        }
        int owner=hub.owner;
        new AlertDialog.Builder(a).setTitle("Swing review").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).setPositiveButton("Preview frames",(d,which)->{
                if(owner!=hub.owner)return;
                try{
                    JSONArray clips=new JSONArray();
                    for(int i=0;i<shots.length;i++){
                        int[] f=fields[i];
                        clips.put(new JSONObject().put("id",shots[i].getString("id")).put("key",shots[i].getString("key"))
                            .put("impact",hits[i]>=0?hits[i]:JSONObject.NULL)
                            .put("club",f[0]==0?"":Square.CLUBS[f[0]-1]).put("view",f[2]==0?"":views[f[2]])
                            .put("hand",f[1]==0?"":hands[f[1]]));
                    }
                    JSONObject body=new JSONObject().put("op","preview").put("focus",GOALS[goal[0]]).put("clips",clips);
                    if(training.isChecked())body.put("useProfile",true);
                    if(!previous[0].isEmpty())body.put("previous",previous[0]);
                    preview(body,shots.length);
                }catch(JSONException e){hub.note("Refresh Swings first.");}
            }).show();
        fetch();
    }
    private void preview(JSONObject body,int count){
        AlertDialog wait=new AlertDialog.Builder(a).setTitle("Preparing frames…")
            .setMessage("Selecting six frames on this phone. Nothing has been sent.")
            .setNegativeButton("Cancel",null).show();
        hub.call("coach",body,data->{
            if(!wait.isShowing())return;
            wait.dismiss();
            try{consent(data,count);}
            catch(Exception e){hub.note("Preview incomplete. No review was sent.");}
        },e->{
            if(!wait.isShowing())return;
            wait.dismiss();
            hub.note(ReviewHub.problem(e));
        });
    }
    private String readings(JSONObject launch) throws JSONException {
        ArrayList<String> parts=new ArrayList<>();
        String[] names={"hand","club","view","speed","vla","hla","axis","spin","path","face","faceToPath","attack","loft","smash"};
        String[] units={"","",""," m/s ball speed","° launch","° start","° spin axis"," rpm","° path","° face","° face-to-path","° AoA","° loft"," smash"};
        for(int i=0;i<names.length;i++)if(launch.has(names[i]))parts.add(launch.getString(names[i])+units[i]);
        return parts.isEmpty()?"No launch data or club details":String.join("   ·   ",parts);
    }
    private void consent(JSONObject data,int count)throws Exception{
        String ticket=data.getString("ticket"),provider=data.getString("destination");
        JSONArray sheets=data.getJSONArray("sheets");
        if(sheets.length()!=count||ticket.isEmpty()||provider.isEmpty())throw new JSONException("Incomplete preview");
        LinearLayout form=hub.panel();
        form.addView(hub.title(data.getString("focus"),20));
        form.addView(a.text(provider+"   ·   "+data.getString("model"),14,INK));
        form.addView(a.text(data.optBoolean("connected")
            ?"Using "+provider+"   ·   "+data.optString("model")
            :"Connect Google Gemini or ChatGPT in Coach to send a review.",14,MUTED));
        for(int i=0;i<count;i++){
            JSONObject sheet=sheets.getJSONObject(i);
            byte[] jpeg=Base64.decode(sheet.getString("image"),Base64.DEFAULT);
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,options);
            if(options.outWidth<=0||options.outHeight<=0||options.outWidth>2304||options.outHeight>1600)throw new JSONException("Unexpected sheet size");
            Bitmap bitmap=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
            if(bitmap==null)throw new JSONException("Missing image");
            form.addView(hub.caption((i==0?"A":"B")+"   ·   SIX FRAMES   ·   TAP TO ENLARGE"));
            ImageView image=new ImageView(a);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setContentDescription("Six swing frames in time order. Tap to enlarge.");
            image.setOnClickListener(v->{
                ImageView large=new ImageView(a);
                large.setImageBitmap(bitmap);
                large.setAdjustViewBounds(true);
                HorizontalScrollView strip=new HorizontalScrollView(a);
                strip.addView(large,a.dp(768),a.dp(Math.round(768f*bitmap.getHeight()/bitmap.getWidth())));
                ScrollView vertical=new ScrollView(a);
                vertical.addView(strip);
                new AlertDialog.Builder(a).setView(vertical).setNegativeButton("Back",null).show();
            });
            a.add(form,image,0,-2);
            form.addView(a.text(readings(sheet.getJSONObject("launch")),14,INK));
            JSONArray offsets=sheet.optJSONArray("offsets");
            form.addView(a.text(offsets==null?"Even spacing across the clip":"Seconds from impact   "+offsets.join(", "),13,MUTED));
        }
        String training=data.optString("training","");
        if(!training.isEmpty()){
            form.addView(hub.caption("INCLUDED TRAINING DETAILS"));
            form.addView(a.text(training,14,INK));
        }
        String context=data.optString("context","");
        if(!context.isEmpty()){
            form.addView(hub.caption("INCLUDED PREVIOUS REVIEW"));
            form.addView(a.text(context,14,INK));
        }
        form.addView(a.text("Share these frames, details, focus and any displayed context with "+provider+
            "? Get permission from everyone pictured. The full video stays in your library. Preview expires in three minutes.",14,INK));
        int owner=hub.owner;
        if(!data.optBoolean("connected")){
            new AlertDialog.Builder(a).setTitle("Local preview").setView(hub.scroll(form))
                .setPositiveButton("Connect Gemini",(d,i)->a.geminiOptions())
                .setNeutralButton("ChatGPT",(d,i)->a.accountOptions())
                .setNegativeButton("Close",null).show();
            return;
        }
        Button send=a.button("Send to "+provider,INK,()->{});
        a.add(form,send,0,52);
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Confirm AI review").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).show();
        send.setOnClickListener(v->{
            send.setEnabled(false);
            dialog.dismiss();
            if(owner!=hub.owner)return;
            try{
                JSONObject confirmation=new JSONObject().put("op","confirm").put("confirmed",true)
                    .put("ticket",ticket).put("background",true);
                hub.call("coach",confirmation,result->{
                    String id=result.optString("job");
                    if(id.isEmpty()){hub.note("Check Coach history for your result.");return;}
                    ++generation;loading=false;
                    watching.add(id);
                    hub.note("Review queued. Keep practising or open Coach.");
                    fetch();
                },e->hub.note(ReviewHub.problem(e)+" Check Coach before retrying."));
            }catch(JSONException e){hub.note("Open a new preview.");}
        });
    }

    private static final class AlignmentPreview extends View {
        private Bitmap frame;
        private final Paint imgPaint=new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint guidePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBg=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeText=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst=new RectF();
        private final float density;

        AlignmentPreview(MainActivity a){
            super(a);
            density=a.getResources().getDisplayMetrics().density;
            setBackgroundColor(0xff081f19);
            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setColor(0x99d6f879);
            guidePaint.setStrokeWidth(1.5f*density);
            guidePaint.setPathEffect(new DashPathEffect(new float[]{8f*density,6f*density},0));
            badgeBg.setColor(0xb8103a29);
            badgeText.setColor(GREEN);
            badgeText.setTextSize(11f*density);
            badgeText.setTypeface(Typeface.DEFAULT_BOLD);
        }
        void setFrame(Bitmap b){frame=b;invalidate();}
        @Override protected void onDraw(Canvas c){
            int w=getWidth(),h=getHeight();
            if(w<1||h<1)return;
            if(frame!=null&&!frame.isRecycled()){
                float scale=Math.min(w/(float)frame.getWidth(),h/(float)frame.getHeight());
                float dw=frame.getWidth()*scale,dh=frame.getHeight()*scale;
                float left=(w-dw)/2f,top=(h-dh)/2f;
                dst.set(left,top,left+dw,top+dh);
                c.drawBitmap(frame,null,dst,imgPaint);
            }
            // Subtle alignment guides: vertical center line + ball/feet baseline
            c.drawLine(w/2f,h*.08f,w/2f,h*.92f,guidePaint);
            c.drawLine(w*.12f,h*.78f,w*.88f,h*.78f,guidePaint);
            // Small live badge
            float pad=6f*density;
            String label="ALIGNMENT PREVIEW · TAP TO ENLARGE";
            float tw=badgeText.measureText(label);
            c.drawRoundRect(pad,pad,pad*3+tw,pad*3+12f*density,6f*density,6f*density,badgeBg);
            c.drawText(label,pad*2,pad*2+10f*density,badgeText);
        }
    }

    private LinearLayout kpiTile(String label,String value,String sub,boolean accentSub){
        LinearLayout tile=a.line(false);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(12));
        bg.setColor(SURFACE2);
        bg.setStroke(a.dp(1),BORDER);
        tile.setBackground(bg);
        tile.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
        TextView l=a.text(label,10,MUTED);
        l.setLetterSpacing(.08f);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setPadding(0,0,0,a.dp(2));
        tile.addView(l);
        TextView v=a.text(value,19,INK);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0,0,0,a.dp(2));
        tile.addView(v);
        if(sub!=null&&!sub.isEmpty()){
            TextView s=a.text(sub,11,accentSub?GREEN:MUTED);
            s.setMaxLines(1);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(0,0,0,0);
            tile.addView(s);
        }
        return tile;
    }

    private void renderTelemetryGrid(LinearLayout card,CoachPhysics.BlockSummary s,int count,int target){
        String speedVal=Double.isFinite(s.medSpeed)?String.format(Locale.US,"%.1f mph",s.medSpeed):"—";
        String speedSub=Double.isFinite(s.bestSpeed)&&count>1?String.format(Locale.US,"Best %.1f mph",s.bestSpeed):count==0?"Waiting for shot":"1 shot recorded";
        String carryVal=Double.isFinite(s.medCarry)?String.format(Locale.US,"%.0f yd",s.medCarry):"—";
        String carrySub=Double.isFinite(s.medOffline)?TrainingMath.side(s.medOffline)+(Math.abs(s.medOffline)<=15?" · Fairway":"")
            :(s.videoCount>0?s.videoCount+" video"+(s.videoCount==1?"":"s"):"No launch data");
        String spinVal=Double.isFinite(s.medSpin)?Math.round(s.medSpin)+" rpm":"—";
        String spinSub=(Double.isFinite(s.medVla)?String.format(Locale.US,"Launch %.1f°",s.medVla):"Launch —")
            +(Double.isFinite(s.medAxis)?String.format(Locale.US," · %.0f°",s.medAxis):"");

        LinearLayout row1=a.line(true);
        a.add(row1,kpiTile("BALL SPEED",speedVal,speedSub,Double.isFinite(s.medSpeed)),1,-2);
        a.add(row1,kpiTile("CARRY / OFFLINE",carryVal,carrySub,Double.isFinite(s.medOffline)&&Math.abs(s.medOffline)<=15),1,-2);
        card.addView(row1);

        LinearLayout row2=a.line(true);
        a.add(row2,kpiTile("TOTAL SPIN",spinVal,spinSub,false),1,-2);

        // Tile 4: Block progress bar
        LinearLayout progTile=kpiTile("BLOCK PROGRESS",count+" / "+target,null,false);
        ProgressBar pb=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        pb.setMax(Math.max(1,target));
        pb.setProgress(Math.min(count,target));
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff263d33));
        LinearLayout.LayoutParams pbp=new LinearLayout.LayoutParams(-1,a.dp(6));
        pbp.setMargins(0,a.dp(4),0,0);
        progTile.addView(pb,pbp);
        a.add(row2,progTile,1,-2);
        card.addView(row2);
    }

    private void promptStartSession(){
        if(a.squareConnected()){startSessionDialog();return;}
        new AlertDialog.Builder(a).setTitle("Launch monitor not connected")
            .setMessage("Your Square launch monitor isn’t connected. Connect it once in Settings → Connectivity to auto-record shots, or continue with camera video only.")
            .setPositiveButton("Open Connectivity",(d,i)->a.openConnectivity())
            .setNeutralButton("Continue video-only",(d,i)->startSessionDialog())
            .setNegativeButton("Cancel",null).show();
    }

    private void renderHardwareStatus(LinearLayout parent){
        stopPreview();
        boolean camAvail=a.cameraAvailable();
        boolean camOn=a.cameraRunning();
        boolean sqOn=a.squareConnected();
        LinearLayout box=hub.panel();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(14));
        bg.setColor(SURFACE);
        bg.setStroke(a.dp(1),camOn?0xff2e6b4f:BORDER);
        box.setBackground(bg);

        // Compact camera & alignment bar (Square lives in Settings → Connectivity)
        LinearLayout top=a.line(true);
        top.setGravity(Gravity.CENTER_VERTICAL);
        String camPill=!camAvail?"No camera on device":camOn?"● Video "+a.cameraLensLabel():"○ Camera off";
        TextView statusLine=a.text(camPill,13,camOn?GREEN:MUTED);
        statusLine.setTypeface(Typeface.DEFAULT_BOLD);
        statusLine.setMaxLines(1);
        statusLine.setEllipsize(TextUtils.TruncateAt.END);
        a.add(top,statusLine,1,-2);
        if(camAvail&&!camOn&&!hardwareExpanded){
            Button startCam=a.button("Start camera",BADGE_BG,()->{hardwareExpanded=true;a.toggleCamera();});
            startCam.setTextSize(12);
            top.addView(startCam,a.dp(106),a.dp(32));
        }else if(camAvail){
            TextView toggle=a.text(hardwareExpanded?"Hide ▴":"Alignment ▾",12,GREEN);
            toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setPadding(a.dp(8),a.dp(4),a.dp(2),a.dp(4));
            top.addView(toggle);
        }
        top.setOnClickListener(v->{if(camAvail){hardwareExpanded=!hardwareExpanded;render();}});
        box.addView(top);

        // Subtle notification link if Square LM isn't connected yet
        if(!sqOn){
            TextView lmNote=a.text("⚠ Launch monitor off  ·  Connect in Settings → Connectivity ›",12,WARN);
            lmNote.setOnClickListener(v->a.openConnectivity());
            box.addView(lmNote);
        }

        if(!hardwareExpanded){
            a.add(parent,box,0,-2);
            return;
        }

        // Expanded camera alignment viewport & lens picker
        if(!camOn){
            box.addView(a.text("Start the camera to frame your swing and capture 6-frame stills for video analysis.",13,MUTED));
            a.pair(box,
                a.button("Start camera",GREEN,a::toggleCamera),
                a.button(a.cameraLensLabel()+"  ▾",SURFACE2,a::chooseCameraFromCoach));
        }else{
            box.addView(a.text("● Video ON  ·  "+a.cameraStatusText(),12,MUTED));
            AlignmentPreview preview=new AlignmentPreview(a);
            preview.setContentDescription("Live camera alignment preview. Tap to open full viewfinder.");
            preview.setOnClickListener(v->hub.practice());
            a.add(box,preview,0,188);
            startPreview(preview);
            a.pair(box,
                a.button(a.cameraLensLabel()+"  ▾",SURFACE2,a::chooseCameraFromCoach),
                a.button("Stop camera",PAPER,a::toggleCamera));
            if(a.cameraReady()&&!sqOn){
                a.add(box,a.button("Save swing clip",GREEN,a::saveManualClip),0,44);
            }
        }
        a.add(parent,box,0,-2);
    }

    private void renderActiveSession(){
        renderHardwareStatus(feed);
        LinearLayout card=hub.panel();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(16));
        bg.setColor(SURFACE);
        bg.setStroke(a.dp(1),sessionActive?0xff2e6b4f:BORDER);
        card.setBackground(bg);
        if(!sessionActive){
            card.addView(hub.caption("ACTIVE COACH SESSION   ·   VOICE + VIDEO + DATA"));
            card.addView(a.text("Hit a 5 or 10 shot block, speak how it felt hands-free, get video + launch monitor feedback, and ask follow-up questions.",14,MUTED));
            a.add(card,a.button("Start active session",GREEN,this::promptStartSession),0,52);
            if(reviews.length()>0){
                JSONObject latest=reviews.optJSONObject(0);
                if(latest!=null){
                    TextView recentLink=a.text("Last note: "+latest.optString("focus","Coaching note")+" ("+shortDate(latest)+")  →  History",13,GREEN);
                    recentLink.setPadding(0,a.dp(6),0,a.dp(2));
                    recentLink.setOnClickListener(v->{
                        expandedReviews.add(latest.optString("id"));
                        subTab=1;
                        render();
                    });
                    card.addView(recentLink);
                }
            }
            a.add(feed,card,0,-2);
            return;
        }
        List<CoachPhysics.Shot> shots=a.phone.sessionShots(
            hub.owner,sessionUseRecent?0L:sessionBlockStart,sessionClub,sessionTarget);
        CoachPhysics.BlockSummary summary=CoachPhysics.summarize(shots,priorBlockSummary,sessionFeel);
        String clubLabel=clubDisplay(sessionClub);

        // Compact session header with inline club picker
        LinearLayout top=a.line(true);
        top.setGravity(Gravity.CENTER_VERTICAL);
        a.add(top,hub.caption("SESSION #"+sessionNumber+" · BLOCK "+sessionBlock+"  ·  "+shots.size()+" / "+sessionTarget+" SHOTS"),1,-2);
        Button clubPill=a.button(clubLabel+" ▾",SURFACE2,this::pickSessionClub);
        top.addView(clubPill,a.dp(98),a.dp(34));
        card.addView(top);

        if(shots.isEmpty()&&!"ALL".equals(sessionClub)){
            List<CoachPhysics.Shot> anyClub=a.phone.sessionShots(
                hub.owner,sessionUseRecent?0L:sessionBlockStart,"ALL",sessionTarget);
            if(!anyClub.isEmpty()){
                String latestClub=anyClub.get(anyClub.size()-1).club;
                card.addView(a.text("0 "+clubLabel+" shots yet — "+anyClub.size()+" recent shot"+(anyClub.size()==1?"":"s")+" with "+clubDisplay(latestClub)+".",13,WARN));
                a.add(card,a.button("Switch club to "+clubDisplay(latestClub),GREEN,()->{
                    int idx=clubIndexForCode(latestClub);
                    if(idx>=0)a.setClub(idx);
                    sessionClub=latestClub;
                    render();
                }),0,42);
            }
        }

        // Collapsible Current Focus banner with direct follow-up & popup replay
        if(!sessionCue.isEmpty()){
            LinearLayout cueCard=a.line(false);
            android.graphics.drawable.GradientDrawable cBg=new android.graphics.drawable.GradientDrawable();
            cBg.setCornerRadius(a.dp(12));
            cBg.setColor(SURFACE2);
            cBg.setStroke(a.dp(1),0xff347555);
            cueCard.setBackground(cBg);
            cueCard.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));

            LinearLayout cueHead=a.line(true);
            cueHead.setGravity(Gravity.CENTER_VERTICAL);
            a.add(cueHead,hub.caption("CURRENT FOCUS"),1,-2);
            TextView cueToggle=a.text(cueExpanded?"Collapse ▴":"Expand ▾",12,GREEN);
            cueToggle.setTypeface(Typeface.DEFAULT_BOLD);
            cueHead.addView(cueToggle);
            cueHead.setOnClickListener(v->{cueExpanded=!cueExpanded;render();});
            cueCard.addView(cueHead);

            TextView cueText=a.text(cleanText(sessionCue),14,INK);
            cueText.setLineSpacing(a.dp(2),1);
            if(!cueExpanded){
                cueText.setMaxLines(3);
                cueText.setEllipsize(TextUtils.TruncateAt.END);
            }
            cueText.setOnClickListener(v->{cueExpanded=!cueExpanded;render();});
            cueCard.addView(cueText);

            JSONObject linkedReview=findReview(lastSessionReviewId);
            int qaCount=linkedReview!=null&&linkedReview.optJSONArray("thread")!=null
                ?linkedReview.optJSONArray("thread").length()/2:0;
            JSONArray linkedClips=linkedReview==null?null:linkedReview.optJSONArray("clips");
            JSONObject linkedClip=(linkedClips!=null&&linkedClips.length()>0)?hub.byId(linkedClips.optString(0)):null;
            if(!lastSessionReviewId.isEmpty()){
                LinearLayout cueActions=a.line(true);
                cueActions.setPadding(0,a.dp(6),0,0);
                String askLabel=qaCount>0?"💬 Follow-up ("+qaCount+")":"💬 Follow-up";
                a.add(cueActions,a.button(askLabel,BADGE_BG,()->openFollowUpById(lastSessionReviewId,"Session #"+sessionNumber+" · Block "+Math.max(1,sessionBlock-1))),1,38);
                if(linkedClip!=null){
                    View gap=new View(a);
                    cueActions.addView(gap,a.dp(6),1);
                    Button pop=a.button("▶ Replay",SURFACE,()->hub.playPopup(linkedClip));
                    cueActions.addView(pop,a.dp(92),a.dp(38));
                }else if(qaCount>0){
                    View gap=new View(a);
                    cueActions.addView(gap,a.dp(6),1);
                    Button viewThread=a.button("Read Q&A",SURFACE,()->{
                        expandedReviews.add(lastSessionReviewId);
                        subTab=1;
                        render();
                    });
                    cueActions.addView(viewThread,a.dp(92),a.dp(38));
                }
                cueCard.addView(cueActions);
            }
            a.add(card,cueCard,0,-2);
        }

        // 4-Tile Telemetry Metric Grid
        renderTelemetryGrid(card,summary,shots.size(),sessionTarget);
        if(!summary.flags.isEmpty()){
            StringBuilder flagText=new StringBuilder();
            for(String f:summary.flags)flagText.append("• ").append(f).append('\n');
            card.addView(a.text(flagText.toString().trim(),12,WARN));
        }

        // Compact feel line with inline Edit/Clear
        LinearLayout feelRow=a.line(true);
        feelRow.setGravity(Gravity.CENTER_VERTICAL);
        String feelDisplay=sessionFeel.isEmpty()
            ?"Feel: tap mic after hitting your block"
            :"Feel: \""+sessionFeel+"\"";
        TextView feelTv=a.text(feelDisplay,13,sessionFeel.isEmpty()?MUTED:INK);
        feelTv.setOnClickListener(v->editFeelDialog());
        a.add(feelRow,feelTv,1,-2);
        Button editBtn=a.button(sessionFeel.isEmpty()?"Type":"Edit",SURFACE2,this::editFeelDialog);
        feelRow.addView(editBtn,a.dp(60),a.dp(32));
        if(!sessionFeel.isEmpty()){
            View gap=new View(a);
            feelRow.addView(gap,a.dp(4),1);
            Button clrBtn=a.button("×",PAPER,()->{sessionFeel="";render();});
            feelRow.addView(clrBtn,a.dp(32),a.dp(32));
        }
        card.addView(feelRow);

        // Two big glove-friendly primary actions
        Button mic=a.button("🎤  Speak how it felt",GREEN,()->a.listenForSpeech(
            "How did those "+Math.max(1,shots.size())+" shots feel?",sessionFeel,spoken->{
                sessionFeel=spoken;
                render();
            }));
        mic.setTextSize(15);
        a.add(card,mic,0,50);

        String analyseLabel=sessionBusy?"Analysing block…":
            shots.size()>=sessionTarget?"Analyse "+shots.size()+"-shot block with AI":"Analyse "+shots.size()+" shot"+(shots.size()==1?"":"s")+" with AI";
        Button send=a.button(analyseLabel,INK,()->confirmSessionAnalysis(shots,summary));
        send.setEnabled(!sessionBusy&&!shots.isEmpty());
        send.setAlpha(send.isEnabled()?1f:.45f);
        a.add(card,send,0,48);

        // Single clean secondary row: Next block | End session
        a.pair(card,
            a.button("Next block (#"+(sessionBlock+1)+")",SURFACE2,()->{
                if(!shots.isEmpty())priorBlockSummary=summary;
                sessionBlock++;
                sessionBlockStart=System.currentTimeMillis();
                sessionUseRecent=false;
                sessionFeel="";
                render();
            }),
            a.button("End session",PAPER,()->{
                sessionActive=false;sessionBusy=false;sessionFeel="";sessionCue="";lastSessionReviewId="";priorBlockSummary=null;
                render();
            }));
        a.add(feed,card,0,-2);
    }

    private void openFollowUpDialog(JSONObject review){
        if(review==null)return;
        String id=review.optString("id");
        String title=review.optString("focus","Coaching note");
        String club=review.optString("club","");
        openFollowUpById(id,club.isEmpty()?title:title+" · "+club);
    }

    private void openFollowUpById(String reviewId,String subtitle){
        if(reviewId==null||reviewId.isEmpty()){hub.note("Save an AI review first.");return;}
        if(!a.phone.coach.connected()){
            new AlertDialog.Builder(a).setTitle("Connect AI coach")
                .setMessage("Connect Google Gemini or ChatGPT to ask follow-up questions.")
                .setPositiveButton("Connect Gemini",(d,i)->a.geminiOptions())
                .setNeutralButton("ChatGPT",(d,i)->a.accountOptions())
                .setNegativeButton("Cancel",null).show();
            return;
        }
        LinearLayout form=hub.panel();
        form.addView(a.text("Replying to: "+subtitle,13,MUTED));
        EditText input=new EditText(a);
        input.setHint("e.g. What did you mean by lead with the bottom hand?");
        input.setMinLines(2);
        input.setGravity(Gravity.TOP|Gravity.START);
        Button speak=a.button("🎤  Speak your question",GREEN,()->a.listenForSpeech(
            "Ask your coach a follow-up question",input.getText().toString().trim(),spoken->{
                input.setText(spoken);
                input.setSelection(spoken.length());
            }));
        a.add(form,speak,0,46);
        form.addView(input);

        int who=hub.owner;
        new AlertDialog.Builder(a).setTitle("Ask coach a follow-up").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Send question",(d,i)->{
                String q=input.getText().toString().trim();
                if(q.isEmpty()){hub.note("Speak or type a question first.");return;}
                AlertDialog wait=new AlertDialog.Builder(a).setTitle("Asking coach…")
                    .setMessage("Sending your follow-up question to "+a.phone.coach.providerName()+".")
                    .setNegativeButton("Hide",null).show();
                try{
                    a.phone.coach.followUp(who,reviewId,q,(reply,err)->hub.main.post(()->{
                        if(a.isDestroyed())return;
                        if(wait.isShowing())wait.dismiss();
                        if(err!=null){
                            new AlertDialog.Builder(a).setTitle("Follow-up failed")
                                .setMessage(err).setPositiveButton("OK",null).show();
                            return;
                        }
                        expandedReviews.add(reviewId);
                        fetch();
                        String cleaned=cleanText(reply);
                        ScrollView sv=new ScrollView(a);
                        TextView tv=a.text(cleaned,15,INK);
                        tv.setPadding(a.dp(20),a.dp(12),a.dp(20),a.dp(8));
                        tv.setLineSpacing(a.dp(3),1);
                        tv.setTextIsSelectable(true);
                        sv.addView(tv);
                        new AlertDialog.Builder(a).setTitle("Coach replied").setView(sv)
                            .setNeutralButton("Ask another",(d2,i2)->openFollowUpById(reviewId,subtitle))
                            .setPositiveButton("Got it",null).show();
                    }));
                }catch(Exception e){
                    if(wait.isShowing())wait.dismiss();
                    hub.note(ReviewHub.problem(e));
                }
            }).show();
    }

    private String clubDisplay(String code){
        if("ALL".equals(code))return "All clubs";
        int idx=clubIndexForCode(code);
        return idx>=0?a.clubs[idx]:code;
    }
    private int clubIndexForCode(String code){
        for(int i=0;i<Square.CLUBS.length;i++)if(Square.CLUBS[i].equalsIgnoreCase(code))return i;
        for(int i=0;i<a.clubs.length;i++)if(a.clubs[i].equalsIgnoreCase(code))return i;
        return -1;
    }
    private void pickSessionClub(){
        String[] clubOptions=new String[a.clubs.length+1];
        System.arraycopy(a.clubs,0,clubOptions,0,a.clubs.length);
        clubOptions[a.clubs.length]="All clubs";
        int cur="ALL".equals(sessionClub)?a.clubs.length:Math.max(0,clubIndexForCode(sessionClub));
        a.choose("Club for session & Square",clubOptions,cur,i->{
            if(i==a.clubs.length){
                sessionClub="ALL";
            }else{
                a.setClub(i);
                sessionClub=Square.CLUBS[i];
            }
            render();
        });
    }

    private void startSessionDialog(){
        LinearLayout form=hub.panel();
        form.addView(a.text("Choose the club you are hitting — this updates Practice, Square, and video tagging together so everything stays in sync.",14,MUTED));

        String[] clubOptions=new String[a.clubs.length+1];
        System.arraycopy(a.clubs,0,clubOptions,0,a.clubs.length);
        clubOptions[a.clubs.length]="All clubs (mixed)";
        int[] clubChoice={a.club()};
        Button clubBtn=a.button("Club  ·  "+clubOptions[clubChoice[0]]+"  ▾",GREEN,()->{});
        clubBtn.setOnClickListener(v->a.choose("Pick club to practice",clubOptions,clubChoice[0],i->{
            clubChoice[0]=i;clubBtn.setText("Club  ·  "+clubOptions[i]+"  ▾");
        }));
        a.add(form,clubBtn,0,50);

        int[] blockSizes={10,5};
        String[] blockLabels={"10 shots per block","5 shots per block"};
        int[] sizeChoice={0};
        Button sizeBtn=a.button(blockLabels[0]+"  ▾",Color.WHITE,()->{});
        sizeBtn.setOnClickListener(v->a.choose("Block size",blockLabels,sizeChoice[0],i->{
            sizeChoice[0]=i;sizeBtn.setText(blockLabels[i]+"  ▾");
        }));
        a.add(form,sizeBtn,0,48);

        String savedSport=a.phone.aiPrefs.getString("sport_"+hub.owner,"None");
        int[] sportChoice={0};
        for(int i=0;i<CoachPhysics.SPORTS.length;i++)if(CoachPhysics.SPORTS[i].equals(savedSport))sportChoice[0]=i;
        Button sportBtn=a.button("Sport background  ·  "+CoachPhysics.SPORTS[sportChoice[0]]+"  ▾",Color.WHITE,()->{});
        sportBtn.setOnClickListener(v->a.choose("Rotational sport background",CoachPhysics.SPORTS,sportChoice[0],i->{
            sportChoice[0]=i;sportBtn.setText("Sport background  ·  "+CoachPhysics.SPORTS[i]+"  ▾");
        }));
        a.add(form,sportBtn,0,48);
        form.addView(a.text("Optional: helps the AI coach translate swing feels (e.g. opposite-field baseball swing).",12,MUTED));

        CheckBox useRecent=new CheckBox(a);
        useRecent.setText("Include latest shots already hit today");
        useRecent.setTextColor(INK);
        useRecent.setChecked(true);
        form.addView(useRecent);

        new AlertDialog.Builder(a).setTitle("Start Active Coach Session").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).setPositiveButton("Start",(d,i)->{
                sessionTarget=blockSizes[sizeChoice[0]];
                if(clubChoice[0]==a.clubs.length){
                    sessionClub="ALL";
                }else{
                    a.setClub(clubChoice[0]);
                    sessionClub=Square.CLUBS[clubChoice[0]];
                }
                sessionSport=CoachPhysics.SPORTS[sportChoice[0]];
                a.phone.aiPrefs.edit().putString("sport_"+hub.owner,sessionSport).apply();
                sessionUseRecent=useRecent.isChecked();
                sessionNumber=a.phone.nextSessionNumber(hub.owner);
                sessionBlock=1;
                sessionBlockStart=System.currentTimeMillis();
                sessionFeel="";
                sessionCue="";
                lastSessionReviewId="";
                cueExpanded=false;
                priorBlockSummary=null;
                sessionActive=true;
                sessionBusy=false;
                render();
            }).show();
    }

    private void editFeelDialog(){
        LinearLayout v=hub.panel();
        EditText input=new EditText(a);
        input.setHint("e.g. felt like a heel strike, kept shoulders quiet");
        input.setText(sessionFeel);
        v.addView(input);
        new AlertDialog.Builder(a).setTitle("How did those shots feel?").setView(v)
            .setNegativeButton("Cancel",null)
            .setNeutralButton("🎤 Speak",(d,i)->a.listenForSpeech("How did those shots feel?",input.getText().toString().trim(),spoken->{
                sessionFeel=spoken;
                render();
            }))
            .setPositiveButton("Save",(d,i)->{
                sessionFeel=input.getText().toString().trim();
                render();
            }).show();
    }

    private void shareToExternalApp(List<CoachPhysics.Shot> shots,CoachPhysics.BlockSummary summary){
        String hand=a.left()?"LH":"RH";
        String text=CoachPhysics.systemPrompt(false,"",hand)+"\n\n"+
            CoachPhysics.buildSessionInput(sessionBlock,summary,priorBlockSummary,shots,sessionFeel,sessionSport,sessionCue);
        android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(android.content.Intent.EXTRA_SUBJECT,"Rangebook Coaching Block #"+sessionBlock);
        share.putExtra(android.content.Intent.EXTRA_TEXT,text);
        try{a.startActivity(android.content.Intent.createChooser(share,"Send to Gemini or another AI app"));}
        catch(Exception e){hub.note("No compatible app found to share.");}
    }

    private void confirmSessionAnalysis(List<CoachPhysics.Shot> shots,CoachPhysics.BlockSummary summary){
        PhoneCoach phoneCoach=a.phone.coach;
        LinearLayout form=hub.panel();
        form.addView(hub.caption("SESSION #"+sessionNumber+"  ·  BLOCK "+sessionBlock));
        form.addView(a.text(phoneCoach.connected()
            ?phoneCoach.providerName()+"   ·   "+phoneCoach.activeModel()
            :"No API key connected — you can still share this block directly to the Gemini app ($0).",14,INK));
        form.addView(a.text(CoachPhysics.describeBlock(summary),14,INK));
        if(!summary.flags.isEmpty()){
            StringBuilder fb=new StringBuilder("Physics checks:\n");
            for(String f:summary.flags)fb.append("• ").append(f).append('\n');
            form.addView(a.text(fb.toString().trim(),13,0xff7a3418));
        }
        CheckBox attachVideo=new CheckBox(a);
        attachVideo.setText("Include 6-frame swing video stills (latest clip in block)");
        attachVideo.setTextColor(INK);
        attachVideo.setChecked(summary.videoCount>0);
        if(summary.videoCount>0)form.addView(attachVideo);
        else form.addView(a.text("No video clips in this block — turn on the camera above to include swing stills.",13,MUTED));
        if(!sessionFeel.isEmpty())form.addView(a.text("Your feel:\n\""+sessionFeel+"\"",14,INK));
        if(!"None".equals(sessionSport))form.addView(a.text("Sport background: "+sessionSport,13,MUTED));
        int who=hub.owner;
        AlertDialog.Builder builder=new AlertDialog.Builder(a)
            .setTitle("Analyse Session #"+sessionNumber+" · Block "+sessionBlock)
            .setView(hub.scroll(form))
            .setNegativeButton("Cancel",null)
            .setNeutralButton("Share to Gemini app",(d,i)->shareToExternalApp(shots,summary));
        if(phoneCoach.connected()){
            builder.setPositiveButton("Send to "+phoneCoach.providerName(),(d,i)->{
                if(who!=hub.owner)return;
                try{
                    sessionBusy=true;
                    render();
                    boolean useVideo=summary.videoCount>0&&attachVideo.isChecked();
                    final String[] jobRef=new String[1];
                    String job=phoneCoach.analyseSessionBlock(who,sessionNumber,sessionBlock,summary,priorBlockSummary,
                        shots,sessionFeel,sessionSport,sessionCue,useVideo,(reply,err)->hub.main.post(()->{
                            if(a.isDestroyed())return;
                            sessionBusy=false;
                            if(err!=null){
                                hub.note(err);
                                render();
                                fetch();
                                return;
                            }
                            if(reply!=null&&!reply.isEmpty()){
                                sessionCue=reply;
                                lastSessionReviewId=jobRef[0]==null?"":jobRef[0];
                                cueExpanded=false;
                                priorBlockSummary=summary;
                                sessionBlock++;
                                sessionBlockStart=System.currentTimeMillis();
                                sessionUseRecent=false;
                                sessionFeel="";
                                hub.note("Block coaching ready!");
                            }
                            render();
                            fetch();
                        }));
                    jobRef[0]=job;
                    watching.add(job);
                    schedule();
                }catch(Exception e){
                    sessionBusy=false;
                    hub.note(ReviewHub.problem(e));
                    render();
                }
            });
        }else{
            builder.setPositiveButton("Connect Gemini",(d,i)->a.geminiOptions());
        }
        builder.show();
    }
}
