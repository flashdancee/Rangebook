package com.rangebook.camera;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.text.InputType;
import android.widget.*;
import java.util.concurrent.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Phone settings, golfer management, rolling retention, Google Gemini, and Google Drive archive. */
final class PhoneSettings {
    private final MainActivity a;
    private final PhoneLibrary store;
    private final SharedPreferences prefs;
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private static final int BACKUP=801, RESTORE=802, OWNER=803;
    private AlertDialog welcome;
    private Runnable unlocked;
    PhoneSettings(MainActivity activity,SharedPreferences prefs){
        a=activity;store=a.phone;this.prefs=prefs;
    }
    private LinearLayout panel(){
        LinearLayout v=a.line(false);
        v.setPadding(a.dp(18),a.dp(8),a.dp(18),a.dp(12));
        return v;
    }
    private AlertDialog dialog(String title,LinearLayout form){
        ScrollView scroll=new ScrollView(a);
        scroll.addView(form);
        return new AlertDialog.Builder(a).setTitle(title).setView(scroll).create();
    }
    private void note(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    private void section(LinearLayout v,String title,String body){
        TextView label=a.text(title,21,INK);
        label.setTypeface(Typeface.SERIF,Typeface.BOLD);
        v.addView(label);v.addView(a.text(body,14,MUTED));
    }
    void welcome(){
        if(welcome!=null&&welcome.isShowing())return;
        LinearLayout v=panel();
        v.setBackgroundColor(PAPER);
        ImageView flag=new ImageView(a);
        flag.setImageResource(R.drawable.flag);
        a.add(v,flag,0,75);
        section(v,"Your range, in your pocket","Record, replay and train on this phone, even without Wi-Fi. Keep your favorite swings pinned on-device and optionally back up your archive to Google Drive.");
        a.add(v,a.button("Get started on this phone",INK,()->golfer(null)),0,52);
        a.add(v,a.button("Restore a phone backup",Color.WHITE,()->document(false)),0,48);
        welcome=dialog("Rangebook",v);
        welcome.setCanceledOnTouchOutside(false);
        welcome.setOnCancelListener(d->a.finish());
        welcome.show();
    }
    private void openPhone(int id){
        if(welcome!=null)welcome.dismiss();
        prefs.edit().putInt("phoneProfile",id).apply();
        a.localProfile(id);
    }
    void golfer(JSONObject existing){
        if(a.recording()){note("Stop the camera before editing golfers.");return;}
        LinearLayout v=panel();
        EditText name=new EditText(a);
        name.setSingleLine();name.setHint("Golfer name");
        if(existing!=null)name.setText(existing.optString("name"));
        v.addView(name);
        RadioGroup hands=new RadioGroup(a);
        for(int i=1;i<=2;i++){
            RadioButton b=new RadioButton(a);b.setId(i);b.setText(i==1?"Right-handed":"Left-handed");hands.addView(b);
        }
        hands.check(existing!=null&&existing.optString("hand").equals("LH")?2:1);
        v.addView(hands);
        v.addView(a.text("Each golfer has separate shots and goals. Anyone using this phone can switch golfers.",13,MUTED));
        AlertDialog d=dialog(existing==null?"New golfer":"Edit golfer",v);
        d.setButton(AlertDialog.BUTTON_NEGATIVE,"Cancel",(DialogInterface.OnClickListener)null);
        a.add(v,a.button(existing==null?"Create golfer":"Save and select",INK,()->{
            try{
                int id=store.profile(existing==null?0:existing.getInt("id"),name.getText().toString(),hands.getCheckedRadioButtonId()==2?"LH":"RH");
                d.dismiss();openPhone(id);
            }catch(Exception e){name.setError(e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Couldn’t save this golfer.");}
        }),0,50);
        d.show();
    }
    void connectivityDialog(){
        LinearLayout v=panel();
        boolean sqOn=a.squareConnected();
        section(v,"Square launch monitor",sqOn
            ?"● Connected  ·  "+a.squareStatusText()+"\nShots automatically save launch metrics and trigger swing video capture when the camera is on."
            :"Connect your Square Home Edition launch monitor over Bluetooth to auto-record shot stats and trigger slow-mo swing clips.");
        AlertDialog d=dialog("Connectivity",v);
        a.add(v,a.button(sqOn?"Disconnect Square":"Connect Square launch monitor",sqOn?SURFACE2:GREEN,()->{
            d.dismiss();
            a.toggleSquare();
        }),0,50);
        section(v,"Capture preferences","Square saves 3 seconds each side by default. Manual saves use 10 seconds.");
        CheckBox longer=new CheckBox(a),voice=new CheckBox(a);
        longer.setText("Long Square clips · 10 s each side");
        longer.setTextColor(INK);
        longer.setChecked(!prefs.getBoolean("shortSquare",true));
        longer.setEnabled(!a.recording());
        longer.setOnCheckedChangeListener((b,on)->prefs.edit().putBoolean("shortSquare",!on).apply());
        voice.setText("Speak Square shots · offline English");
        voice.setTextColor(INK);
        voice.setChecked(prefs.getBoolean("speak",false));
        voice.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("speak",on).apply();a.voice();});
        v.addView(longer);v.addView(voice);
        d.setButton(AlertDialog.BUTTON_NEGATIVE,"Done",(DialogInterface.OnClickListener)null);
        d.show();
    }
    void show(){
        try{if(store.profiles().length()==0){welcome();return;}}catch(Exception ignored){}
        LinearLayout v=panel();
        AlertDialog d=dialog("Settings",v);
        boolean sqOn=a.squareConnected();
        section(v,"Connectivity",sqOn
            ?"● Square connected  ·  "+a.squareStatusText()
            :"Square launch monitor not connected. Connect once here before starting a session.");
        a.add(v,a.button(sqOn?"Manage Square connectivity":"Connect Square launch monitor",sqOn?SURFACE2:GREEN,()->{
            d.dismiss();connectivityDialog();
        }),0,48);
        section(v,"Video storage",store.space());
        a.add(v,a.button("Keep newest "+store.limit()+(store.limit()==1?" unstarred video":" unstarred videos"),INK,()->{d.dismiss();rolling();}),0,48);
        v.addView(a.text("★ Favorited swings stay saved locally on this phone and never rotate off. Unstarred videos roll off oldest-first (Drive-backed clips first).",13,MUTED));
        DriveArchive drive=store.drive;
        String driveSummary=drive.configured()
            ?(drive.email().isEmpty()?"Connected":"Account: "+drive.email())+"  ·  Folder: "+drive.folderName()+
                "\n"+store.archivedCount()+" in Google Drive  ·  "+store.pendingArchiveCount()+" pending upload"+
                (drive.autoArchive()?"  ·  Auto-backup on":"  ·  Manual sync")
            :"Back up swing videos to a private Rangebook folder in your Google Drive and keep a smaller working set on this phone.";
        section(v,"Google Drive archive",driveSummary);
        a.add(v,a.button(drive.configured()?"Manage Google Drive":"Connect Google Drive",
            drive.configured()?Color.WHITE:GREEN,()->{d.dismiss();verify(this::driveDialog);}),0,48);
        if(drive.configured()){
            a.add(v,a.button("Sync to Google Drive now",Color.WHITE,()->{d.dismiss();a.syncCloud(true);}),0,46);
        }
        section(v,"Golfers","Select a name to edit or change the playing hand.");
        try{
            JSONArray rows=store.profiles();
            for(int i=0;i<rows.length();i++){
                JSONObject p=rows.getJSONObject(i);
                a.add(v,a.button(p.getString("name")+"    ·    "+p.getString("hand"),Color.WHITE,()->{d.dismiss();golfer(p);}),0,46);
            }
        }catch(Exception e){note("Couldn’t read golfers.");}
        a.add(v,a.button("+ Add golfer",GREEN,()->{d.dismiss();golfer(null);}),0,46);
        String aiStatus=store.coach.connected()
            ?"Active: "+store.coach.providerName()+" ("+store.coach.activeModel()+")"
            :"Connect Google Gemini (API key) or ChatGPT for swing reviews and voice-guided Active Coach Sessions.";
        section(v,"AI coaching",aiStatus);
        a.add(v,a.button(store.gemini.ready()?"Manage Google Gemini":"Connect Google Gemini",
            store.gemini.ready()?Color.WHITE:GREEN,()->{d.dismiss();a.geminiOptions();}),0,48);
        a.add(v,a.button(store.account.ready()?"Manage ChatGPT":"Connect ChatGPT",Color.WHITE,()->{d.dismiss();a.accountOptions();}),0,46);
        section(v,"Backups","Uninstalling erases the phone library. Export a private copy before moving devices.");
        a.add(v,a.button("Export phone library",Color.WHITE,()->{d.dismiss();document(true);}),0,46);
        a.updates.settings(v);
        d.setButton(AlertDialog.BUTTON_NEGATIVE,"Done",(DialogInterface.OnClickListener)null);d.show();
    }
    void geminiDialog(Runnable changed){
        GeminiAccount gem=store.gemini;
        LinearLayout v=panel();
        v.addView(a.text("Connect Google AI Studio with a Gemini API key. Keys are encrypted with Android Keystore and never leave this phone except to call Google’s Gemini API.",13,MUTED));
        a.add(v,a.button("Get a Gemini API key (Google AI Studio)",Color.WHITE,()->{
            try{a.startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://aistudio.google.com/apikey")));}
            catch(ActivityNotFoundException e){note("Open https://aistudio.google.com/apikey in your browser.");}
        }),0,46);
        v.addView(a.text("Gemini API key",13,INK));
        EditText keyField=new EditText(a);
        keyField.setSingleLine();
        keyField.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setHint(gem.ready()?"Saved securely (leave blank to keep)":"AIza…");
        v.addView(keyField);
        String[] modelChoices=gem.availableModels();
        int[] modelIdx={0};
        for(int i=0;i<modelChoices.length;i++)if(modelChoices[i].equals(gem.model()))modelIdx[0]=i;
        Button modelBtn=a.button("Model  ·  "+modelChoices[modelIdx[0]]+"  ▾",Color.WHITE,()->{});
        modelBtn.setOnClickListener(view->a.choose("Gemini model",modelChoices,modelIdx[0],i->{
            modelIdx[0]=i;
            modelBtn.setText("Model  ·  "+modelChoices[i]+"  ▾");
        }));
        a.add(v,modelBtn,0,48);
        AlertDialog dialog=dialog("Google Gemini",v);
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE,"Cancel",(DialogInterface.OnClickListener)null);
        a.add(v,a.button("Test & save Gemini",INK,()->{
            try{
                gem.configure(keyField.getText().toString(),modelChoices[modelIdx[0]]);
                store.coach.setPreferredProvider("gemini");
            }catch(Exception e){note(e.getMessage()!=null?e.getMessage():"Check your Gemini API key.");return;}
            AlertDialog wait=new AlertDialog.Builder(a).setTitle("Testing Gemini…")
                .setMessage("Checking API key and available models…")
                .setView(new ProgressBar(a))
                .setNegativeButton("Cancel",null).show();
            Future<?> job=gem.worker.submit(()->{
                String err=null,resolved=null;
                try{resolved=gem.testConnection();}
                catch(Exception e){
                    err=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():
                        "Network error ("+e.getClass().getSimpleName()+"): "+(e.getMessage()!=null?e.getMessage():"Check internet connection.");
                }
                String failure=err,activeModel=resolved;
                a.runOnUiThread(()->{
                    if(a.isDestroyed()||!wait.isShowing())return;
                    wait.dismiss();
                    if(failure!=null){
                        new AlertDialog.Builder(a).setTitle("Gemini test failed")
                            .setMessage(failure)
                            .setPositiveButton("OK",null).show();
                        return;
                    }
                    dialog.dismiss();
                    note("Google Gemini connected ("+(activeModel!=null?activeModel:gem.model())+").");
                    if(changed!=null)changed.run();
                });
            });
            wait.setOnDismissListener(dw->{if(!job.isDone())job.cancel(true);});
        }),0,48);
        if(gem.ready()){
            a.add(v,a.button("Use Gemini as default AI",GREEN,()->{
                store.coach.setPreferredProvider("gemini");
                dialog.dismiss();
                note("Switched active AI coach to Google Gemini.");
                if(changed!=null)changed.run();
            }),0,46);
            a.add(v,a.button("Disconnect Gemini",Color.WHITE,()->{
                gem.disconnect();
                dialog.dismiss();
                note("Google Gemini disconnected.");
                if(changed!=null)changed.run();
            }),0,46);
        }
        dialog.show();
    }
    private void driveDialog(){
        DriveArchive drive=store.drive;
        LinearLayout v=panel();
        v.addView(a.text("Back up swing videos to a private folder in your Google Drive. Rangebook only accesses files it creates and never sees other Drive files.",13,MUTED));
        if(drive.configured()){
            v.addView(a.text(drive.email().isEmpty()?"Connected to Google Drive":"Signed in as "+drive.email(),15,INK));
        }
        v.addView(a.text("Google Drive folder",13,INK));
        EditText folder=new EditText(a);
        folder.setSingleLine();folder.setHint(DriveConfig.DEFAULT_FOLDER);
        folder.setText(drive.folderName());
        v.addView(folder);
        CheckBox auto=new CheckBox(a),wifi=new CheckBox(a);
        auto.setText("Auto-backup new videos in background");
        auto.setChecked(drive.configured()?drive.autoArchive():true);
        wifi.setText("Upload on Wi-Fi only");
        wifi.setChecked(drive.wifiOnly());
        v.addView(auto);v.addView(wifi);
        AlertDialog dialog=dialog("Google Drive",v);
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE,"Close",(DialogInterface.OnClickListener)null);
        a.add(v,a.button(drive.configured()?"Switch Google account":"Sign in with Google",INK,()->{
            note("Opening Google sign-in…");
            drive.startSignIn(a,folder.getText().toString(),auto.isChecked(),wifi.isChecked(),err->a.runOnUiThread(()->{
                if(a.isDestroyed())return;
                if(err!=null){
                    new AlertDialog.Builder(a).setTitle("Google Drive").setMessage(err).setPositiveButton("OK",null).show();
                    return;
                }
                dialog.dismiss();
                String who=drive.email();
                note("Google Drive connected"+(who.isEmpty()?"":" ("+who+")"));
                a.localStatus();
                a.syncCloud(false);
            }));
        }),0,52);
        if(drive.configured()){
            a.add(v,a.button("Save & sync now",GREEN,()->{
                try{drive.saveSettings(folder.getText().toString(),auto.isChecked(),wifi.isChecked());}
                catch(Exception e){note(e.getMessage()!=null?e.getMessage():"Check folder name.");return;}
                dialog.dismiss();
                a.syncCloud(true);
            }),0,48);
            a.add(v,a.button("Test connection",Color.WHITE,()->{
                note("Checking Google Drive…");
                drive.testConnection(err->a.runOnUiThread(()->{
                    if(a.isDestroyed())return;
                    if(err!=null)new AlertDialog.Builder(a).setTitle("Google Drive").setMessage(err).setPositiveButton("OK",null).show();
                    else note("Google Drive connected ("+drive.folderName()+").");
                }));
            }),0,46);
            a.add(v,a.button("Disconnect Google Drive",PAPER,()->{
                drive.disconnect();
                dialog.dismiss();
                a.localStatus();
                note("Google Drive disconnected. Local videos stay on this phone.");
            }),0,46);
        }
        dialog.show();
    }
    private void rolling(){
        if(a.recording()){note("Stop the camera before changing the limit.");return;}
        LinearLayout v=panel();
        EditText field=new EditText(a);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setText(""+store.limit());field.selectAll();
        v.addView(a.text("Maximum videos on this phone, across all golfers. Enter 1 to 10,000.",15,INK));
        v.addView(field);
        v.addView(a.text("When full, each new save permanently removes the oldest video. Launch statistics, scores and coaching remain.",14,MUTED));
        AlertDialog dialog=dialog("Rolling video limit",v);
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE,"Cancel",(DialogInterface.OnClickListener)null);
        a.add(v,a.button("Save limit",INK,()->{
            int limit;
            try{limit=Integer.parseInt(field.getText().toString());if(limit<1||limit>10000)throw new NumberFormatException();}
            catch(NumberFormatException e){field.setError("Choose 1 to 10,000.");return;}
            int remove=store.unpinnedCount()-limit;
            Runnable apply=()->{
                try{store.limit(limit);dialog.dismiss();a.localChanged();note(limit==1?"Keeping 1 unpinned video on phone.":"Keeping up to "+limit+" unpinned videos on phone.");}
                catch(Exception e){note("Couldn’t set this limit.");}
            };
            if(remove<=0)apply.run();
            else new AlertDialog.Builder(a).setTitle("Remove "+remove+" oldest unpinned video"+(remove==1?"":"s")+"?")
                .setMessage("Across all golfers on this phone. Pinned videos stay. Archived videos remain downloadable from Google Drive.")
                .setPositiveButton("Remove and save",(d,i)->apply.run()).setNegativeButton("Cancel",null).show();
        }),0,48);
        dialog.show();
    }
    @SuppressWarnings("deprecation")
    void verify(Runnable done){
        if(a.recording()){note("Stop capture before changing AI accounts.");return;}
        KeyguardManager km=a.getSystemService(KeyguardManager.class);
        if(km.isDeviceSecure()){
            unlocked=done;
            Intent challenge=km.createConfirmDeviceCredentialIntent("Rangebook","Unlock to change the phone’s AI account");
            if(challenge!=null)a.startActivityForResult(challenge,OWNER);else note("Unlock unavailable. Try again.");
        }else done.run();
    }
    private void document(boolean export){
        if(a.recording()){note("Stop capture before backing up.");return;}
        if(export)new AlertDialog.Builder(a).setTitle("Export all golfers?")
            .setMessage("The ZIP includes videos, names, training and coaching history. Sign-in credentials are excluded. Choose a private destination.")
            .setPositiveButton("Choose location",(d,i)->picker(true)).setNegativeButton("Cancel",null).show();
        else picker(false);
    }
    private void picker(boolean export){
        Intent intent=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE);
        if(export)intent.putExtra(Intent.EXTRA_TITLE,"Rangebook-"+java.time.LocalDate.now()+".zip");
        try{a.startActivityForResult(intent,export?BACKUP:RESTORE);}catch(ActivityNotFoundException e){note("Install a file manager first.");}
    }
    void result(int request,int result,Intent intent){
        if(request==OWNER){
            Runnable next=unlocked;unlocked=null;
            if(result==Activity.RESULT_OK&&next!=null)next.run();
            return;
        }
        if((request!=BACKUP&&request!=RESTORE)||intent==null||intent.getData()==null||result!=Activity.RESULT_OK)return;
        boolean export=request==BACKUP;
        AlertDialog wait=new AlertDialog.Builder(a).setTitle(export?"Writing backup…":"Restoring library…")
            .setMessage("Keep Rangebook open. Large libraries may take a few minutes.").setCancelable(false).show();
        io.execute(()->{
            try{
                PhoneBackup.transfer(a,intent.getData(),export);
                a.runOnUiThread(()->{
                    if(a.isDestroyed())return;
                    wait.dismiss();note(export?"Phone backup saved.":"Library restored.");
                    if(!export)a.recreate();
                });
            }catch(Exception e){
                a.runOnUiThread(()->{if(!a.isDestroyed()){
                    wait.dismiss();note(export?"Backup failed. Check free space and retry.":"Use a complete Rangebook phone backup and check free space.");
                }});
            }
        });
    }
}
