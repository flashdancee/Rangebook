package com.rangebook.camera;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.text.InputType;
import android.widget.*;
import java.util.concurrent.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Local setup never contacts a server. Switching libraries always takes an explicit choice. */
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
        section(v,"Your range, in your pocket","Record, replay and train here, even without Wi-Fi. This phone keeps the latest 100 videos across golfers. Results and coaching stay after a video rolls off.");
        a.add(v,a.button("Get started on this phone",INK,()->golfer(null)),0,52);
        try{
            JSONArray old=new JSONArray(prefs.getString("roster","[]"));
            if(old.length()>0){
                a.add(v,a.button("Copy "+old.length()+" Studio golfers",GREEN,()->{
                    try{store.copyNames(old);openPhone(store.profiles().getJSONObject(0).getInt("id"));}
                    catch(Exception ex){note("Couldn’t copy profiles. Create a golfer instead.");}
                }),0,50);
                v.addView(a.text("Copy names and playing hands only. Your Studio library stays separate.",13,MUTED));
            }
        }catch(JSONException ignored){}
        a.add(v,a.button("Restore a phone backup",Color.WHITE,()->document(false)),0,48);
        section(v,"Already use Studio?","Open your existing website library and any queued uploads. You can switch libraries in Settings.");
        a.add(v,a.button("Connect to Studio",Color.WHITE,this::studio),0,48);
        welcome=dialog("Rangebook",v);
        welcome.setCanceledOnTouchOutside(false);
        welcome.setOnCancelListener(d->a.finish());
        welcome.show();
    }
    private void openPhone(int id){
        if(welcome!=null)welcome.dismiss();
        prefs.edit().putBoolean("useStudio",false).putInt("phoneProfile",id).apply();
        if(a.local())a.localProfile(id);else a.recreate();
    }
    void choosePhone(){
        if(a.recording()){note("Stop capture before switching libraries.");return;}
        prefs.edit().putBoolean("useStudio",false).apply();
        a.recreate();
    }
    private void studio(){
        if(a.recording()){note("Stop capture before switching libraries.");return;}
        EditText url=new EditText(a);
        url.setText(prefs.getString("host",Defaults.URL));url.setHint("https://your-server");url.setSingleLine();
        LinearLayout form=panel();
        form.addView(a.text("Studio saves new recordings on that server. Existing phone videos stay here. Automatic sync between libraries is off.",15,MUTED));
        form.addView(url);
        new AlertDialog.Builder(a).setTitle("Studio address").setView(form)
            .setNegativeButton("Cancel",null).setPositiveButton("Connect",(d,i)->{
                try{
                    String origin=Studio.origin(url.getText().toString());
                    SharedPreferences.Editor edit=prefs.edit();
                    if(!origin.equals(prefs.getString("host",Defaults.URL)))edit.remove("roster").remove("profile");
                    edit.putString("host",origin).putBoolean("useStudio",true).apply();
                    a.recreate();
                }catch(Exception e){note("Enter an HTTPS address without a path.");}
            }).show();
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
            }catch(Exception e){name.setError(e instanceof Studio.RejectedMessage?e.getMessage():"Couldn’t save this golfer.");}
        }),0,50);
        d.show();
    }
    void show(){
        if(!prefs.contains("useStudio")){welcome();return;}
        LinearLayout v=panel();
        AlertDialog d=dialog("Phone settings",v);
        section(v,"Video storage",store.space());
        a.add(v,a.button("Keep newest "+store.limit()+(store.limit()==1?" video":" videos"),INK,()->{d.dismiss();rolling();}),0,48);
        v.addView(a.text("Shared across all golfers. Only video rolls off. Training data and coaching stay.",13,MUTED));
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
        section(v,"Optional Studio","Version 4.0   ·   Build "+Defaults.BUILD+"   ·   No automatic uploads in phone mode.");
        a.add(v,a.button("Switch to Studio",Color.WHITE,()->{d.dismiss();studio();}),0,46);
        String host=prefs.getString("host",Defaults.URL);
        if(!host.isEmpty())a.add(v,a.button("Check for app update",Color.WHITE,()->{
            d.dismiss();note("Checking Studio for updates…");
            io.execute(()->{
                try{
                    int version=Studio.status(host).getInt("versionCode");
                    a.runOnUiThread(()->{
                        if(a.isDestroyed())return;
                        if(version<=Defaults.BUILD)note("You have the latest build.");
                        else new AlertDialog.Builder(a).setTitle("Update to build "+version+"?").setMessage(host)
                            .setPositiveButton("Download",(dlg,i)->a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(host+"/Rangebook.apk"))))
                            .setNegativeButton("Cancel",null).show();
                    });
                }catch(Exception e){a.runOnUiThread(()->note("Studio unavailable. Your local library still works."));}
            });
        }),0,46);
        d.setButton(AlertDialog.BUTTON_NEGATIVE,"Done",(DialogInterface.OnClickListener)null);d.show();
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
            int remove=store.count()-limit;
            Runnable apply=()->{
                try{store.limit(limit);dialog.dismiss();a.localChanged();note(limit==1?"Keeping only the latest video.":"Keeping up to "+limit+" videos.");}
                catch(Exception e){note("Couldn’t set this limit.");}
            };
            if(remove<=0)apply.run();
            else new AlertDialog.Builder(a).setTitle("Remove "+remove+" oldest video"+(remove==1?"":"s")+"?")
                .setMessage("Across all golfers on this phone. This is permanent. Export a backup first if you need these videos.")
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
                    if(!export)choosePhone();
                });
            }catch(Exception e){
                a.runOnUiThread(()->{if(!a.isDestroyed()){
                    wait.dismiss();note(export?"Backup failed. Check free space and retry.":"Use a complete Rangebook phone backup and check free space.");
                }});
            }
        });
    }
}
