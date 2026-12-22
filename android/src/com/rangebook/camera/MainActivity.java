package com.rangebook.camera;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class MainActivity extends Activity implements Capture.Events, Square.Events, TextureView.SurfaceTextureListener {
    static final int INK=0xff103a29, PAPER=0xfffaf7ee, GREEN=0xffd6f879, MUTED=0xff557266;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HandlerThread cameraThread=new HandlerThread("camera");
    private Handler camera;
    private static final ExecutorService files=Executors.newSingleThreadExecutor();
    private static final ExecutorService uploads=Executors.newSingleThreadExecutor();
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private final ExecutorService frames=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private volatile String host;
    PhoneLibrary phone;
    AppUpdates updates;
    private PhoneSettings phoneSettings;
    boolean local(){return PhoneLibrary.LOCAL.equals(host);}
    boolean activeScreen(){return foreground&&!isFinishing()&&!isDestroyed();}
    void updateBadge(){
        update.setVisibility(updates.available()||(!local()&&version>Defaults.BUILD)?View.VISIBLE:View.GONE);
    }
    void localProfile(int id){
        if(recording())stop();
        prefs.edit().putInt("phoneProfile",id).apply();
        restore();
        refresh();
    }
    void localChanged(){hub.refresh();localStatus();}
    void localStatus(){sync.setText("On this phone   ·   "+phone.count()+" / "+phone.limit()+" videos   ·   Settings");}
    void accountOptions(){
        phoneSettings.verify(()->new PlanMenu(this,()->{if(!isDestroyed())hub.accountChanged();}).show());
    }
    private File folder;
    private boolean foreground,previewBusy,ready,askingPermission;
    private int physical=-1,version,lookup,clipCount,remaining;
    private boolean auto,finishThenStop;
    private String session;
    private final ArrayList<JSONObject> golfers=new ArrayList<>();
    private List<Capture.Mode> modes=new ArrayList<>();
    private Capture.Mode mode;
    private Capture active;
    private Square square;
    private OrientationEventListener orientation;
    private TextureView texture;
    private FrameLayout stage;
    private ScrollView tools;
    private LinearLayout body;
    private ReviewHub hub;
    private TextToSpeech speech;
    private boolean voiceReady;
    private boolean shortSquare(){return prefs.getBoolean("shortSquare",true);}
    private String golfer(){return owner()==0?"Choose golfer":golfers.get(golferIndex).optString("name");}
    void voice(){
        if(speech!=null){speech.stop();speech.shutdown();speech=null;}
        voiceReady=false;
        if(!prefs.getBoolean("speak",false))return;
        speech=new TextToSpeech(this,status->main.post(()->{
            if(speech==null||isDestroyed())return;
            Set<android.speech.tts.Voice> voices=status==TextToSpeech.SUCCESS?speech.getVoices():null;
            if(voices!=null){
                for(android.speech.tts.Voice v:voices){
                    if(!v.isNetworkConnectionRequired()&&v.getLocale().getLanguage().equals("en")&&
                        !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)&&
                        speech.setVoice(v)==TextToSpeech.SUCCESS){voiceReady=true;return;}
                }
            }
            message("Install an offline English voice for shot feedback.");
        }));
    }
    private Button start,save,connect,profile,format,view,club,settings,update;
    private CheckBox share,autoReplay;
    private TextView rate,info,sync,ble,empty;
    private int golferIndex,clubIndex,viewIndex;
    private final String[] views={"Down the line","Face on","Other"};
    final String[] clubs={"Driver","3 wood","5 wood","7 wood","4 iron","5 iron","6 iron","7 iron","8 iron","9 iron","Pitching wedge","Sand wedge","Lob wedge","Putter"};

    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout line(boolean horizontal){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }
    TextView text(String label,int size,int color){
        TextView item=new TextView(this);
        item.setText(label);
        item.setTextSize(size);
        item.setTextColor(color);
        item.setPadding(dp(4),dp(3),dp(4),dp(3));
        return item;
    }
    Button button(String title,int color,Runnable action){
        Button b=new Button(this);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium",0));
        b.setText(title);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(7),dp(3),dp(7),dp(3));
        b.setTextColor(color==INK?PAPER:INK);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        if(color==Color.WHITE)bg.setStroke(dp(1),0xffdae1d6);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x30729c65),bg,null));
        b.setOnClickListener(v->action.run());
        return b;
    }
    void add(LinearLayout parent,View v,float weight,int height){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(weight>0?0:-1,height<0?height:dp(height),weight);
        p.setMargins(dp(3),dp(3),dp(3),dp(3));
        parent.addView(v,p);
    }
    void pair(LinearLayout parent,View a,View b){
        LinearLayout l=line(true);
        add(l,a,1,48);
        add(l,b,1,48);
        parent.addView(l);
    }
    private void layout(){
        LinearLayout root=line(false);
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            Insets pad=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            root.setPadding(pad.left,pad.top,pad.right,pad.bottom);
            return insets;
        });
        LinearLayout header=line(true);
        header.setPadding(dp(12),0,dp(12),0);
        ImageView icon=new ImageView(this);
        icon.setImageResource(R.drawable.flag);
        header.addView(icon,dp(36),dp(36));
        TextView brand=text("Rangebook",22,INK);
        brand.setTypeface(Typeface.SERIF,Typeface.BOLD);
        brand.setLetterSpacing(-.04f);
        add(header,brand,1,-2);
        update=button("Update",GREEN,()->{
            if(updates.available())updates.check();else browse("/Rangebook.apk");
        });
        updateBadge();
        header.addView(update,dp(72),dp(40));
        settings=button("Settings",PAPER,this::configure);
        header.addView(settings,dp(84),dp(44));
        root.addView(header,-1,dp(53));
        body=line(false);
        FrameLayout workspace=new FrameLayout(this);
        workspace.addView(body);
        hub=new ReviewHub(this,header,workspace,body);
        root.addView(hub.nav,-1,dp(52));
        root.addView(workspace,new LinearLayout.LayoutParams(-1,0,1));
        stage=new FrameLayout(this);
        stage.setBackgroundColor(0xff0b251e);
        texture=new TextureView(this);
        texture.setSurfaceTextureListener(this);
        stage.addView(texture);
        empty=text("Set the phone on a stable surface.\nLeave space above the club and below the ball.",15,PAPER);
        empty.setGravity(Gravity.CENTER);
        stage.addView(empty,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        rate=text("CAMERA OFF",13,GREEN);
        rate.setBackgroundColor(0xb510332a);
        rate.setPadding(dp(13),dp(8),dp(13),dp(8));
        stage.addView(rate,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        tools=new ScrollView(this);
        LinearLayout panel=line(false);
        panel.setPadding(dp(12),dp(6),dp(12),dp(6));
        tools.addView(panel);
        panel.addView(hub.training.prompt);
        panel.addView(hub.last);
        profile=button("Choose golfer",Color.WHITE,this::selectGolfer);
        club=button(clubs[clubIndex]+"  ▾",Color.WHITE,()->chooseClub(()->{}));
        view=button(views[viewIndex]+"  ▾",Color.WHITE,()->choose("Camera angle",views,viewIndex,i->{
            viewIndex=i;view.setText(views[i]+"  ▾");prefs.edit().putInt("angle",i).apply();
        }));
        format=button("Lens & frame rate  ▾",Color.WHITE,this::selectCamera);
        pair(panel,profile,club);
        pair(panel,view,format);
        start=button("Start camera",INK,this::toggle);
        connect=button("Connect Square",Color.WHITE,this::connectSquare);
        pair(panel,start,connect);
        ble=text(local()?"Use Square with or without video.":"Connect Square for hands-free auto-save.",12,MUTED);
        panel.addView(ble);
        save=button("Save manually",GREEN,()->shot(null,clubIndex,left()));
        save.setTextSize(17);
        add(panel,save,0,50);
        autoReplay=new CheckBox(this);
        autoReplay.setText(local()?"Auto replay after saving":"Auto replay after upload");
        autoReplay.setTextSize(14);
        autoReplay.setTextColor(INK);
        autoReplay.setChecked(prefs.getBoolean("autoReplay",false));
        autoReplay.setOnCheckedChangeListener((b,on)->{
            prefs.edit().putBoolean("autoReplay",on).apply();
            hub.cancelPendingReplay();
        });
        panel.addView(autoReplay,-1,dp(48));
        share=new CheckBox(this);
        share.setText("Share preview on this Rangebook network");
        share.setTextSize(13);
        share.setTextColor(INK);
        share.setOnCheckedChangeListener((b,on)->{
            main.removeCallbacks(viewfinder);
            if(on)main.post(viewfinder);
        });
        panel.addView(share,-1,dp(42));
        if(local())share.setVisibility(View.GONE);
        info=text("Manual saves include 10 seconds either side. Wait for Ready.",13,INK);
        panel.addView(info);
        sync=text("",12,MUTED);
        sync.setOnClickListener(v->{if(local())configure();else refresh();});
        sync.setPadding(dp(4),dp(7),dp(4),dp(8));
        panel.addView(sync);
        body.addView(stage);
        body.addView(tools);
        resize();
        setContentView(root);
        controls();
    }

    private void resize(){
        boolean wide=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        stage.setLayoutParams(new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        int height=Math.min(416,(int)(getResources().getConfiguration().screenHeightDp*.54f));
        tools.setLayoutParams(new LinearLayout.LayoutParams(wide?dp(Math.min(363,getResources().getConfiguration().screenWidthDp/2)):-1,wide?-1:dp(height)));
        stage.post(this::fit);
        hub.resize();
    }
    @Override public void onConfigurationChanged(Configuration configuration){
        super.onConfigurationChanged(configuration);
        resize();
    }
    private void fit(){
        if(mode==null||stage.getWidth()<1||stage.getHeight()<1)return;
        int rotation=getDisplay().getRotation()*90;
        boolean swap=(mode.sensor-rotation)%180!=0;
        int w=swap?mode.size.getHeight():mode.size.getWidth();
        int h=swap?mode.size.getWidth():mode.size.getHeight();
        float scale=Math.min(stage.getWidth()/(float)w,stage.getHeight()/(float)h);
        int width=Math.round(w*scale),height=Math.round(h*scale);
        texture.setLayoutParams(new FrameLayout.LayoutParams(width,height,Gravity.CENTER));
        // TextureView applies the sensor transform, but the display rotation is ours.
        Matrix matrix=new Matrix();
        if(rotation%180!=0)matrix.setScale(height/(float)width,width/(float)height,width/2f,height/2f);
        matrix.postRotate(-rotation,width/2f,height/2f);
        texture.setTransform(matrix);
    }
    public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){fit();}
    public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
    public void onSurfaceTextureUpdated(SurfaceTexture s){}
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){stop();return true;}

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("studio",MODE_PRIVATE);
        updates=new AppUpdates(this,prefs);
        phone=PhoneLibrary.get(this);
        phoneSettings=new PhoneSettings(this,prefs);
        host=prefs.getBoolean("useStudio",false)?prefs.getString("host",Defaults.URL):PhoneLibrary.LOCAL;
        folder=new File(getFilesDir(),"swings");
        folder.mkdirs();
        clubIndex=prefs.getInt("club",0);
        viewIndex=prefs.getInt("angle",0);
        cameraThread.start();
        camera=new Handler(cameraThread.getLooper());
        orientation=new OrientationEventListener(this){
            public void onOrientationChanged(int angle){
                if(angle==ORIENTATION_UNKNOWN)return;
                int nearest=((angle+45)/90*90)%360;
                if(Math.abs((angle-nearest+540)%360-180)<32)physical=nearest;
            }
        };
        layout();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::goBack);
        voice();
        restore();
        if(!prefs.contains("useStudio")||local()&&golfers.isEmpty())phoneSettings.welcome();
        else if(host.isEmpty())configure();
    }
    private void goBack(){if(!hub.back())finish();}
    @Override public void onBackPressed(){goBack();}
    public void onResume(){
        super.onResume();
        foreground=true;
        orientation.enable();
        hub.resume();
        if(!host.isEmpty()&&prefs.contains("useStudio"))refresh();
        updates.resume();
    }
    public void onPause(){
        foreground=false;
        orientation.disable();
        hub.pause();
        if(speech!=null)speech.stop();
        if(!askingPermission)stop();
        super.onPause();
    }
    public void onStop(){
        stop();
        super.onStop();
    }
    public boolean onKeyDown(int key,KeyEvent event){
        if(active!=null && owner()>0 && (key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN)){
            if(event.getRepeatCount()==0 && save.isEnabled())shot(null,clubIndex,left());
            return true;
        }
        return super.onKeyDown(key,event);
    }
    public void onDestroy(){
        main.removeCallbacksAndMessages(null);
        hub.close();
        if(speech!=null)speech.shutdown();
        cameraThread.quitSafely();
        network.shutdown();
        frames.shutdown();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request,int result,Intent intent){
        super.onActivityResult(request,result,intent);
        phoneSettings.result(request,result,intent);
    }
    void configure(){
        if(local())phoneSettings.show();else studioSettings();
    }
    private void studioSettings(){
        EditText url=new EditText(this);
        url.setHint("https://your-server");
        url.setText(host);
        url.setSingleLine();
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout form=line(false);
        form.setPadding(dp(20),dp(8),dp(20),0);
        add(form,button("Switch to phone library",GREEN,()->phoneSettings.choosePhone()),0,48);
        form.addView(text("Studio uses a separate library. Phone recordings stay on this device.",13,MUTED));
        form.addView(text("Rangebook HTTPS address",14,MUTED));
        form.addView(url);
        CheckBox longer=new CheckBox(this),spoken=new CheckBox(this);
        longer.setText("Long Square clips · 10 s each side");
        longer.setChecked(!shortSquare());
        spoken.setText("Speak Square shots · offline English");
        spoken.setChecked(prefs.getBoolean("speak",false));
        form.addView(longer);
        form.addView(text("Default Square clips include 3 s before and after. Manual saves always use 10 s.",13,MUTED));
        form.addView(spoken);
        form.addView(text("Build "+Defaults.BUILD+"   ·   "+Studio.pending(folder).length+" queued\nClips go to the selected golfer. Starting another app stops the camera.",13,MUTED));
        if(version>Defaults.BUILD)add(form,button("Studio update · "+version,GREEN,()->browse("/Rangebook.apk")),0,48);
        updates.settings(form);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Your studio").setView(scroll)
            .setPositiveButton("Save & connect",(d,i)->{
                try{
                    String selected=Studio.origin(url.getText().toString());
                    boolean voiceChanged=spoken.isChecked()!=prefs.getBoolean("speak",false);
                    prefs.edit().putBoolean("shortSquare",!longer.isChecked()).putBoolean("speak",spoken.isChecked()).apply();
                    if(voiceChanged)voice();
                    if(active!=null)active.shortSquare=square!=null&&shortSquare();
                    if(!selected.equals(host)){
                        stop();
                        host=selected;
                        golfers.clear();
                        prefs.edit().putString("host",host).remove("roster").remove("profile").apply();
                        version=0;
                        updateBadge();
                        controls();
                    }
                    refresh();
                }catch(Exception e){message("Enter an HTTPS server address without a path.");}
            }).setNegativeButton("Cancel",null).setNeutralButton("Open web app",(d,i)->browse("/")).show();
    }
    private void browse(String path){
        if(host.isEmpty())return;
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(host+path)));}
        catch(ActivityNotFoundException e){message("Open the Rangebook website in your browser.");}
    }
    private void restore(){
        try{
            JSONArray array=local()?phone.profiles():new JSONArray(prefs.getString("roster","[]"));
            int previous=prefs.getInt(local()?"phoneProfile":"profile",-1);
            golfers.clear();
            golferIndex=0;
            for(int i=0;i<array.length();i++){
                JSONObject obj=array.getJSONObject(i);
                golfers.add(obj);
                if(obj.getInt("id")==previous)golferIndex=i;
            }
            controls();
        }catch(Exception ignored){}
    }
    private int owner(){return golfers.isEmpty()?0:golfers.get(golferIndex).optInt("id");}
    public boolean left(){return !golfers.isEmpty()&&"LH".equals(golfers.get(golferIndex).optString("hand"));}
    public int club(){return clubIndex;}
    boolean recording(){return active!=null||square!=null;}
    boolean squareConnected(){return square!=null;}
    boolean autoReplayReady(){
        return foreground&&active!=null&&remaining==0&&!finishThenStop&&autoReplay.isChecked()&&hasWindowFocus();
    }
    void chooseClub(Runnable done){
        choose("Club in hand",clubs,clubIndex,i->{
            clubIndex=i;
            club.setText(clubs[i]+"  ▾");
            prefs.edit().putInt("club",i).apply();
            done.run();
        });
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(hub!=null)hub.touch(event.getActionMasked());
        return super.dispatchTouchEvent(event);
    }
    private void refresh(){
        if(local()){
            files.execute(()->{
                try{
                    phone.recover();
                    main.post(()->{if(!isDestroyed()&&local())localChanged();});
                }catch(Exception e){message("A local save needs attention. Free space and reopen Rangebook.");}
            });
            return;
        }
        String origin=host;
        if(origin.isEmpty()){configure();return;}
        int token=++lookup;
        sync.setText("Connecting to studio…");
        network.execute(()->{
            try{
                JSONObject reply=Studio.status(origin);
                String roster=reply.getJSONArray("profiles").toString();
                main.post(()->{
                    if(token!=lookup||isDestroyed())return;
                    prefs.edit().putString("roster",roster).apply();
                    version=reply.optInt("versionCode");
                    updateBadge();
                    if(active==null)restore();
                    hub.refresh();
                    sync.setText("Studio connected   ·   Tap to refresh");
                    retry();
                });
            }catch(Exception e){
                main.post(()->{
                    if(token==lookup)sync.setText("Offline   ·   "+Studio.pending(folder).length+" queued   ·   Tap to retry");
                });
            }
        });
    }
    interface Selection{void select(int i);}
    void choose(String title,String[] labels,int selected,Selection listener){
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels,selected,(d,i)->{
            d.dismiss();listener.select(i);
        }).setNegativeButton("Cancel",null).show();
    }
    private void selectGolfer(){
        if(golfers.isEmpty()){configure();return;}
        String[] names=new String[golfers.size()+(local()?1:0)];
        if(local())names[names.length-1]="+ Add golfer";
        for(int i=0;i<names.length;i++)names[i]=golfers.get(i).optString("name")+"  ·  "+golfers.get(i).optString("hand");
        choose("Golfer",names,golferIndex,i->{
            if(local()&&i==golfers.size()){phoneSettings.golfer(null);return;}
            if(golferIndex!=i && recording())stop();
            golferIndex=i;
            prefs.edit().putInt(local()?"phoneProfile":"profile",owner()).apply();
            controls();
            hub.refresh();
        });
    }
    private boolean permission(String permission){return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;}
    private boolean discover(int request){
        if(!permission(Manifest.permission.CAMERA)){
            askingPermission=square!=null;
            requestPermissions(new String[]{Manifest.permission.CAMERA},request);
            return false;
        }
        try{
            if(modes.isEmpty()){
                modes=Capture.modes(getSystemService(CameraManager.class));
                if(modes.isEmpty())throw new IllegalStateException();
                mode=modes.get(0);
                for(Capture.Mode m:modes)if(key(m).equals(prefs.getString("mode","")))mode=m;
                controls();
            }
            return true;
        }catch(Exception e){message("No supported camera available. Close other camera apps.");return false;}
    }
    private String key(Capture.Mode m){return m.id+"/"+m.size+"/"+m.fps();}
    private void selectCamera(){
        if(!discover(2))return;
        ArrayList<String> lenses=new ArrayList<>();
        for(Capture.Mode m:modes)if(!lenses.contains(m.lens))lenses.add(m.lens);
        choose("Camera lens",lenses.toArray(new String[0]),lenses.indexOf(mode.lens),i->{
            ArrayList<Capture.Mode> options=new ArrayList<>();
            for(Capture.Mode m:modes)if(m.lens.equals(lenses.get(i)))options.add(m);
            String[] labels=new String[options.size()];
            for(int j=0;j<labels.length;j++)labels[j]=options.get(j).label();
            choose("Recording mode",labels,options.indexOf(mode),j->{
                mode=options.get(j);
                prefs.edit().putString("mode",key(mode)).apply();
                info.setText(mode.lens+"   ·   "+mode.label());
                controls();fit();
            });
        });
    }
    public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        askingPermission=false;
        for(int result:grants)if(result!=PackageManager.PERMISSION_GRANTED){
            message(code==3?"Allow Nearby devices to use Square.":"Allow camera access in Android Settings.");return;
        }
        if(grants.length==0)return;
        main.post(()->{
            if(code==3)connectSquare();
            else if(code==2)selectCamera();
            else toggle();
        });
    }
    private void controls(){
        boolean running=active!=null;
        if(running)active.shortSquare=square!=null&&shortSquare();
        hub.identity(host,owner(),golfer());
        hub.capture(!running&&square!=null?ble.getText().toString():running?(square==null?"Camera on":ble.getText().toString()):"Camera off",remaining>0?"Saving · "+remaining+"s":auto?(running?"Auto-save on":"Readings only"):running?"Manual":"");
        profile.setText((owner()==0?"Choose golfer":golfers.get(golferIndex).optString("name"))+"  ▾");
        start.setText(finishThenStop?"Stop now":running?"Stop camera":"Start camera");
        format.setEnabled(!running);
        if(mode!=null)format.setText((mode.front?"Front ":"Rear ")+mode.id+"  ·  "+mode.fps()+" fps  ▾");
        save.setEnabled(running&&ready&&owner()>0&&square==null&&remaining==0);
        save.setText(remaining>0?(finishThenStop?"Stopping after save":"Saving swing")+"  ·  "+remaining+"s left":
            square!=null?(auto?(running?"Square auto-save on":"Recording launch data only"):"Connecting to Square…"):"Save manually");
        save.setAlpha(save.isEnabled()||remaining>0||square!=null?1:.55f);
        connect.setEnabled((local()||running)&&owner()>0&&!finishThenStop);
        connect.setAlpha(connect.isEnabled()?1:.55f);
        share.setEnabled(running&&owner()>0);
        empty.setVisibility(running?View.GONE:View.VISIBLE);
        texture.setAlpha(running?1:0);
        if(!running){
            rate.setText(square==null?"CAMERA OFF":"SQUARE   ·   READINGS ONLY");
            empty.setText(square!=null?"Launch data only\nStart the camera to add swing videos.":
                local()?"Connect Square for launch data.\nStart the camera to include swing videos.":
                "Set the phone on a stable surface.\nLeave space above the club and below the ball.");
        }
    }
    private static String id(){return UUID.randomUUID().toString().replace("-","");}
    private void toggle(){
        if(active!=null){
            if(remaining>0&&!finishThenStop){
                finishThenStop=true;
                if(square!=null)square.stop("Finishing the current recording");
                info.setText("Keep the app open. Stop now saves a shorter clip.");
                controls();
            }else stop();
            return;
        }
        if(local()&&owner()==0){phoneSettings.welcome();return;}
        if(!discover(1))return;
        if(!foreground||!texture.isAvailable()){message("Wait for the preview, then retry.");return;}
        fit();
        session=id();
        ready=false;
        rate.setText("Starting…");
        info.setText(owner()==0?"Connect to your studio before saving.":square!=null?"Wait for Ready. Each Square shot will save a video.":"Wait for Ready. Connect Square or save with a volume key.");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Capture c=new Capture(mode,camera,files,local()?phone.folder:folder,this);
        SurfaceTexture surface=texture.getSurfaceTexture();
        active=c;
        controls();
        camera.post(()->c.open(getSystemService(CameraManager.class),surface));
    }
    private void stop(){
        hub.cancelPendingReplay();
        finishThenStop=false;
        remaining=0;
        if(square!=null)square.stop("Square disconnected");
        Capture c=active;
        active=null;
        ready=false;
        if(c!=null)camera.post(c::close);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(share!=null){share.setChecked(false);controls();}
    }
    public void state(Capture c,String text,boolean canSave,int seconds){
        main.post(()->{
            if(c!=active)return;
            rate.setText(text);
            if(finishThenStop && seconds==0){stop();return;}
            if(canSave!=ready||seconds!=remaining){ready=canSave;remaining=seconds;controls();}
        });
    }
    public void failed(Capture c,String text){
        main.post(()->{if(c==active){stop();message(text);}});
    }
    public void message(String text){main.post(()->info.setText(text));}
    private void connectSquare(){
        if(square!=null){square.stop("Square disconnected");return;}
        if(!permission(Manifest.permission.BLUETOOTH_CONNECT)||!permission(Manifest.permission.BLUETOOTH_SCAN)){
            askingPermission=true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT},3);
            return;
        }
        if(active==null){
            if(!local()){message("Start the camera first.");return;}
            session=id();clipCount=0;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        square=new Square(this,this);
        square.scan();
    }
    public void bluetooth(String text,boolean connected){
        if(!connected){
            if(active!=null&&active.shortSquare)ready=false;
            square=null;
            if(active==null)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        auto=connected&&(text.equals("Waiting for ball")||text.equals("Square ready")||
            text.equals("Square rearming…")||auto);
        ble.setText(text);
        connect.setText(connected?"Disconnect":"Connect Square");
        if(auto&&clipCount==0&&remaining==0)info.setText(active==null?"Launch readings count toward training. No video is being saved.":"Each shot saves automatically. Keep the camera open.");
        controls();
    }
    public void shot(JSONObject reading,int selected,boolean hand){
        Capture c=active;
        if(owner()==0||finishThenStop||reading==null&&square!=null)return;
        if(c==null&&(!local()||square==null||reading==null))return;
        boolean low=folder.getUsableSpace()<192L*1024*1024;
        if(low&&(reading==null||!local())){message("Low phone storage. Free space before saving.");return;}
        if(reading!=null){
            info.setText("Square detected a shot. Keep the app open while saving.");
            if(voiceReady&&speech!=null)speech.speak(String.format(Locale.US,
                "Ball speed %.1f miles per hour. Launch %.1f degrees.",reading.optDouble("speed")/.44704,reading.optDouble("vla")),
                TextToSpeech.QUEUE_FLUSH,null,"shot");
        }
        try{
            JSONObject meta=new JSONObject().put("id",id()).put("session",session)
                .put("at",OffsetDateTime.now().toString()).put("club",Square.CLUBS[selected])
                .put("hand",hand?"LH":"RH").put("view",views[viewIndex]).put("reading",reading)
                .put("owner",owner()).put("host",host);
            if(c==null||low){
                files.execute(()->{
                    try{
                        phone.reading(meta);
                        main.post(()->{
                            if(!isDestroyed()&&owner()==meta.optInt("owner")){
                                info.setText(low?"Low storage. Saved launch readings only.":"Square reading saved on phone.");
                                localChanged();
                            }
                        });
                    }catch(Exception e){message("Unable to save launch data. Check phone storage.");}
                });
                return;
            }
            int degrees=physical>=0?physical:(360-getDisplay().getRotation()*90)%360;
            boolean brief=reading!=null&&shortSquare();
            meta.put("window",brief?3:10);
            camera.post(()->c.save(meta,degrees,brief));
        }catch(Exception e){message("Couldn’t prepare swing.");}
    }
    public void saved(File file,JSONObject meta){
        try{
            boolean onPhone=PhoneLibrary.LOCAL.equals(meta.optString("host"));
            if(onPhone)phone.saved(file,meta);
            else Studio.queue(file,meta);
            main.post(()->{
                if(isDestroyed())return;
                double before=meta.optDouble("lead"),after=meta.optDouble("tail");
                if(!host.equals(meta.optString("host"))||owner()!=meta.optInt("owner")){if(!onPhone)retry();return;}
                if(session!=null&&session.equals(meta.optString("session"))&&active!=null&&autoReplay.isChecked())
                    hub.captured(meta.optString("id"),before);
                int goal=meta.optInt("window",10);
                info.setText((meta.has("reading")?"Square":"Manual")+" #"+(++clipCount)+" saved  ·  "+
                     String.format(Locale.US,"%.1fs before / %.1fs after",before,after)+
                     (before<goal||after<goal?" (short)":""));
                if(onPhone)localChanged();else retry();
            });
        }catch(Exception e){message(local()?"Couldn’t index this clip. Check storage and reopen the app.":"Video saved privately but couldn’t queue. Check phone storage.");}
    }
    private void retry(){
        String origin=host;
        if(local()||Studio.pending(folder).length==0)return;
        sync.setText("Uploading to studio…");
        uploads.execute(()->{
            try{Studio.send(folder,origin);}catch(Exception ignored){}
            int count=Studio.pending(folder).length;
            main.post(()->{
                if(!host.equals(origin)||isDestroyed())return;
                hub.refresh();
                sync.setText(count==0?"Synced   ·   Tap to refresh":count+" queued on phone   ·   Tap to retry");
                main.removeCallbacks(retryLater);
                if(count>0 && foreground)main.postDelayed(retryLater,30000);
            });
        });
    }
    private final Runnable retryLater=()->{if(foreground)retry();};
    private final Runnable viewfinder=new Runnable(){
        public void run(){
            if(!share.isChecked()||active==null)return;
            main.postDelayed(this,1000);
            if(!foreground||previewBusy||!ready||!texture.isAvailable()||texture.getWidth()<1||texture.getHeight()<1)return;
            float scale=480f/Math.max(texture.getWidth(),texture.getHeight());
            Bitmap bitmap=texture.getBitmap(Math.max(1,Math.round(texture.getWidth()*scale)),
                                             Math.max(1,Math.round(texture.getHeight()*scale)));
            if(bitmap==null)return;
            previewBusy=true;
            String origin=host;
            int profileId=owner();
            frames.execute(()->{
                try{
                    ByteArrayOutputStream data=new ByteArrayOutputStream();
                    bitmap.compress(Bitmap.CompressFormat.JPEG,62,data);
                    Studio.preview(origin,profileId,data.toByteArray());
                }catch(Exception e){message("Preview offline. Check Wi-Fi.");}
                finally{bitmap.recycle();main.post(()->previewBusy=false);}
            });
        }
    };
}
