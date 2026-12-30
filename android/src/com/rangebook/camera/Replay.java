package com.rangebook.camera;

import android.graphics.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;
import static com.rangebook.camera.ReviewHub.*;

/** One clock, an impact-relative overlap, and independent video surfaces. */
final class Replay {
    private final ReviewHub hub;
    private final MainActivity a;
    private final JSONObject[] shots;
    private final Player[] tracks;
    private final LinearLayout body,videos,controls;
    private final ScrollView tools;
    private final TextView clock,hint,autoLabel;
    private final SeekBar seek;
    private final Button play,expand;
    private Button speed;
    private final Button impactButton;
    private final StringBuilder clockBuf=new StringBuilder(10);
    private final ReplayMath range=new ReplayMath();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean closed,playing,ready,failed,dragging,full,clockShown;
    private final boolean popup;
    private final Runnable onClose;
    private int position,speedIndex=2,lastWidthDp=-1,lastHeightDp=-1,lastVideoOrientation=-1;
    private boolean lastFull;
    private long correction;
    private boolean automatic;
    private int autoLead,autoEnd;
    private final Runnable returnToCamera=this::returnAfterReplay;
    private void returnAfterReplay(){if(!closed&&automatic)hub.returnFromAuto(this);}
    boolean isAutomatic(){return automatic;}
    void takeOver(){
        if(!automatic)return;
        automatic=false;
        autoLabel.setVisibility(View.GONE);
        handler.removeCallbacks(returnToCamera);
    }
    void autoPlay(int lead){
        automatic=true;
        autoLabel.setVisibility(View.VISIBLE);
        autoLead=lead;
        handler.postDelayed(returnToCamera,12000);
        if(ready)startAuto();
    }
    private void startAuto(){
        if(!automatic||closed||failed)return;
        int hit=tracks[0].hit;
        int centre=hit>=0?hit:Math.max(0,autoLead-1200);
        autoEnd=Math.min(range.end,centre+1650);
        jump(centre-(hit>=0?2000:3000));
        handler.removeCallbacks(returnToCamera);
        handler.postDelayed(returnToCamera,14000);
        toggle();
    }
    private static final String[] RATES={"⅛×","¼×","½×","1×"};
    private static final float[] SPEEDS={.125f,.25f,.5f,1f};

