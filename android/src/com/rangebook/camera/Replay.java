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

/** One clock, an impact-relative overlap, and independent video/pose surfaces. */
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
    private final Button[] phases=new Button[4];
    private final ReplayMath range=new ReplayMath();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean closed,playing,ready,failed,dragging,full;
    private int position,speedIndex=2;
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
        int hit=tracks[0].phase[2];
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
        this.hub=hub;
        this.a=hub.a;
        this.shots=shots;
        tracks=new Player[shots.length];
        LinearLayout header=a.line(true);
        header.setPadding(a.dp(6),0,a.dp(6),0);
        Button back=a.button("‹ Back",PAPER,hub::back);
        header.addView(back,a.dp(66),a.dp(48));
        TextView title=hub.title(shots.length==1?shots[0].optString("club"):"Compare",19);
        title.setSingleLine();
        a.add(header,title,1,-2);
        expand=a.button("Expand",PAPER,()->hub.expand(!full));
        header.addView(expand,a.dp(78),a.dp(48));
        if(shots.length==1)header.addView(hub.more(shots[0],revision),a.dp(48),a.dp(48));
        parent.addView(header,-1,a.dp(48));
        body=a.line(false);
        parent.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        videos=a.line(true);
        videos.setBackgroundColor(0xff081f19);
        body.addView(videos);
        for(int i=0;i<shots.length;i++){
            Player track=new Player(i);
            tracks[i]=track;
            videos.addView(track.stage,new LinearLayout.LayoutParams(0,-1,1));
        }
        autoLabel=a.text("Auto replay   ·   Tap to stay",12,GREEN);
        autoLabel.setBackgroundColor(0xc8103a29);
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
        LinearLayout jumps=a.line(true);
        String[] names={"Takeaway","Top","Impact","Finish"};
        for(int i=0;i<4;i++){
            int n=i;
            phases[i]=a.button(names[i],PAPER,()->jump(tracks[0].phase[n]));
            phases[i].setTextSize(12);
            phases[i].setPadding(0,0,0,0);
            phases[i].setEnabled(false);
            a.add(jumps,phases[i],i==0?1.35f:1,42);
        }
        controls.addView(jumps);
        LinearLayout layers=a.line(true);
        for(String name:new String[]{"Skeleton","Head trail"}){
            boolean bones=name.equals("Skeleton");
            CheckBox toggle=new CheckBox(a);
            toggle.setText(name);
            toggle.setTextColor(INK);
            toggle.setTextSize(13);
            toggle.setChecked(bones);
            toggle.setOnCheckedChangeListener((v,on)->{
                for(Player t:tracks){
                    if(bones)t.pose.bones=on;else t.pose.trail=on;
                    t.pose.invalidate();
                }
            });
            a.add(layers,toggle,1,40);
        }
        controls.addView(layers);
        hint=a.text("",12,MUTED);
        controls.addView(hint);
        if(hub.enabled)a.add(controls,a.button(shots.length==1?"Analyse swing with AI":"Compare with AI",INK,this::analyse),0,48);
        for(Player t:tracks){
            JSONObject s=shots[t.index];
            LinearLayout label=a.line(true);
            a.add(label,hub.caption((shots.length>1?t.letter()+"   ·   ":"")+s.optString("club")+"  ·  "+s.optString("view")),1,-2);
            if(shots.length==2)label.addView(hub.more(s,revision),a.dp(48),a.dp(48));
            controls.addView(label);
            JSONObject m=s.optJSONObject("monitor");
            if(m!=null){
                LinearLayout metrics=a.line(true);
                metric(metrics,"Ball speed",fmt(m.optDouble("speed")/.44704)+" mph");
                metric(metrics,"Launch",fmt(m.optDouble("vla"))+"°");
                if(m.has("axis")){
                    double axis=m.optDouble("axis");
                    metric(metrics,"Spin axis",fmt(Math.abs(axis))+"°"+(axis==0?"":axis>0?" R":" L"));
                }else metric(metrics,"Start",fmt(m.optDouble("hla"))+"°");
                controls.addView(metrics);
            }
            controls.addView(a.text(date(s)+(s.optDouble("fps",0)>0?"  ·  "+fmt(s.optDouble("fps"))+" fps":""),13,MUTED));
            t.detail=a.text("",13,INK);
            controls.addView(t.detail);
            a.add(controls,a.button("Use current frame as "+(shots.length==1?"":t.letter()+" ")+"impact",Color.WHITE,()->{
                if(!ready)return;
                pause();
                int current=position+(t.index==1?range.offset:0);
                t.phase[2]=current;
                t.marked=true;
                align();
                jump(tracks[0].phase[2]>=0?tracks[0].phase[2]:position);
            }),0,48);
        }
        controls.addView(a.text("Impact changes apply to this replay and its coach preview only. Frame steps use average fps.",12,MUTED));
        if(shots.length==1&&!shots[0].optBoolean("course"))
            a.add(controls,a.button("Video consistency",Color.WHITE,()->hub.training.focusClip(shots[0].optString("id"))),0,48);
        if(hub.enabled)a.add(controls,a.button("Coach history",PAPER,hub::history),0,48);
        resize();
        for(Player t:tracks)t.loadPose();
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
    void expanded(boolean on){
        full=on;expand.setText(on?"Shrink":"Expand");resize();
    }
    void resize(){
        android.content.res.Configuration cfg=a.getResources().getConfiguration();
        boolean wide=cfg.screenWidthDp>cfg.screenHeightDp;
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        videos.setOrientation(!wide&&shots.length==2&&tracks[0].aspect>=1?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        for(Player t:tracks){
            boolean vertical=videos.getOrientation()==LinearLayout.VERTICAL;
            t.stage.setLayoutParams(new LinearLayout.LayoutParams(vertical?-1:0,vertical?0:-1,1));
        }
        videos.setLayoutParams(new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        int height=full?Math.min(202,cfg.screenHeightDp/3):Math.min(314,(int)(cfg.screenHeightDp*.40f));
        tools.setLayoutParams(new LinearLayout.LayoutParams(wide?a.dp(Math.min(328,cfg.screenWidthDp*43/100)):-1,wide?-1:a.dp(height)));
    }
    double impact(JSONObject shot){
        for(Player t:tracks)if(shots[t.index]==shot)return t.phase[2]/1000.;
        return -1;
    }
    private void analyse(){
        pause();
        double[] hits=new double[tracks.length];
        for(Player t:tracks)hits[t.index]=t.phase[2]/1000.;
        hub.analyse(shots,hits);
    }
    private void align(){
        Player first=tracks[0],second=tracks.length==2?tracks[1]:null;
        range.align(first.duration,second==null?0:second.duration,first.phase[2],second==null?-1:second.phase[2]);
        seek.setMax(Math.max(0,range.end-range.start-1));
        describe();
    }
    private void describe(){
        boolean both=true;
        for(Player t:tracks){
            int[] p=t.phase;
            String hit=p[2]<0?"Impact unavailable":(t.marked?"Marked":"Approx.")+" impact "+fmt(p[2]/1000.)+" s";
            if(p[2]<0)both=false;
            String tempo=p[0]>=0&&p[1]>p[0]&&p[2]>p[1]?"  ·  Tempo "+fmt((p[1]-p[0])/(double)(p[2]-p[1]))+"∶1":"";
            t.detail.setText(hit+tempo+"\n"+t.tracking);
        }
        for(int j=0;j<4;j++){
            int time=tracks[0].phase[j];
            boolean available=ready&&time>=range.start&&time<range.end;
            phases[j].setEnabled(available);
            phases[j].setAlpha(available?1:.38f);
        }
        hint.setText(tracks.length==2?(both?"Synced at impact  ·  Jumps follow A":"Synced at start  ·  Set both impacts below"):tracks[0].tracking);
    }
    private void prepared(){
        if(closed||failed)return;
        for(Player t:tracks)if(t.duration<=0)return;
        ready=true;
        seek.setEnabled(true);
        align();
        int hit=tracks[0].phase[2];
        if(automatic)startAuto();else jump(hit>=0?hit-2000:0);
    }
    private void display(int t){
        position=range.clamp(t);
        seek.setProgress(position-range.start);
        clock.setText(String.format(Locale.US,"%.3f s",position/1000.));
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
                    t.draw(now);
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
        failed=true;pause();ready=false;seek.setEnabled(false);
        if(automatic)handler.postDelayed(returnToCamera,600);
        clock.setText("Unavailable");
        hint.setText("Couldn’t play this clip. Check Wi-Fi, try one swing, or use the web player.");
        hub.note(hint.getText().toString());
    }
    void close(){
        closed=true;pause();
        handler.removeCallbacksAndMessages(null);
        for(Player t:tracks){
            t.source.close();
            t.media.release();
            if(t.surface!=null)t.surface.release();
        }
    }
    private final class Player implements TextureView.SurfaceTextureListener {
        final int index;
        final MediaPlayer media=new MediaPlayer();
        final FrameLayout stage=new FrameLayout(a),picture=new FrameLayout(a);
        final PoseLayer pose=new PoseLayer(a);
        final TextureView texture=new TextureView(a);
        final int[] phase={-1,-1,-1,-1};
        final StudioVideo source;
        Surface surface;
        TextView detail;
        double aspect=16./9,poseAspect;
        int duration;
        boolean loaded,marked;
        String tracking="Checking tracking…";
        Player(int index){
            this.index=index;
            JSONObject s=shots[index];
            source=new StudioVideo(hub.host,hub.owner,s.optString("id"),s.optLong("size"));
            texture.setSurfaceTextureListener(this);
            picture.addView(texture);
            picture.addView(pose);
            picture.setOnClickListener(v->toggle());
            stage.addView(picture);
            TextView label=a.text((shots.length==2?letter()+"   ·   ":"")+s.optString("view"),12,PAPER);
            label.setBackgroundColor(0xa3103a29);
            stage.addView(label,new FrameLayout.LayoutParams(-2,-2,Gravity.START|Gravity.TOP));
            stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
            times(s.optJSONArray("phases"),false);
            times(s.optJSONArray("marks"),true);
            marked=s.optJSONArray("marks")!=null&&!s.optJSONArray("marks").isNull(2);
            if(!s.isNull("impact"))phase[2]=(int)Math.round(s.optDouble("impact")*1000);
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
                for(int i=0;i<4;i++)if(phase[i]>=duration)phase[i]=-1;
                m.setVolume(0,0);
                prepared();
            });
            media.setOnCompletionListener(m->{if(!closed)end();});
            media.setOnSeekCompleteListener(m->{if(!closed&&ready)draw(m.getCurrentPosition());});
        }
        String letter(){return index==0?"A":"B";}
        void times(JSONArray times,boolean overwrite){
            if(times==null)return;
            for(int i=0;i<4;i++)if(!times.isNull(i)&&(overwrite||phase[i]<0))
                phase[i]=(int)Math.round(times.optDouble(i)*1000);
        }
        void loadPose(){
            if(closed)return;
            hub.call("analysis/"+shots[index].optString("id"),null,data->{
                if(closed)return;
                String state=data.optString("status");
                JSONObject summary=data.optJSONObject("summary");
                if(summary!=null&&summary.optBoolean("usable")){
                    pose.frames=data.optJSONArray("frames");
                    poseAspect=summary.optDouble("aspect",0);
                    JSONObject events=summary.optJSONObject("events");
                    if(events!=null)times(events.optJSONArray("times"),false);
                    tracking="Tracking ready  ·  Phase jumps are estimates";
                    fit();pose.invalidate();
                    if(ready){
                        align();
                        if(!playing)jump(position);
                    }
                }else if(state.equals("queued")||state.equals("running")){
                    tracking="Tracking "+state+"…";
                    handler.postDelayed(this::loadPose,3500);
                }else tracking=state.equals("ready")?"No consistent pose found":"Tracking unavailable";
                describe();
            },e->{if(!closed){tracking="Tracking unavailable";describe();}});
        }
        void fit(){
            int[] size=ReplayMath.fit(stage.getWidth(),stage.getHeight(),poseAspect>0?poseAspect:aspect);
            if(size[0]>0&&size[1]>0)picture.setLayoutParams(new FrameLayout.LayoutParams(size[0],size[1],Gravity.CENTER));
        }
        void draw(int time){
            pose.time=time;
            pose.start=Math.max(phase[0],0);
            pose.invalidate();
        }
        void seek(int time){
            try{
                media.seekTo(Math.max(0,Math.min(duration-1,time)),MediaPlayer.SEEK_CLOSEST);
                draw(time);
            }catch(RuntimeException e){fail();}
        }
        public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){
            if(closed)return;
            try{
                surface=new Surface(s);
                media.setSurface(surface);
                if(!loaded){
                    loaded=true;
                    media.setDataSource(source);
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
