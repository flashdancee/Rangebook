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
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class MainActivity extends Activity implements Capture.Events, LaunchMonitor.Events, TextureView.SurfaceTextureListener {
    static final int PAPER=0xff0b1310, SURFACE=0xff13201b, SURFACE2=0xff1b2d26, BORDER=0xff263d33,
        INK=0xfff2f6f3, MUTED=0xff8fa89c, GREEN=0xffc8f558, DARK_TXT=0xff0b1310,
        EMERALD=0xff1d4f3a, BADGE_BG=0xff193428, AMBER=0xfff5b841, WARN=0xffff8c66;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HandlerThread cameraThread=new HandlerThread("camera");
    private Handler camera;
    static final ExecutorService files=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    PhoneLibrary phone;
    AppUpdates updates;
    private PhoneSettings phoneSettings;
    boolean activeScreen(){return foreground&&!isFinishing()&&!isDestroyed();}
    void updateBadge(){
        update.setVisibility(updates.available()?View.VISIBLE:View.GONE);
    }
    void localProfile(int id){
        if(cameraRunning())stopCameraOnly();
        prefs.edit().putInt("phoneProfile",id).apply();
        restore();
        refresh();
    }
    void localChanged(){hub.refresh();localStatus();}
    void localStatus(){
        int pinned=phone.pinnedCount();
        String status=phone.count()+" / "+phone.limit()+" on phone";
        if(pinned>0)status+="  ·  "+pinned+" pinned";
        if(phone.drive.configured()){
            int pending=phone.pendingArchiveCount();
            status+="  ·  "+(phone.drive.isSyncing()?"Syncing Drive…":pending>0?pending+" pending Drive":"Drive synced");
        }
        sync.setText(status+"   ·   Settings");
    }
    void syncCloud(boolean manual){
        if(!phone.drive.configured()){
            if(manual)Toast.makeText(this,"Connect Google Drive in Settings first.",Toast.LENGTH_SHORT).show();
            return;
        }
        phone.drive.sync(phone,manual,(uploaded,rem,error)->main.post(()->{
            if(isDestroyed())return;
            if(uploaded>0)hub.refresh();
            localStatus();
            if(manual){
                if(error!=null)Toast.makeText(this,error,Toast.LENGTH_LONG).show();
                else if(uploaded>0)Toast.makeText(this,"Backed up "+uploaded+" video"+(uploaded==1?"":"s")+" to Google Drive.",Toast.LENGTH_LONG).show();
                else Toast.makeText(this,"All local videos are already backed up to Google Drive.",Toast.LENGTH_SHORT).show();
            }
        }));
        localStatus();
    }
    private static final int VOICE_INPUT=804, MIC_PERMISSION=4;
    private java.util.function.Consumer<String> speechCallback;
    private String pendingSpeechPrompt, pendingSpeechExisting;
    void geminiOptions(){
        phoneSettings.verify(()->phoneSettings.geminiDialog(()->{if(!isDestroyed())hub.accountChanged();}));
    }
    void listenForSpeech(String prompt,String existing,java.util.function.Consumer<String> onResult){
        if(!permission(Manifest.permission.RECORD_AUDIO)){
            pendingSpeechPrompt=prompt;
            pendingSpeechExisting=existing;
            speechCallback=onResult;
            askingPermission=monitor!=null||active!=null;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_PERMISSION);
            return;
        }
        new VoiceDictation(this,existing,onResult).show(prompt);
    }
    void fallbackSpeechIntent(String prompt,String existing,java.util.function.Consumer<String> onResult){
        Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault());
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT,prompt);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,6000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,5000L);
        try{
            speechCallback=text->onResult.accept(existing==null||existing.trim().isEmpty()?text:existing.trim()+". "+text);
            startActivityForResult(intent,VOICE_INPUT);
        }catch(ActivityNotFoundException e){
            speechCallback=null;
            Toast.makeText(this,"Voice-to-text is unavailable on this device. Install Google Speech Services.",Toast.LENGTH_LONG).show();
        }
    }
    private boolean foreground,ready,askingPermission;
    private int physical=-1,clipCount,remaining;
    private boolean auto,finishThenStop;
    private String session;
    private final ArrayList<JSONObject> golfers=new ArrayList<>();
    private List<Capture.Mode> modes=new ArrayList<>();
    private Capture.Mode mode;
    private Capture active;
    private LaunchMonitor monitor;
    private int lmBatt=-1;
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
    private Button start,save,profile,format,view,club,settings,update;
    private TextView camChip,sqChip;
    private CheckBox autoReplay;
    private TextView rate,info,sync,ble,empty;
    private int golferIndex,clubIndex,viewIndex;
    private final String[] views={"Down the line","Face on","Other"};
    final String[] clubs={"Driver","3 wood","5 wood","7 wood","4 iron","5 iron","6 iron","7 iron","8 iron","9 iron","Pitching wedge","Gap wedge","Sand wedge","Lob wedge","Putter"};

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
        b.setTypeface(Typeface.create("sans-serif-medium",color==GREEN?Typeface.BOLD:Typeface.NORMAL));
        b.setText(title);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(9),dp(3),dp(9),dp(3));
        int fill,stroke=0,txt;
        if(color==GREEN){
            fill=GREEN;txt=DARK_TXT;
        }else if(color==INK){
            fill=EMERALD;stroke=0xff2e7657;txt=INK;
        }else if(color==Color.WHITE||color==SURFACE2){
            fill=SURFACE2;stroke=BORDER;txt=INK;
        }else if(color==PAPER){
            fill=SURFACE;stroke=BORDER;txt=0xffb4c9be;
        }else if(color==BADGE_BG){
            fill=BADGE_BG;stroke=0xff2c5c46;txt=GREEN;
        }else{
            fill=color;stroke=BORDER;txt=INK;
        }
        b.setTextColor(txt);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(13));
        if(stroke!=0)bg.setStroke(dp(1),stroke);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x38c8f558),bg,null));
        b.setOnClickListener(v->action.run());
        return b;
    }
    TextView chip(String label,boolean active,Runnable action){
        TextView tv=text(label,11,active?GREEN:MUTED);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(8),dp(4),dp(8),dp(4));
        styleChip(tv,active);
        if(action!=null)tv.setOnClickListener(v->action.run());
        return tv;
    }
    void styleChip(TextView tv,boolean active){
        tv.setTextColor(active?GREEN:MUTED);
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(active?BADGE_BG:SURFACE);
        bg.setStroke(dp(1),active?0xff2e6b4f:BORDER);
        tv.setBackground(bg);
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
        header.setPadding(dp(12),dp(4),dp(10),dp(4));
        header.setBackgroundColor(PAPER);
        ImageView icon=new ImageView(this);
        icon.setImageResource(R.drawable.flag);
        GradientDrawable iconBg=new GradientDrawable();
        iconBg.setCornerRadius(dp(8));
        iconBg.setColor(SURFACE);
        icon.setBackground(iconBg);
        icon.setClipToOutline(true);
        header.addView(icon,dp(30),dp(30));
        TextView brand=text("Rangebook",20,INK);
        brand.setTypeface(Typeface.SERIF,Typeface.BOLD);
        brand.setLetterSpacing(-.03f);
        add(header,brand,1,-2);
        camChip=chip("○ Cam",false,this::toggle);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,-2);
        cp.setMargins(0,0,dp(5),0);
        header.addView(camChip,cp);
        sqChip=chip("○ LM",false,this::openConnectivity);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-2,-2);
        sp.setMargins(0,0,dp(6),0);
        header.addView(sqChip,sp);
        update=button("Update",GREEN,()->updates.check());
        update.setTextSize(12);
        updateBadge();
        header.addView(update,dp(64),dp(34));
        settings=button("⚙",SURFACE2,this::configure);
        settings.setTextSize(17);
        settings.setContentDescription("Settings");
        header.addView(settings,dp(40),dp(36));
        root.addView(header,-1,dp(48));
        body=line(false);
        FrameLayout workspace=new FrameLayout(this);
        workspace.addView(body);
        hub=new ReviewHub(this,header,workspace,body);
        root.addView(workspace,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(hub.nav,-1,dp(64));
        stage=new FrameLayout(this);
        stage.setBackgroundColor(0xff07110d);
        texture=new TextureView(this);
        texture.setSurfaceTextureListener(this);
        stage.addView(texture);
        empty=text("Start the camera to record 120/240 fps swings.\nConnect a launch monitor in Settings → Connectivity.",14,MUTED);
        empty.setGravity(Gravity.CENTER);
        stage.addView(empty,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        rate=text("CAMERA OFF",12,GREEN);
        GradientDrawable rateBg=new GradientDrawable();
        rateBg.setColor(0xc80b1914);
        rateBg.setCornerRadius(dp(10));
        rateBg.setStroke(dp(1),0xff264437);
        rate.setBackground(rateBg);
        rate.setPadding(dp(10),dp(5),dp(10),dp(5));
        FrameLayout.LayoutParams rp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
        rp.setMargins(dp(10),dp(10),0,0);
        stage.addView(rate,rp);
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        tools=new ScrollView(this);
        tools.setBackgroundColor(PAPER);
        LinearLayout panel=line(false);
        panel.setPadding(dp(12),dp(6),dp(12),dp(6));
        tools.addView(panel);
        panel.addView(hub.training.prompt);
        panel.addView(hub.last);
        profile=button("Choose golfer",SURFACE2,this::selectGolfer);
        club=button(clubs[clubIndex]+"  ▾",SURFACE2,()->chooseClub(()->{}));
        view=button(views[viewIndex]+"  ▾",SURFACE2,()->choose("Camera angle",views,viewIndex,i->{
            viewIndex=i;view.setText(views[i]+"  ▾");prefs.edit().putInt("angle",i).apply();
        }));
        format=button("Lens & frame rate  ▾",SURFACE2,this::selectCamera);
        pair(panel,profile,club);
        pair(panel,view,format);
        start=button("Start camera",GREEN,this::toggle);
        save=button("Save manually",SURFACE2,()->shot(null,clubIndex,left()));
        pair(panel,start,save);
        ble=text("Launch monitor: Set up in Settings → Connectivity",12,MUTED);
        ble.setOnClickListener(v->openConnectivity());
        panel.addView(ble);
        autoReplay=new CheckBox(this);
        autoReplay.setText("Auto replay after saving");
        autoReplay.setTextSize(13);
        autoReplay.setTextColor(INK);
        autoReplay.setChecked(prefs.getBoolean("autoReplay",false));
        autoReplay.setOnCheckedChangeListener((b,on)->{
            prefs.edit().putBoolean("autoReplay",on).apply();
            hub.cancelPendingReplay();
        });
        panel.addView(autoReplay,-1,dp(40));
        info=text("Manual saves include 10 s either side. Wait for Ready.",12,MUTED);
        panel.addView(info);
        sync=text("",12,MUTED);
        sync.setOnClickListener(v->configure());
        sync.setPadding(dp(4),dp(4),dp(4),dp(6));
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
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){stopCameraOnly();return true;}

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        prefs=getSharedPreferences("studio",MODE_PRIVATE);
        updates=new AppUpdates(this,prefs);
        phone=PhoneLibrary.get(this);
        phoneSettings=new PhoneSettings(this,prefs);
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
        if(golfers.isEmpty())phoneSettings.welcome();
        handleOAuthIntent(getIntent());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        handleOAuthIntent(intent);
    }
    private void handleOAuthIntent(Intent intent){
        if(intent==null||intent.getData()==null)return;
        phone.drive.handleRedirect(intent.getData(),err->main.post(()->{
            if(isDestroyed())return;
            if(err!=null){
                new AlertDialog.Builder(this).setTitle("Google Drive").setMessage(err).setPositiveButton("OK",null).show();
                return;
            }
            String who=phone.drive.email();
            Toast.makeText(this,"Google Drive connected"+(who.isEmpty()?"":" ("+who+")"),Toast.LENGTH_LONG).show();
            localStatus();
            syncCloud(false);
        }));
    }
    private void goBack(){if(!hub.back())finish();}
    @Override public void onBackPressed(){goBack();}
    public void onResume(){
        super.onResume();
        foreground=true;
        orientation.enable();
        hub.resume();
        if(!golfers.isEmpty()){
            refresh();
            syncCloud(false);
        }
        updates.resume();
    }
    public void onPause(){
        foreground=false;
        orientation.disable();
        hub.pause();
        if(speech!=null)speech.stop();
        // Keep Square BLE connected across quick app switches; only release the camera.
        if(!askingPermission&&active!=null)stopCameraOnly();
        super.onPause();
    }
    public void onStop(){
        if(!askingPermission&&active!=null)stopCameraOnly();
        super.onStop();
    }
    public boolean onKeyDown(int key,KeyEvent event){
        return super.onKeyDown(key,event);
    }
    public void onDestroy(){
        stop();
        main.removeCallbacksAndMessages(null);
        hub.close();
        phone.drive.cancelSignIn();
        if(speech!=null)speech.shutdown();
        cameraThread.quitSafely();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request,int result,Intent intent){
        super.onActivityResult(request,result,intent);
        if(request==VOICE_INPUT){
            java.util.function.Consumer<String> cb=speechCallback;
            speechCallback=null;
            if(result==RESULT_OK&&intent!=null&&cb!=null){
                ArrayList<String> matches=intent.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if(matches!=null&&!matches.isEmpty()&&matches.get(0)!=null&&!matches.get(0).trim().isEmpty()){
                    cb.accept(matches.get(0).trim());
                }
            }
            return;
        }
        phoneSettings.result(request,result,intent);
    }
    void configure(){phoneSettings.show();}
    void openConnectivity(){phoneSettings.connectivityDialog();}
    private void restore(){
        try{
            JSONArray array=phone.profiles();
            int previous=prefs.getInt("phoneProfile",-1);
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
    boolean recording(){return active!=null||monitor!=null;}
    boolean lmConnected(){return monitor!=null;}
    boolean squareConnected(){return monitor!=null;}
    String lmDriver(){return prefs.getString("lmDriver",LaunchMonitor.DRIVER_SQUARE);}
    void setLmDriver(String driver){prefs.edit().putString("lmDriver",driver).apply();}
    boolean cameraAvailable(){
        if(!getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))return false;
        try{
            CameraManager cm=getSystemService(CameraManager.class);
            return cm!=null&&cm.getCameraIdList().length>0;
        }catch(Exception e){return false;}
    }
    boolean cameraRunning(){return active!=null;}
    boolean cameraReady(){return active!=null&&ready&&remaining==0;}
    int savingSeconds(){return remaining;}
    String cameraStatusText(){
        if(active==null)return "Camera off";
        if(remaining>0)return "Saving clip · "+remaining+"s left";
        if(!ready)return "Starting camera…";
        return mode!=null?"Recording ready · "+mode.fps()+" fps":"Recording ready";
    }
    String lmStatusText(){
        if(monitor==null)return "Not connected";
        String base=ble!=null?ble.getText().toString().replaceFirst("^● LM · ",""):"Connected";
        return lmBatt>=0?base+" · "+lmBatt+"% battery":base;
    }
    String squareStatusText(){return lmStatusText();}
    int lmBattery(){return lmBatt;}
    String savedLmName(){
        String cur=prefs.getString("lastLmName_"+lmDriver(),"");
        if(!cur.isEmpty())return cur;
        return LaunchMonitor.DRIVER_SQUARE.equals(lmDriver())?prefs.getString("lastSquareName",""):"";
    }
    String savedLmAddress(){
        String cur=prefs.getString("lastLmAddr_"+lmDriver(),"");
        if(!cur.isEmpty())return cur;
        return LaunchMonitor.DRIVER_SQUARE.equals(lmDriver())?prefs.getString("lastSquareAddr",""):"";
    }
    void scanNewLm(){
        if(monitor!=null)monitor.stop("Scanning for LM…");
        connectLm(false);
    }
    String cameraLensLabel(){
        return mode!=null?(mode.front?"Front ":"Rear ")+mode.id+" · "+mode.fps()+" fps":"Choose camera";
    }
    void setClub(int index){
        if(index<0||index>=clubs.length)return;
        clubIndex=index;
        if(club!=null)club.setText(clubs[index]+"  ▾");
        prefs.edit().putInt("club",index).apply();
        controls();
    }
    void toggleCamera(){toggle();}
    void chooseCameraFromCoach(){
        boolean restart=active!=null;
        if(restart)stopCameraOnly();
        selectCamera(()->{
            if(restart&&foreground&&texture.isAvailable())toggle();
        });
    }
    private void stopCameraOnly(){
        hub.cancelPendingReplay();
        finishThenStop=false;
        remaining=0;
        Capture c=active;
        active=null;
        ready=false;
        if(c!=null)camera.post(c::close);
        if(monitor==null)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(start!=null)controls();
    }
    Bitmap previewFrame(Bitmap reuse,int maxSide){
        if(active==null||!foreground||texture==null||!texture.isAvailable())return null;
        int tw=texture.getWidth(),th=texture.getHeight();
        if(tw<1||th<1)return null;
        float scale=Math.min(1f,maxSide/(float)Math.max(tw,th));
        int bw=Math.max(1,Math.round(tw*scale)),bh=Math.max(1,Math.round(th*scale));
        Bitmap buf=reuse!=null&&!reuse.isRecycled()&&reuse.getWidth()==bw&&reuse.getHeight()==bh
            ?reuse:Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888);
        return texture.getBitmap(buf);
    }
    void toggleLm(){connectLm(true);}
    void toggleSquare(){connectLm(true);}
    void saveManualClip(){shot(null,clubIndex,left());}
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
        files.execute(()->{
            try{
                phone.recover();
                main.post(()->{if(!isDestroyed())localChanged();});
            }catch(Exception e){message("A local save needs attention. Free space and reopen Rangebook.");}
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
        String[] names=new String[golfers.size()+1];
        for(int i=0;i<golfers.size();i++)names[i]=golfers.get(i).optString("name")+"  ·  "+golfers.get(i).optString("hand");
        names[names.length-1]="+ Add golfer";
        choose("Golfer",names,golferIndex,i->{
            if(i==golfers.size()){phoneSettings.golfer(null);return;}
            // Keep Square connected when switching golfers; Square.drive() updates LH/RH automatically.
            if(golferIndex!=i && active!=null)stopCameraOnly();
            golferIndex=i;
            prefs.edit().putInt("phoneProfile",owner()).apply();
            controls();
            hub.refresh();
        });
    }
    private boolean permission(String permission){return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;}
    private boolean discover(int request){
        if(!permission(Manifest.permission.CAMERA)){
            askingPermission=monitor!=null;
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
    private void selectCamera(){selectCamera(null);}
    private void selectCamera(Runnable afterPick){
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
                if(afterPick!=null)afterPick.run();
            });
        });
    }
    public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        askingPermission=false;
        for(int result:grants)if(result!=PackageManager.PERMISSION_GRANTED){
            message(code==3?"Allow Nearby devices to connect a Bluetooth launch monitor."
                :code==MIC_PERMISSION?"Allow microphone access in Android Settings for voice notes."
                :"Allow camera access in Android Settings.");
            if(code==MIC_PERMISSION)speechCallback=null;
            return;
        }
        if(grants.length==0)return;
        main.post(()->{
            if(code==3)connectLm(true);
            else if(code==2)selectCamera();
            else if(code==MIC_PERMISSION){
                java.util.function.Consumer<String> cb=speechCallback;
                String prompt=pendingSpeechPrompt,existing=pendingSpeechExisting;
                speechCallback=null;pendingSpeechPrompt=null;pendingSpeechExisting=null;
                if(cb!=null)new VoiceDictation(this,existing,cb).show(prompt);
            }else toggle();
        });
    }
    private void controls(){
        boolean running=active!=null;
        if(running)active.shortSquare=monitor!=null&&shortSquare();
        hub.identity(owner(),golfer());
        hub.capture(!running&&monitor!=null?ble.getText().toString():running?(monitor==null?"Camera on":ble.getText().toString()):"Camera off",remaining>0?"Saving · "+remaining+"s":auto?(running?"Auto-save on":"Readings only"):running?"Manual":"");
        if(camChip!=null){
            camChip.setText(running?(mode!=null?"● "+mode.fps()+"fps":"● Cam"):"○ Cam");
            styleChip(camChip,running);
        }
        if(sqChip!=null){
            String sqLabel=monitor!=null?(lmBatt>=0&&lmBatt<=20?"● LM "+lmBatt+"%":"● LM"):"○ LM";
            sqChip.setText(sqLabel);
            styleChip(sqChip,monitor!=null);
            if(monitor!=null&&lmBatt>=0&&lmBatt<=20)sqChip.setTextColor(AMBER);
        }
        profile.setText((owner()==0?"Choose golfer":golfers.get(golferIndex).optString("name")+" · "+golfers.get(golferIndex).optString("hand"))+"  ▾");
        start.setText(finishThenStop?"Stop now":running?"Stop camera":"Start camera");
        format.setEnabled(!running);
        if(mode!=null)format.setText((mode.front?"Front ":"Rear ")+mode.id+"  ·  "+mode.fps()+" fps  ▾");
        save.setEnabled(running&&ready&&owner()>0&&monitor==null&&remaining==0);
        save.setText(remaining>0?(finishThenStop?"Stopping":"Saving")+" · "+remaining+"s":
            monitor!=null?(auto?(running?"Auto-save on":"LM ready"):"Connecting…"):"Save manually");
        save.setAlpha(save.isEnabled()||remaining>0||monitor!=null?1:.5f);
        empty.setVisibility(running?View.GONE:View.VISIBLE);
        texture.setAlpha(running?1:0);
        if(!running){
            rate.setText(monitor==null?"CAMERA OFF":"LM · DATA ONLY");
            empty.setText(monitor!=null?"Launch monitor connected (data only)\nTap Start camera to record swing videos.":
                "Tap Start camera to record slow-mo swings.\nConnect a launch monitor in Settings → Connectivity.");
        }
    }
    private static String id(){return UUID.randomUUID().toString().replace("-","");}
    private void toggle(){
        if(active!=null){
            if(remaining>0&&!finishThenStop){
                finishThenStop=true;
                info.setText("Keep the app open. Stop now saves a shorter clip.");
                controls();
            }else stopCameraOnly();
            return;
        }
        if(owner()==0){phoneSettings.welcome();return;}
        if(!discover(1))return;
        if(!foreground||!texture.isAvailable()){message("Wait for the preview, then retry.");return;}
        fit();
        session=id();
        ready=false;
        rate.setText("Starting…");
        info.setText(monitor!=null?"Wait for Ready. Each LM shot will save a video.":"Wait for Ready. Connect a launch monitor or save with a volume key.");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Capture c=new Capture(mode,camera,files,phone.folder,this);
        SurfaceTexture surface=texture.getSurfaceTexture();
        active=c;
        controls();
        camera.post(()->c.open(getSystemService(CameraManager.class),surface));
    }
    private void stop(){
        hub.cancelPendingReplay();
        finishThenStop=false;
        remaining=0;
        if(monitor!=null)monitor.stop("LM disconnected");
        Capture c=active;
        active=null;
        ready=false;
        if(c!=null)camera.post(c::close);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(start!=null)controls();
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
    private void connectLm(boolean allowSaved){
        if(monitor!=null){monitor.stop("LM disconnected");return;}
        String drv=lmDriver();
        if(LaunchMonitor.needsBluetooth(drv)&&(!permission(Manifest.permission.BLUETOOTH_CONNECT)||!permission(Manifest.permission.BLUETOOTH_SCAN))){
            askingPermission=true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT},3);
            return;
        }
        if(active==null){
            session=id();clipCount=0;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        lmBatt=-1;
        if(LaunchMonitor.DRIVER_GARMIN_R10.equals(drv))monitor=new GarminR10(this,this);
        else if(LaunchMonitor.DRIVER_OPEN_CONNECT.equals(drv))monitor=new OpenConnectMonitor(this);
        else monitor=new Square(this,this);
        String saved=allowSaved?savedLmAddress():"";
        monitor.start(saved);
    }
    public void battery(int percent){
        lmBatt=percent;
        controls();
    }
    public void paired(String driver,String address,String name){
        prefs.edit()
            .putString("lastLmAddr_"+driver,address)
            .putString("lastLmName_"+driver,name).apply();
    }
    private boolean lmBallReady;
    public void bluetooth(String text,boolean connected){
        if(!connected){
            if(active!=null&&active.shortSquare)ready=false;
            monitor=null;
            lmBatt=-1;
            lmBallReady=false;
            if(active==null)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }else{
            boolean isReady=text.startsWith("LM ready");
            if(isReady&&!lmBallReady)Chime.ballReady();
            if(isReady)lmBallReady=true;
            else if(text.equals("Waiting for ball")||text.equals("LM rearming…"))lmBallReady=false;
        }
        auto=connected&&(text.equals("Waiting for ball")||text.startsWith("LM ready")||
            text.equals("LM rearming…")||text.startsWith("Listening on ")||auto);
        ble.setText(connected?"● LM · "+text:"Launch monitor: "+text+" · Tap to open Connectivity");
        if(auto&&clipCount==0&&remaining==0)info.setText(active==null?"Launch readings count toward training. No video is being saved.":"Each shot saves automatically. Keep the camera open.");
        controls();
    }
    public void shot(JSONObject reading,int selected,boolean hand){
        Capture c=active;
        if(owner()==0||finishThenStop||reading==null&&monitor!=null)return;
        if(c==null&&(monitor==null||reading==null))return;
        boolean low=phone.folder.getUsableSpace()<192L*1024*1024;
        if(low&&reading==null){message("Low phone storage. Free space before saving.");return;}
        if(reading!=null){
            lmBallReady=false;
            Chime.shotRead();
            info.setText("Launch monitor detected a shot. Keep the app open while saving.");
            if(voiceReady&&speech!=null)speech.speak(String.format(Locale.US,
                "Ball speed %.1f miles per hour. Launch %.1f degrees.",reading.optDouble("speed")/.44704,reading.optDouble("vla")),
                TextToSpeech.QUEUE_FLUSH,null,"shot");
        }
        try{
            JSONObject meta=new JSONObject().put("id",id()).put("session",session)
                .put("at",OffsetDateTime.now().toString()).put("club",Square.CLUBS[selected])
                .put("hand",hand?"LH":"RH").put("view",views[viewIndex]).put("reading",reading)
                .put("owner",owner()).put("host",PhoneLibrary.LOCAL);
            if(c==null||low){
                files.execute(()->{
                    try{
                        phone.reading(meta);
                        main.post(()->{
                            if(!isDestroyed()&&owner()==meta.optInt("owner")){
                                info.setText(low?"Low storage. Saved launch readings only.":"Launch monitor reading saved on phone.");
                                localChanged();
                            }
                        });
                    }catch(Exception e){message("Unable to save launch data. Check phone storage.");}
                });
                return;
            }
            int degrees=physical>=0?physical:(360-getDisplay().getRotation()*90)%360;
            // GSPro PC relay arrives ~1.5-2.5s after impact, so use the full 10s lead window for Open Connect
            boolean isOc=monitor!=null&&LaunchMonitor.DRIVER_OPEN_CONNECT.equals(monitor.driverId());
            boolean brief=reading!=null&&shortSquare()&&!isOc;
            meta.put("window",brief?3:10);
            camera.post(()->c.save(meta,degrees,brief));
        }catch(Exception e){message("Couldn’t prepare swing.");}
    }
    public void saved(File file,JSONObject meta){
        try{
            phone.saved(file,meta);
            double savedFps=meta.optDouble("fps",0);
            String savedView=meta.optString("view");
            JSONObject savedReading=meta.optJSONObject("reading");
            if(savedFps>=100 && "Face on".equalsIgnoreCase(savedView) && (savedReading==null||!savedReading.has("clubSpeed"))){
                final int shotOwner=meta.optInt("owner");
                final String shotId=meta.optString("id");
                final boolean shotLeft="LH".equalsIgnoreCase(meta.optString("hand"));
                boolean isGspro=savedReading!=null&&savedReading.optString("source","").toLowerCase(Locale.ROOT).contains("gspro");
                double leadSec=meta.optDouble("lead",0);
                final double approxImpact=isGspro?(leadSec>2.5?leadSec-2.2:-1)
                    :(leadSec>1.2?leadSec-1.15:(leadSec>0.75?leadSec-0.45:-1));
                final double lmBallSpeed=savedReading!=null?savedReading.optDouble("speed",Double.NaN):Double.NaN;
                files.execute(()->{
                    ClubSpeedMath.Result r=ClubSpeedTracker.analyze(file,approxImpact,shotLeft,lmBallSpeed);
                    if(r==null)return;
                    try{
                        phone.updateClubSpeed(shotOwner,shotId,r);
                        android.util.Log.i("Rangebook",String.format(Locale.US,
                            "ClubSpeedTracker id=%s club=%.1f mph smash=%.2f cal=%s",
                            shotId,r.clubSpeedMph(),r.smash,r.calibratedByLm));
                        main.post(()->{
                            if(isDestroyed()||owner()!=shotOwner)return;
                            localChanged();
                            String sm=Double.isFinite(r.smash)?String.format(Locale.US," · %.2f smash",r.smash):"";
                            info.setText(String.format(Locale.US,"Club speed %.1f mph%s (Camera)",r.clubSpeedMph(),sm));
                        });
                    }catch(Exception ignored){}
                });
            }
            main.post(()->{
                if(isDestroyed())return;
                double before=meta.optDouble("lead"),after=meta.optDouble("tail");
                if(owner()!=meta.optInt("owner"))return;
                if(session!=null&&session.equals(meta.optString("session"))&&active!=null&&autoReplay.isChecked())
                    hub.captured(meta.optString("id"),before);
                int goal=meta.optInt("window",10);
                info.setText((meta.has("reading")?"LM":"Manual")+" #"+(++clipCount)+" saved  ·  "+
                     String.format(Locale.US,"%.1fs before / %.1fs after",before,after)+
                     (before<goal||after<goal?" (short)":""));
                localChanged();
                syncCloud(false);
            });
        }catch(Exception e){message("Couldn’t index this clip. Check storage and reopen the app.");}
    }
}
