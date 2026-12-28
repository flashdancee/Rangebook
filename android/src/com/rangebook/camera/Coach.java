package com.rangebook.camera;

import android.app.AlertDialog;
import android.graphics.*;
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
    // Active Coach Session state (multi-block coaching with voice-to-text feel)
    private boolean sessionActive,sessionBusy;
    private int sessionBlock=1,sessionTarget=10;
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
        sessionActive=false;sessionBusy=false;sessionFeel="";sessionCue="";priorBlockSummary=null;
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
    void render(){
        if(!hub.historyVisible()||feed==null)return;
        int y=scroll.getScrollY();
        feed.removeAllViews();
        LinearLayout header=a.line(true);
        a.add(header,hub.title("Your coach",23),1,-2);
        header.addView(a.button("Refresh",Color.WHITE,()->{hub.refresh();fetch();}),a.dp(84),a.dp(46));
        feed.addView(header);
        feed.addView(hub.caption(hub.golfer+"   ·   "+reviews.length()+(reviews.length()==1?" REVIEW":" REVIEWS")));
        if(!error.isEmpty())feed.addView(a.text(error,14,INK));
        else if(!loaded)feed.addView(a.text("Loading history…",14,MUTED));
        {
            renderActiveSession();
            if(!advice.isEmpty()){
                LinearLayout card=hub.panel();
                android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
                bg.setCornerRadius(a.dp(14));bg.setColor(0xffe8efda);card.setBackground(bg);
                card.addView(hub.caption("SHOT FEEDBACK   ·   ON THIS PHONE"));
                card.addView(a.text(advice,16,INK));a.add(feed,card,0,-2);
            }
            PhoneCoach phoneCoach=a.phone.coach;
            GeminiAccount gem=a.phone.gemini;
            PlanAccount account=a.phone.account;
            feed.addView(hub.title("AI coach providers",20));
            feed.addView(a.text(phoneCoach.connected()
                ?"Active: "+phoneCoach.providerName()+"   ·   "+phoneCoach.activeModel()
                :"Connect Google Gemini or ChatGPT for active voice sessions and 6-frame swing reviews.",14,MUTED));
            Button gemBtn=a.button(gem.ready()?"Gemini settings":"Connect Gemini",
                gem.ready()&&phoneCoach.useGemini()?INK:GREEN,a::geminiOptions);
            Button gptBtn=a.button(account.ready()?"ChatGPT settings":account.active()?"Signing in…":"Connect ChatGPT",
                account.ready()&&!phoneCoach.useGemini()?INK:Color.WHITE,a::accountOptions);
            a.pair(feed,gemBtn,gptBtn);
            if(account.ready())a.add(feed,a.button("Manage ChatGPT usage",PAPER,()->new PlanMenu(a,()->{}).manage()),0,42);
        }
        snapshot();
        if(loaded)feed.addView(a.text("Open a replay to preview six frames per swing, or start an Active Coach Session above.",14,MUTED));
        for(int i=0;i<jobs.length();i++){
            JSONObject job=jobs.optJSONObject(i);
            boolean failed="failed".equals(job.optString("status"));
            feed.addView(hub.title(job.optString("focus","Review")+"   ·   "+job.optString("status"),18));
            feed.addView(a.text(failed?job.optString("error","Review failed."):
                "Keep practising. Your result will appear here.",14,MUTED));
        }
        for(int i=0;i<reviews.length();i++){
            JSONObject review=reviews.optJSONObject(i);
            View rule=new View(a);
            rule.setBackgroundColor(0xffccd6bf);
            a.add(feed,rule,0,1);
            feed.addView(hub.title(review.optString("focus"),21));
            feed.addView(a.text(label(review),13,MUTED));
            feed.addView(a.text(review.optString("provider")+"   ·   "+review.optString("model"),12,MUTED));
            TextView result=a.text(cleanText(review.optString("review")),16,INK);
            result.setLineSpacing(a.dp(3),1);
            result.setTextIsSelectable(true);
            feed.addView(result);
            JSONArray ids=review.optJSONArray("clips");
            if(ids==null||ids.length()==0)continue;
            JSONObject first=hub.byId(ids.optString(0));
            JSONObject second=hub.byId(ids.optString(1));
            if(first!=null&&second!=null)a.add(feed,a.button("Replay comparison",Color.WHITE,()->hub.play(first,second)),0,48);
            else if(first!=null){
                a.add(feed,a.button("Replay swing",Color.WHITE,()->hub.play(first)),0,48);
                JSONObject latest=ids.length()==1?hub.latestMatch(first,review):null;
                if(latest!=null){
                    a.add(feed,a.button("Compare with latest swing",INK,()->hub.play(first,latest)),0,48);
                    feed.addView(a.text("A  Reviewed swing     B  "+ReviewHub.date(latest),12,MUTED));
                }
            }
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
        String[] names={"hand","club","view","speed","vla","hla","axis","spin"};
        String[] units={"","",""," m/s ball speed","° launch","° start","° spin axis"," rpm"};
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
            if(options.outWidth<=0||options.outHeight<=0||options.outWidth>2304||options.outHeight>864)throw new JSONException("Unexpected sheet size");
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

    private void renderHardwareStatus(LinearLayout parent){
        stopPreview();
        boolean camAvail=a.cameraAvailable();
        boolean camOn=a.cameraRunning();
        boolean sqOn=a.squareConnected();
        boolean allGood=camOn&&sqOn;
        LinearLayout box=hub.panel();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(12));
        bg.setColor(allGood?0xffe4f3d5:0xfffdf3df);
        bg.setStroke(a.dp(1),allGood?0xff7ea85a:0xffd8b16a);
        box.setBackground(bg);
        box.addView(hub.caption("RECORDING & LAUNCH MONITOR"));

        // Video / Camera status, mini live alignment viewport, and camera selector
        if(!camAvail){
            box.addView(a.text("⚠ No camera available on this phone — launch data only.",13,0xff8a3b14));
        }else if(!camOn){
            box.addView(a.text("⚠ Video camera is OFF — swings won’t record video.",13,0xff8a3b14));
            a.pair(box,
                a.button("Start camera",INK,a::toggleCamera),
                a.button(a.cameraLensLabel()+"  ▾",Color.WHITE,a::chooseCameraFromCoach));
        }else{
            box.addView(a.text("● Video ON  ·  "+a.cameraStatusText(),13,INK));
            AlignmentPreview preview=new AlignmentPreview(a);
            preview.setContentDescription("Live camera alignment preview. Tap to open full viewfinder.");
            preview.setOnClickListener(v->hub.practice());
            a.add(box,preview,0,192);
            startPreview(preview);
            a.pair(box,
                a.button(a.cameraLensLabel()+"  ▾",Color.WHITE,a::chooseCameraFromCoach),
                a.button("Stop camera",Color.WHITE,a::toggleCamera));
            if(a.cameraReady()&&!sqOn){
                a.add(box,a.button("Save swing clip",GREEN,a::saveManualClip),0,46);
            }
        }

        // Square Launch Monitor status & controls
        if(!sqOn){
            box.addView(a.text("⚠ Square monitor not connected — shots won’t auto-record.",13,0xff8a3b14));
            a.add(box,a.button("Connect Square",GREEN,a::toggleSquare),0,44);
        }else{
            box.addView(a.text("● Square  ·  "+a.squareStatusText(),13,INK));
            a.add(box,a.button("Disconnect Square",Color.WHITE,a::toggleSquare),0,42);
        }
        a.add(parent,box,0,-2);
    }

    private void renderActiveSession(){
        renderHardwareStatus(feed);
        LinearLayout card=hub.panel();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(a.dp(14));
        bg.setColor(sessionActive?0xffeaf4dc:0xfff1f4ea);
        bg.setStroke(a.dp(1),sessionActive?0xff7ea85a:0xffd5decc);
        card.setBackground(bg);
        if(!sessionActive){
            card.addView(hub.caption("ACTIVE COACH SESSION   ·   VOICE + VIDEO + DATA"));
            card.addView(a.text("Hit a 5 or 10 shot block (with Square and/or camera video), speak how it felt with voice-to-text, and get one focused coaching cue.",14,INK));
            a.add(card,a.button("Start active session",INK,this::startSessionDialog),0,50);
            a.add(feed,card,0,-2);
            return;
        }
        List<CoachPhysics.Shot> shots=a.phone.sessionShots(
            hub.owner,sessionUseRecent?0L:sessionBlockStart,sessionClub,sessionTarget);
        CoachPhysics.BlockSummary summary=CoachPhysics.summarize(shots,priorBlockSummary,sessionFeel);
        String clubLabel=clubDisplay(sessionClub);
        card.addView(hub.caption("ACTIVE SESSION  ·  BLOCK #"+sessionBlock+"  ·  "+clubLabel+"  ·  "+shots.size()+" / "+sessionTarget+" SHOTS"));
        if(shots.isEmpty()&&!"ALL".equals(sessionClub)){
            List<CoachPhysics.Shot> anyClub=a.phone.sessionShots(
                hub.owner,sessionUseRecent?0L:sessionBlockStart,"ALL",sessionTarget);
            if(!anyClub.isEmpty()){
                String latestClub=anyClub.get(anyClub.size()-1).club;
                card.addView(a.text("0 "+clubLabel+" shots yet — "+anyClub.size()+" recent shot"+(anyClub.size()==1?"":"s")+" with "+clubDisplay(latestClub)+".",13,0xff8a3b14));
                a.add(card,a.button("Switch club to "+clubDisplay(latestClub),GREEN,()->{
                    int idx=clubIndexForCode(latestClub);
                    if(idx>=0)a.setClub(idx);
                    sessionClub=latestClub;
                    render();
                }),0,44);
            }
        }
        if(!sessionCue.isEmpty()){
            TextView cueBox=a.text("Current focus:\n"+cleanText(sessionCue),14,INK);
            cueBox.setBackgroundColor(0xffffffff);
            cueBox.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
            card.addView(cueBox);
        }
        card.addView(a.text(CoachPhysics.describeBlock(summary),14,INK));
        if(!summary.flags.isEmpty()){
            StringBuilder flagText=new StringBuilder();
            for(String f:summary.flags)flagText.append("• ").append(f).append('\n');
            card.addView(a.text(flagText.toString().trim(),13,0xff7a3418));
        }
        String feelDisplay=sessionFeel.isEmpty()
            ?"Spoken feel: (none yet — tap the mic after hitting your block)"
            :"Spoken feel: \""+sessionFeel+"\"";
        card.addView(a.text(feelDisplay,14,sessionFeel.isEmpty()?MUTED:INK));
        Button mic=a.button("🎤  Speak how it felt",GREEN,()->a.listenForSpeech(
            "How did those "+Math.max(1,shots.size())+" shots feel?",sessionFeel,spoken->{
                sessionFeel=spoken;
                render();
            }));
        mic.setTextSize(15);
        a.add(card,mic,0,52);
        LinearLayout feelTools=a.line(true);
        a.add(feelTools,a.button("Type / edit note",Color.WHITE,this::editFeelDialog),1,42);
        if(!sessionFeel.isEmpty()){
            a.add(feelTools,a.button("Clear note",PAPER,()->{sessionFeel="";render();}),1,42);
        }
        card.addView(feelTools);
        String analyseLabel=sessionBusy?"Analysing block…":
            shots.size()>=sessionTarget?"Analyse "+shots.size()+"-shot block with AI":"Analyse "+shots.size()+" shot"+(shots.size()==1?"":"s")+" with AI";
        Button send=a.button(analyseLabel,INK,()->confirmSessionAnalysis(shots,summary));
        send.setEnabled(!sessionBusy&&!shots.isEmpty());
        send.setAlpha(send.isEnabled()?1f:.5f);
        a.add(card,send,0,52);
        LinearLayout sessionActions=a.line(true);
        a.add(sessionActions,a.button("Club: "+clubLabel,Color.WHITE,this::pickSessionClub),1,44);
        a.add(sessionActions,a.button("Next block (#"+(sessionBlock+1)+")",Color.WHITE,()->{
            if(!shots.isEmpty())priorBlockSummary=summary;
            sessionBlock++;
            sessionBlockStart=System.currentTimeMillis();
            sessionUseRecent=false;
            sessionFeel="";
            render();
        }),1,44);
        card.addView(sessionActions);
        a.add(card,a.button("End session",PAPER,()->{
            sessionActive=false;sessionBusy=false;sessionFeel="";sessionCue="";priorBlockSummary=null;
            render();
        }),0,42);
        a.add(feed,card,0,-2);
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
                sessionBlock=1;
                sessionBlockStart=System.currentTimeMillis();
                sessionFeel="";
                sessionCue="";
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
        String text=CoachPhysics.systemPrompt()+"\n\n"+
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
        form.addView(hub.caption("ACTIVE SESSION  ·  BLOCK #"+sessionBlock));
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
            .setTitle("Analyse Block #"+sessionBlock)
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
                    String job=phoneCoach.analyseSessionBlock(who,sessionBlock,summary,priorBlockSummary,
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
