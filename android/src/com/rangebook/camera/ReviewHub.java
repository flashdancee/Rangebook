package com.rangebook.camera;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Review pages cover, but never detach, the recording TextureView. */
final class ReviewHub {
    final MainActivity a;
    final LinearLayout nav,last;
    private final LinearLayout header,body,page,content;
    final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService requests=Executors.newFixedThreadPool(3);
    private final ExecutorService thumbs=Executors.newSingleThreadExecutor();
    private final android.util.LruCache<String,Bitmap> thumbCache=new android.util.LruCache<>(60);
    private int screen,previous,epoch,listing;
    private long revision=-1;
    String golfer="";
    int owner;
    boolean enabled,foreground;
    private boolean changing,choosing,expanded;
    private String swingFilter="ALL";
    private final ArrayList<JSONObject> swings=new ArrayList<>();
    private final LinkedHashMap<String,JSONObject> chosen=new LinkedHashMap<>();
    private final Coach coach;
    final Training training;
    private static final int TRAIN=4;
    private final AutoReplay pending=new AutoReplay();
    private Replay replay;
    private Dialog replayDialog;
    private Replay popupReplay;
    private ListView list;
    private LinearLayout actions;
    private String notice="";
    private static final int ACCENT=0xff96cf78;

    ReviewHub(MainActivity a,LinearLayout header,FrameLayout workspace,LinearLayout body){
        this.a=a;
        this.header=header;
        this.body=body;
        coach=new Coach(this);
        training=new Training(this);
        nav=a.line(true);
        nav.setBackgroundColor(0xff0e1915);
        nav.setPadding(a.dp(8),a.dp(5),a.dp(8),a.dp(5));
        last=a.line(false);
        page=a.line(false);
        page.setBackgroundColor(PAPER);
        page.setClickable(true);
        page.setVisibility(View.GONE);
        workspace.addView(page);
        content=a.line(false);
        page.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        tabs();
    }
    private void tabs(){
        nav.removeAllViews();
        String[] labels={"Practice","Train","Swings","Coach"};
        int[] icons={R.drawable.ic_nav_practice,R.drawable.ic_nav_train,R.drawable.ic_nav_swings,R.drawable.ic_nav_coach};
        int[] pages={0,TRAIN,1,2};
        for(int i=0;i<labels.length;i++){
            int target=pages[i];
            boolean current=screen==target||screen==3&&target==1;
            LinearLayout tab=a.line(false);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(a.dp(4),a.dp(5),a.dp(4),a.dp(4));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setSelected(current);
            tab.setContentDescription(labels[i]);
            GradientDrawable bg=new GradientDrawable();
            bg.setCornerRadius(a.dp(13));
            bg.setColor(current?BADGE_BG:Color.TRANSPARENT);
            if(current)bg.setStroke(a.dp(1),0xff2c5c46);
            tab.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x30c8f558),bg,null));
            ImageView iv=new ImageView(a);
            iv.setImageResource(icons[i]);
            iv.setColorFilter(current?GREEN:MUTED);
            tab.addView(iv,a.dp(24),a.dp(24));
            TextView tv=a.text(labels[i],11,current?GREEN:MUTED);
            tv.setTypeface(Typeface.create("sans-serif-medium",current?Typeface.BOLD:Typeface.NORMAL));
            tv.setPadding(0,a.dp(2),0,0);
            tv.setGravity(Gravity.CENTER);
            tab.addView(tv);
            tab.setOnClickListener(v->show(target));
            a.add(nav,tab,1,52);
        }
    }
    void capture(String state,String mode){
        training.cameraChanged();
        coach.hardwareChanged();
    }
    void identity(int id,String name){
        golfer=name;
        if(owner==id)return;
        ++epoch;
        owner=id;
        revision=-1;
        enabled=changing=false;
        swings.clear();
        chosen.clear();
        swingFilter="ALL";
        thumbCache.evictAll();
        coach.reset();
        training.reset();
        show(0);
        notice="";
        last.removeAllViews();
    }
    void call(String path,JSONObject body,Consumer<JSONObject> success,Consumer<Exception> fail){
        if(owner<=0||requests.isShutdown())return;
        int token=epoch,person=owner;
        requests.execute(()->{
            try{
                JSONObject response=a.phone.request(person,path,body);
                main.post(()->{if(epoch==token&&!a.isDestroyed())success.accept(response);});
            }catch(Exception e){
                main.post(()->{if(epoch==token&&!a.isDestroyed())fail.accept(e);});
            }
        });
    }
    static String problem(Exception e){
        if(e instanceof PhoneLibrary.RejectedMessage)return e.getMessage();
        if(e instanceof PhoneLibrary.Rejected){
            int code=((PhoneLibrary.Rejected)e).status;
            if(code==409)return "Swings changed. Select them again from the refreshed list.";
            if(code==404)return "Swing unavailable. Refresh Swings.";
            if(code==400)return "Check the selected swings and their timing, then try again.";
        }
        return "Couldn’t complete that action. Refresh and try again.";
    }
    void note(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    void refresh(){
        if(owner==0||changing)return;
        int token=++listing;
        call("swings",null,data->{
            if(token!=listing||changing)return;
            receive(data);
        },error->{
            if(token!=listing)return;
            notice=problem(error);
            if(screen==1)library();
        });
    }
    private void receive(JSONObject data){
        long next=data.optLong("rev",-1);
        JSONArray rows=data.optJSONArray("swings");
        if(next<0||rows==null)return;
        if(revision!=next&&!chosen.isEmpty()){
            chosen.clear();
            note("Library changed. Select swings again.");
        }
        boolean updated=revision>=0&&revision!=next;
        revision=next;
        enabled=data.optBoolean("coach");
        notice="";
        swings.clear();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&row.optString("id").matches("[a-f0-9]{32}")&&!row.optString("key").isEmpty())swings.add(row);
        }
        // Analysis and coaching can finish without changing the journal revision.
        for(JSONObject swing:swings)chosen.replace(swing.optString("key"),swing);
        card(data.optJSONObject("reading"));
        if(screen==1)library();
        if(screen==2){coach.render();if(updated)coach.resume();}
        training.libraryChanged(next);
        if(pending.id()!=null){
            JSONObject shot=byId(pending.id());
            if(shot!=null){
                int lead=pending.consume(shot.optString("id"),SystemClock.elapsedRealtime(),
                    screen==0&&a.autoReplayReady()&&!changing);
                if(lead>=0){play(shot);if(replay!=null)replay.autoPlay(lead);}
            }
        }
    }
    private void show(int target){
        if(target!=0&&owner==0){a.configure();return;}
        dismissPopup();
        if(replay!=null){
            replay.close();
            replay=null;
            expand(false);
        }
        pending.clear();
        screen=target;
        fitHeader();
        choosing=false;chosen.clear();
        page.setVisibility(target==0?View.GONE:View.VISIBLE);
        body.setImportantForAccessibility(target==0?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        content.removeAllViews();
        list=null;
        actions=null;
        tabs();
        if(target==1){library();refresh();}
        if(target==2){coach.show(content);refresh();}
        if(target==TRAIN)training.show(content);
        training.visibility();
    }
    boolean trainingVisible(){return screen==TRAIN;}
    boolean practiceVisible(){return screen==0;}
    void practice(){show(0);}
    void train(){show(TRAIN);}
    void trainingReplay(String clip){
        JSONObject shot=byId(clip);
        if(shot==null){refresh();note("Refreshing swings. Try the replay again.");}
        else play(shot);
    }
    void cancelPendingReplay(){pending.clear();}
    void captured(String id,double lead){
        if(screen==0&&foreground&&a.hasWindowFocus())pending.arm(id,lead,SystemClock.elapsedRealtime());
    }
    void touch(int action){
        if(action==MotionEvent.ACTION_DOWN){
            pending.touch(true,SystemClock.elapsedRealtime());
            if(replay!=null)replay.takeOver();
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)
            pending.touch(false,SystemClock.elapsedRealtime());
    }
    void returnFromAuto(Replay from){if(replay==from&&screen==3)show(0);}
    boolean historyVisible(){return screen==2;}
    void history(){show(2);}
    void accountChanged(){coach.render();coach.resume();}
    boolean back(){
        if(expanded){expand(false);return true;}
        if(screen==0)return false;
        if(screen==1&&choosing){choosing=false;chosen.clear();library();}
        else show(screen==3?previous:0);
        return true;
    }
    void pause(){
        foreground=false;
        training.visibility();
        pending.touch(false,SystemClock.elapsedRealtime());
        pending.clear();
        if(replay!=null){
            if(replay.isAutomatic())show(0);else replay.pause();
        }
        if(popupReplay!=null)popupReplay.pause();
    }
    void resume(){foreground=true;coach.resume();training.resume();}
    void close(){
        ++epoch;
        dismissPopup();
        if(replay!=null)replay.close();
        main.removeCallbacksAndMessages(null);
        requests.shutdownNow();
        thumbs.shutdownNow();
        thumbCache.evictAll();
    }
    private void fitHeader(){
        boolean wide=a.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        header.setVisibility(expanded||trainingVisible()&&wide?View.GONE:View.VISIBLE);
    }
    void resize(){
        fitHeader();
        if(replay!=null)replay.resize();
        if(replayDialog!=null&&replayDialog.isShowing()){
            Window w=replayDialog.getWindow();
            if(w!=null){
                android.util.DisplayMetrics dm=a.getResources().getDisplayMetrics();
                w.setLayout((int)(dm.widthPixels*.95f),(int)(dm.heightPixels*.88f));
            }
        }
        if(popupReplay!=null)popupReplay.resize();
        if(trainingVisible())training.render(false);
    }
    void expand(boolean on){
        expanded=on;
        for(View v:new View[]{header,nav})v.setVisibility(on?View.GONE:View.VISIBLE);
        WindowInsetsController bars=a.getWindow().getInsetsController();
        if(bars!=null){
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if(on)bars.hide(WindowInsets.Type.systemBars());else bars.show(WindowInsets.Type.systemBars());
        }
        if(replay!=null)replay.expanded(on);
    }
    TextView title(String text,int size){
        TextView t=a.text(text,size,INK);
        t.setTypeface(Typeface.SERIF,Typeface.BOLD);
        return t;
    }
    TextView caption(String text){
        TextView t=a.text(text,11,ACCENT);
        t.setLetterSpacing(.1f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    LinearLayout panel(){
        LinearLayout panel=a.line(false);
        panel.setPadding(a.dp(12),a.dp(8),a.dp(12),a.dp(10));
        return panel;
    }
    ScrollView scroll(LinearLayout parent){
        ScrollView scroll=new ScrollView(a);
        scroll.addView(parent);
        return scroll;
    }
    static String fmt(double n){return String.format(Locale.US,"%.1f",n);}
    static String stat(JSONObject shot){
        JSONObject m=shot.optJSONObject("monitor");
        if(m==null||!m.has("speed"))return shot.optString("view")+"  ·  "+shot.optString("source","Phone camera");
        String summary=fmt(m.optDouble("speed")/.44704)+" mph   ·   "+fmt(m.optDouble("vla"))+"° launch";
        if(m.has("spin"))summary+="   ·   "+m.optInt("spin")+" rpm";
        return summary;
    }
    static String date(JSONObject row){return (row.optString("date")+"  "+row.optString("time")).trim();}
    private void card(JSONObject reading){
        last.removeAllViews();
        if(swings.isEmpty()&&reading==null)return;
        JSONObject shot=reading==null?swings.get(0):reading;
        LinearLayout tile=a.line(true);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(SURFACE);
        bg.setStroke(a.dp(1),0xff2a5a44);
        bg.setCornerRadius(a.dp(15));
        tile.setBackground(bg);
        tile.setPadding(a.dp(10),a.dp(6),a.dp(6),a.dp(6));
        LinearLayout summary=a.line(false);
        TextView label=caption("LAST SHOT  ·  #"+String.format(Locale.US,"%02d",shot.optInt("number",1))+"  ·  "+shot.optString("club"));
        label.setTextColor(GREEN);
        summary.addView(label);
        summary.addView(a.text(stat(shot),13,INK));
        a.add(tile,summary,1,-2);
        if(reading!=null){
            tile.addView(a.button("Stats",GREEN,()->training.focusClip("")),a.dp(78),a.dp(42));
            tile.setOnClickListener(v->training.focusClip(""));
            a.add(last,tile,0,-2);
            return;
        }
        tile.addView(a.button("▶ Replay",GREEN,()->play(shot)),a.dp(86),a.dp(42));
        Button more=more(shot,revision);
        tile.addView(more,a.dp(40),a.dp(42));
        tile.setOnClickListener(v->play(shot));
        a.add(last,tile,0,-2);
    }
    void toggleFavorite(JSONObject shot,Consumer<Boolean> onDone){
        if(shot==null)return;
        String id=shot.optString("id");
        if(id.isEmpty())return;
        if(!shot.optBoolean("onDevice",true)){
            note("Download this swing from Google Drive before favoriting it.");
            return;
        }
        int person=owner;
        requests.execute(()->{
            try{
                boolean pinned=a.phone.togglePin(person,id);
                main.post(()->{
                    if(a.isDestroyed()||owner!=person)return;
                    try{shot.put("pinned",pinned);}catch(JSONException ignored){}
                    a.localStatus();
                    if(screen==1)library();
                    note(pinned?"★ Favorited — stays saved on phone":"Removed from Favorites");
                    if(onDone!=null)onDone.accept(pinned);
                });
            }catch(Exception e){
                main.post(()->{if(!a.isDestroyed())note(problem(e));});
            }
        });
    }
    private List<JSONObject> filteredSwings(){
        ArrayList<JSONObject> out=new ArrayList<>();
        for(JSONObject s:swings){
            if("ALL".equals(swingFilter))out.add(s);
            else if("FAV".equals(swingFilter)){if(s.optBoolean("pinned"))out.add(s);}
            else if(swingFilter.equalsIgnoreCase(s.optString("club")))out.add(s);
        }
        return out;
    }
    private void loadThumb(String id,double impact,ImageView target){
        target.setTag(id);
        Bitmap cached=thumbCache.get(id);
        if(cached!=null&&!cached.isRecycled()){
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        thumbs.execute(()->{
            Bitmap bmp=null;
            try(android.media.MediaMetadataRetriever mmr=new android.media.MediaMetadataRetriever()){
                mmr.setDataSource(a.phone.file(id).getAbsolutePath());
                long us=Double.isFinite(impact)&&impact>0?Math.round(impact*1e6):1500000L;
                Bitmap raw=mmr.getFrameAtTime(us,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if(raw==null)raw=mmr.getFrameAtTime(0);
                if(raw!=null){
                    float scale=Math.min(130f/raw.getWidth(),150f/raw.getHeight());
                    int w=Math.max(1,Math.round(raw.getWidth()*scale));
                    int h=Math.max(1,Math.round(raw.getHeight()*scale));
                    bmp=Bitmap.createScaledBitmap(raw,w,h,true);
                    if(bmp!=raw)raw.recycle();
                }
            }catch(Exception ignored){}
            if(bmp!=null){
                thumbCache.put(id,bmp);
                Bitmap readyBmp=bmp;
                main.post(()->{
                    if(!a.isDestroyed()&&id.equals(target.getTag()))target.setImageBitmap(readyBmp);
                });
            }
        });
    }
    private static String shapeBadge(JSONObject shot){
        JSONObject m=shot.optJSONObject("monitor");
        if(m==null||!m.has("axis"))return "";
        double axis=m.optDouble("axis",Double.NaN);
        if(!Double.isFinite(axis))return "";
        boolean lh="LH".equalsIgnoreCase(shot.optString("hand"));
        double sliceAxis=lh?-axis:axis;
        String label=Math.abs(sliceAxis)<6?"Straight":sliceAxis>0?(sliceAxis>18?"Slice":"Fade"):(sliceAxis<-18?"Hook":"Draw");
        return label+" · "+fmt(Math.abs(axis))+"°";
    }
    private void library(){
        int first=list==null?0:list.getFirstVisiblePosition();
        int top=list==null||list.getChildCount()==0?0:list.getChildAt(0).getTop();
        content.removeAllViews();
        LinearLayout controls=panel(),heading=a.line(true);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hLeft=a.line(false);
        hLeft.addView(title("Swings",22));
        hLeft.addView(a.text(golfer+" · "+swings.size()+" total · "+a.phone.pinnedCount()+" ★ favorited",12,MUTED));
        a.add(heading,hLeft,1,-2);
        heading.addView(a.button("↻",SURFACE2,this::refresh),a.dp(40),a.dp(38));
        View hGap=new View(a);heading.addView(hGap,a.dp(6),1);
        heading.addView(a.button(choosing?"Done":"Compare",choosing?GREEN:SURFACE2,()->{
            choosing=!choosing;chosen.clear();library();
        }),a.dp(88),a.dp(38));
        controls.addView(heading);

        // Filter chips: All | ★ Favorites | per-club chips
        int favCount=0;
        LinkedHashSet<String> clubSet=new LinkedHashSet<>();
        for(JSONObject s:swings){
            if(s.optBoolean("pinned"))favCount++;
            String cl=s.optString("club","");
            if(!cl.isEmpty())clubSet.add(cl);
        }
        if(!"ALL".equals(swingFilter)&&!"FAV".equals(swingFilter)&&!clubSet.contains(swingFilter))swingFilter="ALL";
        HorizontalScrollView chipScroll=new HorizontalScrollView(a);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow=a.line(true);
        chipRow.setPadding(0,a.dp(4),0,a.dp(2));
        ArrayList<String[]> chips=new ArrayList<>();
        chips.add(new String[]{"ALL","All ("+swings.size()+")"});
        chips.add(new String[]{"FAV","★ Favorites ("+favCount+")"});
        for(String cl:clubSet)chips.add(new String[]{cl,cl});
        for(String[] ch:chips){
            boolean active=ch[0].equals(swingFilter);
            TextView pill=a.chip(ch[1],active,()->{swingFilter=ch[0];library();});
            pill.setTextSize(12);
            pill.setPadding(a.dp(11),a.dp(6),a.dp(11),a.dp(6));
            if(active&&"FAV".equals(ch[0]))pill.setTextColor(AMBER);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
            lp.setMargins(0,0,a.dp(6),0);
            chipRow.addView(pill,lp);
        }
        chipScroll.addView(chipRow);
        controls.addView(chipScroll);

        if(!notice.isEmpty())controls.addView(a.text(notice,13,WARN));
        List<JSONObject> visible=filteredSwings();
        if(visible.isEmpty()&&notice.isEmpty()){
            String emptyMsg=revision<0?"Checking saved swings…"
                :"FAV".equals(swingFilter)?"No favorited swings yet. Tap ☆ on any swing to keep it permanently on your phone."
                :"Your saved videos and Google Drive archive will appear here.";
            controls.addView(a.text(emptyMsg,14,MUTED));
        }
        actions=a.line(false);
        controls.addView(actions);
        content.addView(controls);
        toolbar();
        list=new ListView(a);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(a.dp(10),a.dp(2),a.dp(10),a.dp(8));
        list.setClipToPadding(false);
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return visible.size();}
            public JSONObject getItem(int pos){return visible.get(pos);}
            public long getItemId(int pos){return pos;}
            public View getView(int pos,View recycled,ViewGroup parent){return row(getItem(pos));}
        });
        content.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        if(first>0||top!=0)list.setSelectionFromTop(first,top);
    }
    private void toolbar(){
        actions.removeAllViews();
        if(!choosing)return;
        LinearLayout bar=a.line(true);
        JSONObject[] rows=chosen.values().toArray(new JSONObject[0]);
        if(rows.length==0){actions.addView(a.text("Tap two swings to compare side-by-side, or select any to manage.",13,MUTED));return;}
        if(rows.length==2&&!rows[0].optString("id").equals(rows[1].optString("id")))
            a.add(bar,a.button("Compare 2 swings",GREEN,()->play(rows)),1,44);
        Button manage=a.button("Manage ("+rows.length+")",SURFACE2,()->{});
        manage.setOnClickListener(v->menu(v,rows,revision));
        a.add(bar,manage,1,44);
        actions.addView(bar);
    }
    private View row(JSONObject shot){
        String id=shot.optString("id");
        String key=shot.optString("key");
        boolean onDevice=shot.optBoolean("onDevice",true);
        boolean pinned=shot.optBoolean("pinned");
        boolean archived=shot.optBoolean("archived");
        boolean selected=chosen.containsKey(key);

        FrameLayout wrap=new FrameLayout(a);
        wrap.setPadding(0,a.dp(4),0,a.dp(4));

        LinearLayout card=a.line(true);
        card.setPadding(a.dp(8),a.dp(8),a.dp(8),a.dp(8));
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable cardBg=new GradientDrawable();
        cardBg.setCornerRadius(a.dp(15));
        cardBg.setColor(selected?BADGE_BG:SURFACE);
        cardBg.setStroke(a.dp(1),selected?GREEN:(pinned?0xff5c4b22:BORDER));
        card.setBackground(cardBg);

        if(choosing){
            TextView check=a.text(selected?"☑":"☐",24,selected?GREEN:MUTED);
            check.setGravity(Gravity.CENTER);
            card.addView(check,a.dp(34),a.dp(48));
        }

        // Video thumbnail frame (or cloud badge)
        FrameLayout thumbBox=new FrameLayout(a);
        GradientDrawable tBg=new GradientDrawable();
        tBg.setCornerRadius(a.dp(10));
        tBg.setColor(0xff0b1c16);
        tBg.setStroke(a.dp(1),BORDER);
        thumbBox.setBackground(tBg);
        thumbBox.setClipToOutline(true);
        ImageView thumbImg=new ImageView(a);
        thumbImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbBox.addView(thumbImg,new FrameLayout.LayoutParams(-1,-1));
        TextView playIcon=a.text(onDevice?"▶":"☁",15,onDevice?GREEN:MUTED);
        playIcon.setGravity(Gravity.CENTER);
        playIcon.setShadowLayer(4,0,1,Color.BLACK);
        thumbBox.addView(playIcon,new FrameLayout.LayoutParams(-1,-1));
        if(onDevice&&shot.optDouble("fps",0)>0){
            TextView fpsTag=a.text(Math.round(shot.optDouble("fps"))+"fps",9,INK);
            fpsTag.setBackgroundColor(0xa80b1310);
            fpsTag.setPadding(a.dp(4),a.dp(1),a.dp(4),a.dp(1));
            thumbBox.addView(fpsTag,new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.END));
        }
        if(onDevice)loadThumb(id,shot.isNull("impact")?Double.NaN:shot.optDouble("impact"),thumbImg);
        LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(a.dp(56),a.dp(66));
        tp.setMargins(0,0,a.dp(10),0);
        card.addView(thumbBox,tp);

        // Center metadata
        LinearLayout details=a.line(false);
        LinearLayout topLine=a.line(true);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView clubTv=title(shot.optString("club"),17);
        a.add(topLine,clubTv,1,-2);
        String storeTag=!onDevice?"☁ Drive only":archived?"☁ Drive":"On phone";
        topLine.addView(a.text(storeTag,11,archived?0xff84c9a8:MUTED));
        details.addView(topLine);
        details.addView(a.text(stat(shot),13,INK));

        LinearLayout bottomRow=a.line(true);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        String shape=shapeBadge(shot);
        if(!shape.isEmpty()){
            TextView sPill=a.text(shape,11,GREEN);
            sPill.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable sBg=new GradientDrawable();
            sBg.setCornerRadius(a.dp(7));
            sBg.setColor(BADGE_BG);
            sPill.setBackground(sBg);
            sPill.setPadding(a.dp(6),a.dp(2),a.dp(6),a.dp(2));
            LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-2,-2);
            sp.setMargins(0,0,a.dp(6),0);
            bottomRow.addView(sPill,sp);
        }
        TextView dt=a.text(date(shot),11,MUTED);
        dt.setMaxLines(1);
        dt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        a.add(bottomRow,dt,1,-2);
        details.addView(bottomRow);
        if(shot.optInt("historyCount")>0)details.addView(caption("COACH  ·  "+shot.optInt("historyCount")));
        a.add(card,details,1,-2);

        if(!choosing){
            // 1-tap ★ / ☆ Favorite button (keeps swing permanently on phone!)
            Button star=a.button(pinned?"★":"☆",pinned?0xff2a2515:SURFACE2,()->toggleFavorite(shot,null));
            star.setTextSize(18);
            star.setTextColor(pinned?AMBER:MUTED);
            star.setContentDescription(pinned?"Remove favorite":"Favorite swing and keep on phone");
            GradientDrawable starBg=new GradientDrawable();
            starBg.setCornerRadius(a.dp(11));
            starBg.setColor(pinned?0xff2a2515:SURFACE2);
            starBg.setStroke(a.dp(1),pinned?0xff7a6226:BORDER);
            star.setBackground(starBg);
            LinearLayout.LayoutParams starP=new LinearLayout.LayoutParams(a.dp(40),a.dp(42));
            starP.setMargins(a.dp(4),0,a.dp(4),0);
            card.addView(star,starP);

            card.addView(more(shot,revision),a.dp(36),a.dp(42));
        }

        card.setOnClickListener(v->{
            if(!choosing){
                if(onDevice)play(shot);
                else restoreFromCloud(shot,true);
                return;
            }
            if(selected)chosen.remove(key);else chosen.put(key,shot);
            toolbar();
            list.invalidateViews();
        });
        card.setContentDescription((choosing?(selected?"Deselect ":"Select "):(onDevice?"Replay ":"Download from cloud "))+shot.optString("club")+"  "+date(shot)+"  "+stat(shot));
        wrap.addView(card,-1,-2);
        return wrap;
    }
    Button more(JSONObject shot,long rev){
        Button menu=a.button("•••",PAPER,()->{});
        menu.setContentDescription("Manage swing "+date(shot));
        menu.setOnClickListener(v->menu(v,new JSONObject[]{shot},rev));
        return menu;
    }
    private void compareWith(JSONObject first){
        ArrayList<JSONObject> options=new ArrayList<>();
        ArrayList<String> labels=new ArrayList<>();
        for(JSONObject other:swings)if(!other.optString("id").equals(first.optString("id"))){
            options.add(other);
            labels.add(other.optString("club")+"   ·   "+other.optString("view")+"\n"+date(other)+(other.optBoolean("reference")?"  ★":""));
        }
        if(options.isEmpty()){note("Save a second swing to compare.");return;}
        long rev=revision;
        a.choose("Compare with",labels.toArray(new String[0]),-1,i->{
            if(rev!=revision){note("Swings changed. Choose again.");return;}
            if(popupReplay!=null)playPopup(first,options.get(i));
            else play(first,options.get(i));
        });
    }
    private void restoreFromCloud(JSONObject shot,boolean openAfter){restoreFromCloud(shot,openAfter,false);}
    private void restoreFromCloud(JSONObject shot,boolean openAfter,boolean asPopup){
        String id=shot.optString("id"),obj=shot.optString("cloudObject");
        if(obj.isEmpty()){note("No Google Drive backup found for this swing.");return;}
        AlertDialog wait=new AlertDialog.Builder(a).setTitle("Downloading from Google Drive…")
            .setMessage(shot.optString("club")+"  ·  "+date(shot)).setCancelable(false).show();
        a.phone.drive.download(a.phone,id,obj,err->main.post(()->{
            if(a.isDestroyed())return;
            wait.dismiss();
            if(err!=null){note(err);return;}
            a.localStatus();
            int token=++listing;
            call("swings",null,data->{
                if(token!=listing)return;
                receive(data);
                JSONObject restored=byId(id);
                if(openAfter&&restored!=null&&restored.optBoolean("onDevice")){
                    if(asPopup)playPopup(restored);else play(restored);
                }else note("Video downloaded to phone.");
            },e->note(problem(e)));
        }));
    }
    private void menu(View anchor,JSONObject[] selected,long rev){
        if(changing){note("Updating swings…");return;}
        if(replay!=null)replay.pause();
        if(popupReplay!=null)popupReplay.pause();
        boolean allOnDevice=true,allPinned=true,anyOnDevice=false,detach=true;
        for(JSONObject shot:selected){
            boolean onDevice=shot.optBoolean("onDevice",true);
            allOnDevice&=onDevice;
            anyOnDevice|=onDevice;
            allPinned&=shot.optBoolean("pinned");
            detach&=onDevice&&(shot.optBoolean("hasData")||shot.optBoolean("archived"));
        }
        PopupMenu popup=new PopupMenu(a,anchor);
        if(selected.length==1){
            JSONObject shot=selected[0];
            boolean onDevice=shot.optBoolean("onDevice",true);
            if(!onDevice&&shot.optBoolean("archived")){
                popup.getMenu().add("Download from Google Drive").setOnMenuItemClickListener(i->{restoreFromCloud(shot,true);return true;});
            }else{
                if(screen!=3&&popupReplay==null)popup.getMenu().add("Replay").setOnMenuItemClickListener(i->{play(shot);return true;});
                if(enabled)popup.getMenu().add("Analyse swing with AI").setOnMenuItemClickListener(i->{
                    Replay active=popupReplay!=null?popupReplay:replay;
                    double hit=active!=null?active.impact(shot):shot.optDouble("impact",-1);
                    analyse(selected,new double[]{hit});return true;
                });
                if(swings.size()>1)popup.getMenu().add("Compare").setOnMenuItemClickListener(i->{
                    if(rev==revision)compareWith(shot);else stale();
                    return true;
                });
            }
        }
        if(allOnDevice){
            String pinAction=allPinned?"unpin":"pin";
            popup.getMenu().add(allPinned?"Unpin from phone":"Pin on phone").setOnMenuItemClickListener(i->{
                JSONArray keys=new JSONArray();
                for(JSONObject s:selected)keys.put(s.optString("key"));
                mutate(rev,pinAction,keys);
                return true;
            });
        }
        if(detach)popup.getMenu().add("Remove local video").setOnMenuItemClickListener(i->{confirm(selected,rev,false);return true;});
        popup.getMenu().add(selected.length==1?"Delete swing":"Delete swings")
            .setOnMenuItemClickListener(i->{confirm(selected,rev,true);return true;});
        popup.show();
    }
    private void stale(){
        chosen.clear();
        show(1);
        note("Swings changed. Select them again from the refreshed list.");
    }
    private void confirm(JSONObject[] rows,long rev,boolean delete){
        if(rev!=revision){stale();return;}
        if(replay!=null)replay.pause();
        if(popupReplay!=null)popupReplay.pause();
        String action=delete?(rows.length>1?"Delete swings":"Delete swing"):"Remove video only";
        LinearLayout detail=panel();
        detail.addView(title(golfer,22));
        detail.addView(a.text(delete?"Permanently remove these swings, their launch readings and related AI reviews from this phone.":
            "Remove these videos from phone storage. Launch readings, training results, reviews and any Google Drive backups stay.",15,INK));
        Map<String,Integer> counts=new HashMap<>();
        for(JSONObject s:rows)counts.merge(s.optString("id"),1,Integer::sum);
        JSONArray keys=new JSONArray();
        for(JSONObject shot:rows){
            keys.put(shot.optString("key"));
            int others=shot.optInt("shared",1)-counts.get(shot.optString("id"));
            String hit=shot.isNull("impact")?"unmarked":String.format(Locale.US,"%.3f s",shot.optDouble("impact"));
            detail.addView(title(shot.optString("club")+"   ·   "+date(shot),16));
            detail.addView(a.text((shot.optBoolean("course")?"Course  ·  ":"")+shot.optString("view")+"   ·   Impact "+hit+
                (others>0?"\n"+others+" other link(s) keep this video.":"\nNo other links will keep this video."),13,MUTED));
        }
        int token=epoch;
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle(action+"?").setView(scroll(detail))
            .setNegativeButton("Cancel",null).setPositiveButton(action,(d,i)->{
                if(token==epoch&&!changing)mutate(rev,delete?"delete":"detach",keys);
            }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ACCENT);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }
    private void mutate(long rev,String action,JSONArray keys){
        if(rev!=revision){stale();return;}
        JSONObject request=new JSONObject();
        try{request.put("rev",rev).put("keys",keys).put("action",action);}
        catch(JSONException e){return;}
        ++listing;
        changing=true;
        call("swings",request,data->{
            changing=false;
            chosen.clear();
            a.localStatus();
            coach.invalidate();
            coach.resume();
            receive(data);
            show(1);
            String msg="delete".equals(action)?"Deleted from Swings.":"pin".equals(action)?"Pinned on phone.":"unpin".equals(action)?"Unpinned.":"Local video removed.";
            note(msg);
        },e->{
            changing=false;
            chosen.clear();
            show(1);
            note(problem(e));
        });
    }
    void dismissPopup(){
        if(popupReplay!=null){
            popupReplay.close();
            popupReplay=null;
        }
        if(replayDialog!=null){
            Dialog d=replayDialog;
            replayDialog=null;
            if(d.isShowing())d.dismiss();
        }
    }
    void playPopup(JSONObject... shots){
        for(JSONObject shot:shots){
            if(!swings.contains(shot)){refresh();note("Refreshing swings. Tap replay again.");return;}
            if(!shot.optBoolean("onDevice",true)){
                if(shots.length==1&&shot.optBoolean("archived")){
                    restoreFromCloud(shot,true,true);
                    return;
                }
                note("Download archived swings from Google Drive before comparing.");
                return;
            }
        }
        dismissPopup();
        Dialog dialog=new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout shell=a.line(false);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(PAPER);
        bg.setCornerRadius(a.dp(18));
        shell.setBackground(bg);
        shell.setClipToOutline(true);
        shell.setPadding(0,a.dp(4),0,a.dp(4));
        dialog.setContentView(shell);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        Window w=dialog.getWindow();
        if(w!=null){
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            android.util.DisplayMetrics dm=a.getResources().getDisplayMetrics();
            w.setLayout((int)(dm.widthPixels*.95f),(int)(dm.heightPixels*.88f));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(.62f);
        }
        replayDialog=dialog;
        popupReplay=new Replay(this,shell,shots,revision,this::dismissPopup);
        dialog.setOnDismissListener(d->{
            if(popupReplay!=null){popupReplay.close();popupReplay=null;}
            if(replayDialog==d)replayDialog=null;
        });
        dialog.show();
    }
    void play(JSONObject... shots){
        // Never promote an old row's key into a newer revision, even while a menu is open.
        for(JSONObject shot:shots){
            if(!swings.contains(shot)){stale();return;}
            if(!shot.optBoolean("onDevice",true)){
                note("Download archived swings from Google Drive before comparing.");
                return;
            }
        }
        previous=screen==3?previous:screen;
        show(3);
        replay=new Replay(this,content,shots,revision);
    }
    void analyse(JSONObject[] shots,double[] impacts){
        if(!enabled){note("AI review is unavailable.");return;}
        coach.setup(shots,impacts);
    }
    private String clubCode(String club){
        String name=club.trim();
        for(int i=0;i<a.clubs.length;i++)if(a.clubs[i].equalsIgnoreCase(name))return Square.CLUBS[i];
        return name.toUpperCase(Locale.ROOT);
    }
    JSONObject latestMatch(JSONObject original,JSONObject review){
        // A confirmed correction takes precedence over the original capture settings.
        String club=clubCode(review.optString("club"));
        String view=review.optString("view").trim();
        if(club.isEmpty())club=clubCode(original.optString("club"));
        if(view.isEmpty())view=original.optString("view").trim();
        long added=original.optLong("added");
        if(added<=0||club.isEmpty()||club.equals("UNSPECIFIED")||
            !(view.equalsIgnoreCase("Face on")||view.equalsIgnoreCase("Down the line")))return null;
        for(JSONObject candidate:swings){
            if(candidate.optLong("added")<=added)break; // newest first
            if(!original.optString("id").equals(candidate.optString("id"))&&
                original.optString("hand").equals(candidate.optString("hand"))&&
                view.equalsIgnoreCase(candidate.optString("view").trim())&&
                club.equals(clubCode(candidate.optString("club"))))return candidate;
        }
        return null;
    }
    JSONObject byId(String id){
        for(JSONObject s:swings)if(id.equals(s.optString("id")))return s;
        return null;
    }
}