    Replay(ReviewHub hub,LinearLayout parent,JSONObject[] shots,long revision){
        this(hub,parent,shots,revision,null);
    }
    Replay(ReviewHub hub,LinearLayout parent,JSONObject[] shots,long revision,Runnable onClose){
        this.hub=hub;
        this.a=hub.a;
        this.shots=shots;
        this.popup=onClose!=null;
        this.onClose=onClose;
        tracks=new Player[shots.length];
        LinearLayout header=a.line(true);
        header.setPadding(a.dp(6),0,a.dp(6),0);
        Button back=a.button(popup?"✕ Close":"‹ Back",PAPER,popup?onClose:hub::back);
        header.addView(back,a.dp(popup?82:66),a.dp(44));
        TextView title=hub.title(shots.length==1?shots[0].optString("club"):"Compare",18);
        title.setSingleLine();
        a.add(header,title,1,-2);
        if(shots.length==1){
            boolean[] isFav={shots[0].optBoolean("pinned")};
            Button fav=a.button(isFav[0]?"★":"☆",SURFACE2,()->{});
            fav.setTextSize(18);
            Runnable paintFav=()->{
                fav.setText(isFav[0]?"★":"☆");
                fav.setTextColor(isFav[0]?AMBER:MUTED);
                android.graphics.drawable.GradientDrawable fBg=new android.graphics.drawable.GradientDrawable();
                fBg.setCornerRadius(a.dp(11));
                fBg.setColor(isFav[0]?0xff2a2515:SURFACE2);
                fBg.setStroke(a.dp(1),isFav[0]?0xff7a6226:BORDER);
                fav.setBackground(fBg);
            };
            paintFav.run();
            fav.setOnClickListener(v->hub.toggleFavorite(shots[0],pinned->{
                isFav[0]=pinned;
                paintFav.run();
            }));
            LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(a.dp(40),a.dp(42));
            fp.setMargins(0,0,a.dp(4),0);
            header.addView(fav,fp);
        }
        expand=a.button("Expand",PAPER,()->{if(popup)expanded(!full);else hub.expand(!full);});
        header.addView(expand,a.dp(72),a.dp(44));
        if(shots.length==1)header.addView(hub.more(shots[0],revision),a.dp(40),a.dp(44));
        parent.addView(header,-1,a.dp(48));
        body=a.line(false);
        parent.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        videos=a.line(true);
        videos.setBackgroundColor(0xff060e0b);
        body.addView(videos);
        for(int i=0;i<shots.length;i++){
            Player track=new Player(i);
            tracks[i]=track;
            videos.addView(track.stage,new LinearLayout.LayoutParams(0,-1,1));
        }
        autoLabel=a.text("Auto replay   ·   Tap to stay",12,GREEN);
        autoLabel.setBackgroundColor(0xd00b1914);
        autoLabel.setGravity(Gravity.CENTER);
        autoLabel.setVisibility(View.GONE);
        tracks[0].stage.addView(autoLabel,new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
        controls=hub.panel();
        tools=hub.scroll(controls);
        body.addView(tools);
        LinearLayout timeline=a.line(true);
        seek=new SeekBar(a);
        seek.setContentDescription("Playback position");
        seek.setEnabled(false);
        a.add(timeline,seek,1,40);
        clock=a.text("Loading…",13,INK);
        clock.setTypeface(Typeface.MONOSPACE);
        timeline.addView(clock);
        controls.addView(timeline);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar v){pause();dragging=true;}
            public void onProgressChanged(SeekBar v,int p,boolean user){
                if(user&&ready){
                    if(dragging)display(range.start+p);else jump(range.start+p);
                }
            }
            public void onStopTrackingTouch(SeekBar v){dragging=false;jump(range.start+v.getProgress());}
        });
        LinearLayout transport=a.line(true);
        play=a.button("Play",INK,this::toggle);
        speed=a.button(RATES[speedIndex],Color.WHITE,()->a.choose("Replay speed",RATES,speedIndex,i->{
            boolean resume=playing;
            pause();speedIndex=i;speed.setText(RATES[i]);
            if(resume)toggle();
        }));
        speed.setContentDescription("Replay speed");
        for(Button b:new Button[]{play,step(-1),step(1),speed})a.add(transport,b,1,44);
        controls.addView(transport);
        impactButton=a.button("Jump to impact",PAPER,()->jump(tracks[0].hit));
        impactButton.setVisibility(View.GONE);
        if(tracks.length==1){
            Button mark=a.button("Mark impact here",Color.WHITE,()->mark(tracks[0]));
            a.pair(controls,mark,impactButton);
        }else{
            LinearLayout row=a.line(true);
            for(Player t:tracks)a.add(row,a.button("Mark "+t.letter()+" impact",Color.WHITE,()->mark(t)),1,46);
            controls.addView(row);
            a.add(controls,impactButton,0,44);
        }
        hint=a.text("",12,MUTED);
        controls.addView(hint);
        for(Player t:tracks){
            JSONObject s=shots[t.index];
            LinearLayout label=a.line(true);
            a.add(label,hub.caption((shots.length>1?t.letter()+"   ·   ":"")+s.optString("club")+"  ·  "+s.optString("view")),1,-2);
            if(shots.length==2)label.addView(hub.more(s,revision),a.dp(48),a.dp(48));
            controls.addView(label);
            JSONObject m=s.optJSONObject("monitor");
            if(m!=null){
                LinearLayout ballCard=a.line(false);
                android.graphics.drawable.GradientDrawable bBg=new android.graphics.drawable.GradientDrawable();
                bBg.setCornerRadius(a.dp(12));
                bBg.setColor(SURFACE);
                bBg.setStroke(a.dp(1),BORDER);
                ballCard.setBackground(bBg);
                ballCard.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
                ballCard.addView(hub.caption("BALL FLIGHT  ·  LAUNCH MONITOR"));
                double speedMps=m.optDouble("speed",Double.NaN);
                double vla=m.optDouble("vla",Double.NaN);
                double hla=m.optDouble("hla",0);
                double spin=m.has("spin")?m.optDouble("spin",Double.NaN):Double.NaN;
                double axis=m.has("axis")?m.optDouble("axis",Double.NaN):Double.NaN;
                double[] fl=(Double.isFinite(speedMps)&&Double.isFinite(vla)&&Double.isFinite(spin)&&Double.isFinite(axis))
                    ?TrainingMath.flight(speedMps,vla,hla,spin,axis):null;
                LinearLayout br1=a.line(true);
                metric(br1,"Ball speed",Double.isFinite(speedMps)?fmt(speedMps/.44704)+" mph":"—");
                metric(br1,"Carry",fl!=null?Math.round(fl[0])+" yd":"—");
                metric(br1,"Offline",fl!=null?TrainingMath.side(fl[1]):"—");
                ballCard.addView(br1);
                LinearLayout br2=a.line(true);
                metric(br2,"Launch (VLA)",Double.isFinite(vla)?fmt(vla)+"°":"—");
                String startStr=m.has("hla")?(Math.abs(hla)<0.05?"0.0°":fmt(Math.abs(hla))+"°"+(hla>0?" R":" L")):"—";
                metric(br2,"Start (HLA)",startStr);
                metric(br2,"Total spin",Double.isFinite(spin)?String.format(Locale.US,"%,d rpm",Math.round(spin)):"—");
                ballCard.addView(br2);
                if(m.has("back")||m.has("side")||m.has("axis")){
                    LinearLayout br3=a.line(true);
                    metric(br3,"Backspin",m.has("back")?String.format(Locale.US,"%,d rpm",m.optInt("back")):"—");
                    String sideStr="—";
                    if(m.has("side")){
                        int sideVal=m.optInt("side");
                        sideStr=sideVal==0?"0 rpm":String.format(Locale.US,"%,d %s",Math.abs(sideVal),sideVal>0?"R":"L");
                    }
                    metric(br3,"Sidespin",sideStr);
                    metric(br3,"Spin axis",Double.isFinite(axis)?(fmt(Math.abs(axis))+"°"+(Math.abs(axis)<0.05?"":axis>0?" R":" L")):"—");
                    ballCard.addView(br3);
                }
                a.add(controls,ballCard,0,-2);
                if(m.has("path")||m.has("face")||m.has("faceToPath")||m.has("attack")||m.has("loft")||m.has("clubSpeed")||m.has("smash")||m.has("impactH")||m.has("impactV")){
                    String hand=s.optString("hand",a.left()?"LH":"RH");
                    LinearLayout clubCard=a.line(false);
                    android.graphics.drawable.GradientDrawable cBg=new android.graphics.drawable.GradientDrawable();
                    cBg.setCornerRadius(a.dp(12));
                    cBg.setColor(SURFACE);
                    cBg.setStroke(a.dp(1),BORDER);
                    clubCard.setBackground(cBg);
                    clubCard.setPadding(a.dp(10),a.dp(8),a.dp(10),a.dp(8));
                    String csrc=m.optString("clubSpeedSource");
                    boolean hasSticker=m.has("path")||m.has("face")||m.has("attack")||m.has("loft");
                    String cTitle=hasSticker?(csrc.isEmpty()?"CLUB DELIVERY  ·  STICKER DATA":"CLUB DELIVERY  ·  STICKER + CAMERA")
                        :("CLUB DELIVERY  ·  "+(csrc.isEmpty()?"LAUNCH MONITOR":csrc.toUpperCase(Locale.US)));
                    clubCard.addView(hub.caption(cTitle));
                    LinearLayout r1=a.line(true);
                    metric(r1,"Club path",CoachPhysics.formatPath(m.optDouble("path",Double.NaN),hand));
                    double ftp=m.has("faceToPath")?m.optDouble("faceToPath",Double.NaN):
                        (m.has("face")&&m.has("path")?m.optDouble("face")-m.optDouble("path"):Double.NaN);
                    metric(r1,"Face to path",CoachPhysics.formatFace(ftp,hand));
                    metric(r1,"Attack (AoA)",CoachPhysics.formatAoA(m.optDouble("attack",Double.NaN)));
                    clubCard.addView(r1);
                    LinearLayout r2=a.line(true);
                    metric(r2,"Face angle",CoachPhysics.formatFace(m.optDouble("face",Double.NaN),hand));
                    metric(r2,"Dyn. loft",m.has("loft")?fmt(m.optDouble("loft"))+"°":"—");
                    String cs=m.has("clubSpeed")?fmt(m.optDouble("clubSpeed")/.44704):"";
                    String sm=m.has("smash")?String.format(Locale.US,"%.2f",m.optDouble("smash")):"";
                    metric(r2,"Club / Smash",(!cs.isEmpty()&&!sm.isEmpty())?cs+" · "+sm:(!cs.isEmpty()?cs+" mph":(!sm.isEmpty()?sm:"—")));
                    clubCard.addView(r2);
                    if(m.has("impactH")||m.has("impactV")){
                        String ih=m.has("impactH")?fmt(Math.abs(m.optDouble("impactH")))+" mm "+(m.optDouble("impactH")>=0?"heel":"toe"):"";
                        String iv=m.has("impactV")?fmt(Math.abs(m.optDouble("impactV")))+" mm "+(m.optDouble("impactV")>=0?"high":"low"):"";
                        clubCard.addView(a.text("Face impact: "+(ih.isEmpty()?"":ih)+(ih.isEmpty()||iv.isEmpty()?"":"  ·  ")+iv,12,MUTED));
                    }
                    a.add(controls,clubCard,0,-2);
                }
            }
            controls.addView(a.text(date(s)+(s.optDouble("fps",0)>0?"  ·  "+fmt(s.optDouble("fps"))+" fps":""),13,MUTED));
            t.detail=a.text("",13,INK);
            controls.addView(t.detail);
        }
        if(shots.length==1 && shots[0].optDouble("fps",0)>=100 && "Face on".equalsIgnoreCase(shots[0].optString("view"))){
            JSONObject sm=shots[0].optJSONObject("monitor");
            if(sm==null||!sm.has("clubSpeed")){
                Button[] measureBtn=new Button[1];
                measureBtn[0]=a.button("Measure club speed (240fps math)",SURFACE2,()->{
                    measureBtn[0].setEnabled(false);
                    measureBtn[0].setText("Analyzing impact frames…");
                    JSONObject s0=shots[0];
                    String sid=s0.optString("id");
                    int shotOwner=hub.owner;
                    boolean lh="LH".equalsIgnoreCase(s0.optString("hand",a.left()?"LH":"RH"));
                    double approx=s0.has("impact")?s0.optDouble("impact",-1):-1;
                    double lmSpd=sm!=null?sm.optDouble("speed",Double.NaN):Double.NaN;
                    MainActivity.files.execute(()->{
                        ClubSpeedMath.Result res=null;
                        try{
                            res=ClubSpeedTracker.analyze(a.phone.file(sid),approx,lh,lmSpd);
                            if(res!=null)a.phone.updateClubSpeed(shotOwner,sid,res);
                        }catch(Exception ignored){}
                        final ClubSpeedMath.Result found=res;
                        handler.post(()->{
                            if(closed)return;
                            if(found==null){
                                measureBtn[0].setEnabled(true);
                                measureBtn[0].setText("Measure club speed (no orange sticker found)");
                                return;
                            }
                            String smTxt=Double.isFinite(found.smash)?String.format(Locale.US,"  ·  %.2f smash",found.smash):"";
                            measureBtn[0].setText(String.format(Locale.US,"Club speed: %.1f mph%s",found.clubSpeedMph(),smTxt));
                            a.localChanged();
                        });
                    });
                });
                a.add(controls,measureBtn[0],0,46);
            }
        }
        if(hub.enabled)a.add(controls,a.button(shots.length==1?"Analyse swing with AI":"Compare with AI",INK,this::analyse),0,48);
        controls.addView(a.text("Impact changes apply to this replay and its coach preview only. Frame steps use average fps.",12,MUTED));
        if(shots.length==1&&shots[0].has("monitor")&&!shots[0].optBoolean("course"))
            a.add(controls,a.button("Shot consistency",Color.WHITE,()->{
                if(popup&&onClose!=null)onClose.run();
                hub.training.focusClip(shots[0].optString("id"));
            }),0,48);
        if(!popup&&hub.enabled)a.add(controls,a.button("Coach history",PAPER,hub::history),0,48);
        resize();
    }
    private void metric(LinearLayout row,String name,String value){
        LinearLayout col=a.line(false);
        col.addView(a.text(name,12,MUTED));
        col.addView(hub.title(value,17));
        a.add(row,col,1,-2);
    }
    private Button step(int direction){
        Button b=a.button(direction<0?"−1f":"+1f",Color.WHITE,
            ()->jump(ReplayMath.frame(position,shots[0].optDouble("fps"),direction)));
        b.setContentDescription(direction<0?"Previous frame":"Next frame");
        return b;
    }
    private String formatClock(int ms){
        int clamped=Math.max(0,ms);
        int secs=clamped/1000,rem=clamped%1000;
        clockBuf.setLength(0);
        clockBuf.append(secs).append('.');
        if(rem<100)clockBuf.append('0');
        if(rem<10)clockBuf.append('0');
        clockBuf.append(rem).append(" s");
        return clockBuf.toString();
    }
    void expanded(boolean on){
        full=on;expand.setText(on?"Shrink":"Expand");resize();
    }
    void resize(){
        android.content.res.Configuration cfg=a.getResources().getConfiguration();
        boolean wide=cfg.screenWidthDp>cfg.screenHeightDp;
        int videoOrientation=!wide&&shots.length==2&&tracks[0].aspect>=1?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL;
        if(cfg.screenWidthDp==lastWidthDp&&cfg.screenHeightDp==lastHeightDp&&
            full==lastFull&&videoOrientation==lastVideoOrientation)return;
        lastWidthDp=cfg.screenWidthDp;
        lastHeightDp=cfg.screenHeightDp;
        lastFull=full;
        lastVideoOrientation=videoOrientation;
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        videos.setOrientation(videoOrientation);
        boolean vertical=videoOrientation==LinearLayout.VERTICAL;
        for(Player t:tracks){
            t.stage.setLayoutParams(new LinearLayout.LayoutParams(vertical?-1:0,vertical?0:-1,1));
        }
        videos.setLayoutParams(new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        int availH=popup?(int)(cfg.screenHeightDp*.88f):cfg.screenHeightDp;
        int height=full?Math.min(188,availH/3):Math.min(popup?286:314,(int)(availH*.40f));
        tools.setLayoutParams(new LinearLayout.LayoutParams(wide?a.dp(Math.min(328,cfg.screenWidthDp*43/100)):-1,wide?-1:a.dp(height)));
    }
    double impact(JSONObject shot){
        for(Player t:tracks)if(shots[t.index]==shot)return t.hit/1000.;
        return -1;
    }
    private void analyse(){
        pause();
        double[] hits=new double[tracks.length];
        for(Player t:tracks)hits[t.index]=t.hit/1000.;
        hub.analyse(shots,hits);
    }
    private void align(){
        Player first=tracks[0],second=tracks.length==2?tracks[1]:null;
        range.align(first.duration,second==null?0:second.duration,first.hit,second==null?-1:second.hit);
        seek.setMax(Math.max(0,range.end-range.start-1));
        clockShown=false;
        describe();
    }
    private void mark(Player t){
        if(!ready)return;
        pause();
        t.hit=position+(t.index==1?range.offset:0);
        t.marked=true;
        align();
        jump(tracks[0].hit>=0?tracks[0].hit:position);
    }
    private void describe(){
        boolean both=true;
        for(Player t:tracks){
            if(t.hit<0)both=false;
            t.detail.setText(t.hit<0?"Impact not marked":(t.marked?"Marked":"Approx.")+
                String.format(Locale.US," impact %.3f s",t.hit/1000.));
        }
        int hit=tracks[0].hit;
        impactButton.setVisibility(hit>=range.start&&hit<range.end?View.VISIBLE:View.GONE);
        if(tracks.length==2)hint.setText(both?"Synced at impact   ·   Jumps follow A":"Synced at start   ·   Mark both impacts to align");
        else hint.setText(hit<0?"Pause at ball contact to center the coaching frames.":
            String.format(Locale.US,"%s impact   ·   %.3f s",tracks[0].marked?"Marked":"Approximate",hit/1000.));
    }
    private void prepared(){
        if(closed||failed)return;
        for(Player t:tracks)if(t.duration<=0)return;
        ready=true;
        seek.setEnabled(true);
        align();
        int hit=tracks[0].hit;
        if(automatic)startAuto();else jump(hit>=0?hit-2000:0);
    }
    private void display(int t){
        int clamped=range.clamp(t);
        if(clockShown&&clamped==position)return;
        position=clamped;
        clockShown=true;
        seek.setProgress(position-range.start);
        clock.setText(formatClock(position));
    }
    private void jump(int millis){
        if(!ready)return;
        pause();
        display(millis);
        for(Player t:tracks)t.seek(position+(t.index==1?range.offset:0));
    }
    private void toggle(){
        if(!ready)return;
        if(playing){pause();return;}
        if(position>=range.end-40)jump(range.start);
        try{
            for(Player t:tracks){
                t.media.setPlaybackParams(new PlaybackParams().allowDefaults().setSpeed(SPEEDS[speedIndex]));
                t.media.start();
            }
            playing=true;play.setText("Pause");
            handler.post(clockTick);
        }catch(RuntimeException ex){fail();}
    }
    private final Runnable clockTick=new Runnable(){
        public void run(){
            if(!playing||closed)return;
            try{
                int current=tracks[0].media.getCurrentPosition();
                if(!dragging)display(current);
                for(Player t:tracks){
                    int now=t.index==0?current:t.media.getCurrentPosition();
                    if(t.index==1&&Math.abs(now-current-range.offset)>85&&SystemClock.uptimeMillis()>correction){
                        correction=SystemClock.uptimeMillis()+650;
                        t.seek(current+range.offset);
                    }
                }
                if(current>=range.end-1||automatic&&current>=autoEnd){end();return;}
                handler.postDelayed(this,25);
            }catch(RuntimeException e){fail();}
        }
    };
    private void end(){
        if(playing){
            pause();
            if(automatic)handler.postDelayed(returnToCamera,400);
            else display(range.end-1);
        }
    }
    void pause(){
        handler.removeCallbacks(clockTick);
        if(!playing)return;
        playing=false;
        play.setText("Play");
        for(Player t:tracks)try{t.media.pause();}catch(RuntimeException ignored){}
    }
    private void fail(){
        if(closed||failed)return;
        failed=true;pause();ready=false;clockShown=false;seek.setEnabled(false);
        if(automatic)handler.postDelayed(returnToCamera,600);
        clock.setText("Unavailable");
        hint.setText("This video is no longer available on this phone. Refresh Swings.");
        hub.note(hint.getText().toString());
    }
    void close(){
        closed=true;pause();
        handler.removeCallbacksAndMessages(null);
        for(Player t:tracks){
            t.media.release();
            if(t.surface!=null)t.surface.release();
        }
    }
    private final class Player implements TextureView.SurfaceTextureListener {
        final int index;
        final MediaPlayer media=new MediaPlayer();
        final FrameLayout stage=new FrameLayout(a),picture=new FrameLayout(a);
        final TextureView texture=new TextureView(a);
        int hit=-1;
        Surface surface;
        TextView detail;
        double aspect=16./9;
        int duration;
        boolean loaded,marked;
        Player(int index){
            this.index=index;
            JSONObject s=shots[index];
            texture.setSurfaceTextureListener(this);
            picture.addView(texture);
            picture.setOnClickListener(v->toggle());
            stage.addView(picture);
            TextView label=a.text((shots.length==2?letter()+"   ·   ":"")+s.optString("view"),12,INK);
            label.setBackgroundColor(0xb80b1310);
            stage.addView(label,new FrameLayout.LayoutParams(-2,-2,Gravity.START|Gravity.TOP));
            stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
            marked=s.optJSONArray("marks")!=null&&!s.optJSONArray("marks").isNull(2);
            if(!s.isNull("impact"))hit=(int)Math.round(s.optDouble("impact")*1000);
            media.setOnErrorListener((m,w,e)->{fail();return true;});
            media.setOnVideoSizeChangedListener((m,w,h)->{
                if(w<=0||h<=0||closed)return;
                aspect=w/(double)h;
                resize();fit();
            });
            media.setOnPreparedListener(m->{
                if(closed)return;
                duration=m.getDuration();
                if(duration<=0){fail();return;}
                if(hit>=duration)hit=-1;
                m.setVolume(0,0);
                prepared();
            });
            media.setOnCompletionListener(m->{if(!closed)end();});
        }
        String letter(){return index==0?"A":"B";}
        void fit(){
            int[] size=ReplayMath.fit(stage.getWidth(),stage.getHeight(),aspect);
            if(size[0]>0&&size[1]>0){
                ViewGroup.LayoutParams cur=picture.getLayoutParams();
                if(cur==null||cur.width!=size[0]||cur.height!=size[1])
                    picture.setLayoutParams(new FrameLayout.LayoutParams(size[0],size[1],Gravity.CENTER));
            }
        }
        void seek(int time){
            try{
                media.seekTo(Math.max(0,Math.min(duration-1,time)),MediaPlayer.SEEK_CLOSEST);
            }catch(RuntimeException e){fail();}
        }
        public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){
            if(closed)return;
            try{
                surface=new Surface(s);
                media.setSurface(surface);
                if(!loaded){
                    loaded=true;
                    media.setDataSource(a.phone.file(shots[index].getString("id")).getAbsolutePath());
                    media.prepareAsync();
                }else if(ready)seek(position+(index==1?range.offset:0));
            }catch(Exception e){fail();}
        }
        public void onSurfaceTextureUpdated(SurfaceTexture s){}
        public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
        public boolean onSurfaceTextureDestroyed(SurfaceTexture s){
            if(!closed){
                media.setSurface(null);
                if(surface!=null)surface.release();
                surface=null;
            }
            return true;
        }
    }
}
