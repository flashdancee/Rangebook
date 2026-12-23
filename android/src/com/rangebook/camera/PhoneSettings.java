package com.rangebook.camera;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.text.InputType;
import android.widget.*;
import java.util.concurrent.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Phone settings, golfer management, rolling retention, and optional Google Cloud Storage archive. */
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
        section(v,"Your range, in your pocket","Record, replay and train on this phone, even without Wi-Fi. Keep your favorite swings pinned on-device and optionally archive everything to Google Cloud Storage.");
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
    void show(){
        try{if(store.profiles().length()==0){welcome();return;}}catch(Exception ignored){}
        LinearLayout v=panel();
        AlertDialog d=dialog("Settings",v);
        section(v,"Video storage",store.space());
        a.add(v,a.button("Keep newest "+store.limit()+(store.limit()==1?" unpinned video":" unpinned videos"),INK,()->{d.dismiss();rolling();}),0,48);
        v.addView(a.text("Pinned swings stay on this phone. When full, archived videos roll off first while shot data, coaching and cloud links remain.",13,MUTED));
        GcsArchive cloud=store.cloud;
        String cloudSummary=cloud.configured()
            ?"Bucket: "+cloud.bucket()+(cloud.prefix().isEmpty()?"":"/"+cloud.prefix())+
                "\n"+store.archivedCount()+" archived  ·  "+store.pendingArchiveCount()+" pending upload"+
                (cloud.autoArchive()?"  ·  Auto-archive on":"  ·  Manual sync")
            :"Back up swing videos to your own Google Cloud Storage bucket and keep a smaller working set on this phone.";
        section(v,"Cloud archive (GCS)",cloudSummary);
        a.add(v,a.button(cloud.configured()?"Manage Google Cloud Storage":"Connect Google Cloud Storage",
            cloud.configured()?Color.WHITE:GREEN,()->{d.dismiss();verify(this::cloudDialog);}),0,48);
        if(cloud.configured()){
            a.add(v,a.button("Sync archive now",Color.WHITE,()->{d.dismiss();a.syncCloud(true);}),0,46);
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
        section(v,"Capture","Square saves three seconds each side by default. Manual saves use ten.");
        CheckBox longer=new CheckBox(a),voice=new CheckBox(a);
        longer.setText("Long Square clips · 10 s each side");
        longer.setChecked(!prefs.getBoolean("shortSquare",true));
        longer.setEnabled(!a.recording());
        longer.setOnCheckedChangeListener((b,on)->prefs.edit().putBoolean("shortSquare",!on).apply());
        voice.setText("Speak Square shots · offline English");
        voice.setChecked(prefs.getBoolean("speak",false));
        voice.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("speak",on).apply();a.voice();});
        v.addView(longer);v.addView(voice);
        section(v,"AI coaching","One optional ChatGPT account for this phone. Each review needs confirmation.");
        a.add(v,a.button("Manage ChatGPT",Color.WHITE,()->{d.dismiss();a.accountOptions();}),0,46);
        section(v,"Backups","Uninstalling erases the phone library. Export a private copy before moving devices.");
        a.add(v,a.button("Export phone library",Color.WHITE,()->{d.dismiss();document(true);}),0,46);
        a.updates.settings(v);
        d.setButton(AlertDialog.BUTTON_NEGATIVE,"Done",(DialogInterface.OnClickListener)null);d.show();
    }
    private void cloudDialog(){
        GcsArchive cloud=store.cloud;
        LinearLayout v=panel();
        v.addView(a.text("Store archived MP4s in your own Google Cloud Storage bucket. Credentials are encrypted with Android Keystore.",13,MUTED));
        v.addView(a.text("Bucket name",13,INK));
        EditText bucket=new EditText(a);
        bucket.setSingleLine();bucket.setHint("my-rangebook-swings");
        bucket.setText(cloud.bucket());
        v.addView(bucket);
        v.addView(a.text("Folder prefix (optional)",13,INK));
        EditText prefix=new EditText(a);
        prefix.setSingleLine();prefix.setHint(GcsConfig.DEFAULT_PREFIX);
        prefix.setText(cloud.prefix());
        v.addView(prefix);
        CheckBox auto=new CheckBox(a),wifi=new CheckBox(a);
        auto.setText("Auto-archive new videos in background");
        auto.setChecked(cloud.configured()?cloud.autoArchive():true);
        wifi.setText("Upload on Wi-Fi only");
        wifi.setChecked(cloud.wifiOnly());
        v.addView(auto);v.addView(wifi);
        v.addView(a.text("Google OAuth Client ID (Desktop/Installed app)",13,INK));
        EditText clientId=new EditText(a);
        clientId.setSingleLine();clientId.setHint("xxxx.apps.googleusercontent.com");
        clientId.setText(cloud.clientId());
        v.addView(clientId);
        v.addView(a.text("Or paste a Bearer access token (optional)",13,INK));
        EditText token=new EditText(a);
        token.setSingleLine();
        token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setHint(cloud.configured()?"Saved securely (leave blank to keep)":"ya29.…");
        v.addView(token);
        AlertDialog dialog=dialog("Google Cloud Storage",v);
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE,"Cancel",(DialogInterface.OnClickListener)null);
        a.add(v,a.button("Sign in with Google",INK,()->{
            note("Opening Google sign-in in browser…");
            cloud.startSignIn(a,bucket.getText().toString(),prefix.getText().toString(),
                clientId.getText().toString(),auto.isChecked(),wifi.isChecked(),err->a.runOnUiThread(()->{
                    if(a.isDestroyed())return;
                    if(err!=null){note(err);return;}
                    dialog.dismiss();
                    note("Google Cloud Storage connected.");
                    a.localStatus();
                    a.syncCloud(false);
                }));
        }),0,48);
        a.add(v,a.button("Save & test connection",GREEN,()->{
            try{
                cloud.configure(bucket.getText().toString(),prefix.getText().toString(),
                    clientId.getText().toString(),token.getText().toString(),auto.isChecked(),wifi.isChecked());
            }catch(Exception e){note(e.getMessage()!=null?e.getMessage():"Check bucket name and prefix.");return;}
            note("Testing bucket access…");
            cloud.testConnection(err->a.runOnUiThread(()->{
                if(a.isDestroyed())return;
                if(err!=null){note(err);return;}
                dialog.dismiss();
                note("Connected to gs://"+cloud.bucket());
                a.localStatus();
                a.syncCloud(false);
            }));
        }),0,48);
        if(cloud.configured()){
            a.add(v,a.button("Disconnect cloud archive",Color.WHITE,()->{
                cloud.disconnect();
                dialog.dismiss();
                a.localStatus();
                note("Cloud archive disconnected. Local videos stay on this phone.");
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
                .setMessage("Across all golfers on this phone. Pinned videos stay. Archived videos remain downloadable from Google Cloud Storage.")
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
