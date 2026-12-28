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
    private final TextView status,saving;
    final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService requests=Executors.newFixedThreadPool(3);
    private int screen,previous,epoch,listing;
    private long revision=-1;
    String golfer="";
    int owner;
    boolean enabled,foreground;
    private boolean changing,choosing,expanded;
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
    private static final int ACCENT=0xffa23d1b;

    ReviewHub(MainActivity a,LinearLayout header,FrameLayout workspace,LinearLayout body){
        this.a=a;
        this.header=header;
        this.body=body;
        coach=new Coach(this);
        training=new Training(this);
        nav=a.line(true);
        nav.setPadding(a.dp(10),0,a.dp(10),a.dp(2));
        last=a.line(false);
        page=a.line(false);
        page.setBackgroundColor(PAPER);
        page.setClickable(true);
        page.setVisibility(View.GONE);
        workspace.addView(page);
        LinearLayout bar=a.line(true);
        bar.setPadding(a.dp(12),a.dp(3),a.dp(12),a.dp(3));
        bar.setBackgroundColor(INK);
        status=a.text("",12,PAPER);
        saving=a.text("",12,GREEN);
        a.add(bar,status,1,-2);
        bar.addView(saving);
        page.addView(bar);
        content=a.line(false);
        page.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        tabs();
    }
    private void tabs(){
        nav.removeAllViews();
        String[] labels={"Practice","Train","Swings","Coach"};
        int[] pages={0,TRAIN,1,2};
        for(int i=0;i<labels.length;i++){
            int target=pages[i];
            boolean current=screen==target||screen==3&&target==1;
            Button b=a.button(labels[i],current?INK:PAPER,()->show(target));
            b.setSelected(current);
            b.setPadding(a.dp(2),0,a.dp(2),0);
            b.setTextSize(13);
            a.add(nav,b,1,44);
        }
    }
    void capture(String state,String mode){
        status.setText(state);saving.setText(mode);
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
        for(View v:new View[]{header,nav,page.getChildAt(0)})v.setVisibility(on?View.GONE:View.VISIBLE);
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
        bg.setColor(INK);
        bg.setCornerRadius(a.dp(15));
        tile.setBackground(bg);
        tile.setPadding(a.dp(9),a.dp(5),a.dp(5),a.dp(5));
        LinearLayout summary=a.line(false);
        TextView label=caption("LAST SHOT  ·  "+String.format(Locale.US,"%02d",shot.optInt("number",1))+"  ·  "+shot.optString("club"));
        label.setTextColor(GREEN);
        summary.addView(label);
        summary.addView(a.text(stat(shot),13,PAPER));
        a.add(tile,summary,1,-2);
        if(reading!=null){
            tile.addView(a.button("Stats",GREEN,()->training.focusClip("")),a.dp(80),a.dp(46));
            tile.setOnClickListener(v->training.focusClip(""));
            a.add(last,tile,0,-2);
            return;
        }
        tile.addView(a.button("▶ Replay",GREEN,()->play(shot)),a.dp(82),a.dp(46));
        Button more=more(shot,revision);
        more.setBackgroundColor(INK);
        more.setTextColor(PAPER);
        tile.addView(more,a.dp(44),a.dp(46));
        tile.setOnClickListener(v->play(shot));
        a.add(last,tile,0,-2);
    }
    private void library(){
        int first=list==null?0:list.getFirstVisiblePosition();
        int top=list==null||list.getChildCount()==0?0:list.getChildAt(0).getTop();
        content.removeAllViews();
        LinearLayout controls=panel(),heading=a.line(true);
        a.add(heading,title(golfer+" · "+swings.size(),20),1,-2);
        heading.addView(a.button("Refresh",PAPER,this::refresh),a.dp(78),a.dp(46));
        heading.addView(a.button(choosing?"Done":"Select",INK,()->{
            choosing=!choosing;chosen.clear();library();
        }),a.dp(76),a.dp(46));
        controls.addView(heading);
        if(!notice.isEmpty())controls.addView(a.text(notice,13,ACCENT));
        if(swings.isEmpty()&&notice.isEmpty())controls.addView(a.text(revision<0?"Checking saved swings…":"Your saved videos and Google Drive archive will appear here.",15,MUTED));
        actions=a.line(false);
        controls.addView(actions);
        content.addView(controls);
        toolbar();
        list=new ListView(a);
        list.setDividerHeight(1);
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return swings.size();}
            public JSONObject getItem(int pos){return swings.get(pos);}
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
        if(rows.length==0){actions.addView(a.text("Select two swings to compare, or any number to manage.",13,MUTED));return;}
        if(rows.length==2&&!rows[0].optString("id").equals(rows[1].optString("id")))
            a.add(bar,a.button("Compare",GREEN,()->play(rows)),1,46);
        Button manage=a.button("Manage ("+rows.length+")",INK,()->{});
        manage.setOnClickListener(v->menu(v,rows,revision));
        a.add(bar,manage,1,46);
        actions.addView(bar);
    }
    private View row(JSONObject shot){
        String key=shot.optString("key");
        boolean onDevice=shot.optBoolean("onDevice",true);
        boolean pinned=shot.optBoolean("pinned");
        boolean archived=shot.optBoolean("archived");
        LinearLayout row=a.line(true);
        row.setPadding(a.dp(12),a.dp(8),a.dp(8),a.dp(8));
        boolean selected=chosen.containsKey(key);
        row.setBackgroundColor(selected?0xffe3f2c9:PAPER);
        TextView play=a.text(choosing?(selected?"☑":"☐"):(onDevice?"▶":"☁"),choosing?26:17,onDevice?INK:MUTED);
        play.setGravity(Gravity.CENTER);
        row.addView(play,a.dp(36),a.dp(48));
        LinearLayout details=a.line(false);
        String titleSuffix=(pinned?"   ★":"")+(shot.optBoolean("reference")&&!pinned?"   ★":"");
        details.addView(title(shot.optString("club")+titleSuffix,19));
        String storageNote=!onDevice?"  ·  In Google Drive":(pinned?"  ·  Pinned":"")+(archived?"  ·  In Drive":"");
        details.addView(a.text(date(shot)+storageNote,13,MUTED));
        details.addView(a.text(stat(shot),13,INK));
        if(shot.optInt("historyCount")>0)details.addView(caption("COACH   ·   "+shot.optInt("historyCount")));
        a.add(row,details,1,-2);
        if(!choosing)row.addView(more(shot,revision),a.dp(48),a.dp(48));
        row.setOnClickListener(v->{
            if(!choosing){
                if(onDevice)play(shot);
                else restoreFromCloud(shot,true);
                return;
            }
            if(selected)chosen.remove(key);else chosen.put(key,shot);
            toolbar();
            list.invalidateViews();
        });
        row.setContentDescription((choosing?(selected?"Deselect ":"Select "):(onDevice?"Replay ":"Download from cloud "))+shot.optString("club")+"  "+date(shot)+"  "+stat(shot));
        return row;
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
