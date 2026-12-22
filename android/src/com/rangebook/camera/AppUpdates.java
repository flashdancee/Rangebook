package com.rangebook.camera;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import static com.rangebook.camera.MainActivity.*;

/** A foreground-only update check. No polling service, notifications or automatic installs. */
final class AppUpdates {
    private static final String AUTO="githubDaily",LAST="githubChecked",AVAILABLE="githubAvailable";
    private static final ExecutorService network=Executors.newSingleThreadExecutor();
    private final MainActivity a;
    private final SharedPreferences prefs;
    private boolean busy;
    private byte[] waitingForPermission;
    AppUpdates(MainActivity activity,SharedPreferences settings){a=activity;prefs=settings;}

    boolean available(){return prefs.getInt(AVAILABLE,0)>Defaults.BUILD;}
    void settings(LinearLayout form){
        form.addView(a.text("App updates",21,INK));
        form.addView(a.text("Rangebook "+Defaults.VERSION+"   ·   Build "+Defaults.BUILD+
            "\nChecks GitHub Releases. No account, videos or golfer information are sent.",14,MUTED));
        CheckBox daily=new CheckBox(a);
        daily.setText("Check daily when I open Rangebook");
        daily.setChecked(prefs.getBoolean(AUTO,false));
        daily.setOnCheckedChangeListener((b,on)->{
            prefs.edit().putBoolean(AUTO,on).apply();
            if(on)dailyCheck();
        });
        form.addView(daily);
        a.add(form,a.button(available()?"Update available · Check GitHub":"Check GitHub for updates",
            available()?GREEN:Color.WHITE,this::check),0,48);
    }
    static boolean due(long now,long previous){
        return previous==0||previous>now||now-previous>=TimeUnit.DAYS.toMillis(1);
    }
    void resume(){
        byte[] verified=waitingForPermission;
        waitingForPermission=null;
        if(verified!=null){
            if(a.getPackageManager().canRequestPackageInstalls())install(verified);
            else note("Update cancelled. You can try again from Settings.");
        }else dailyCheck();
    }
    private void dailyCheck(){
        if(prefs.contains("useStudio")&&prefs.getBoolean(AUTO,false)&&!busy&&!a.recording()
            &&due(System.currentTimeMillis(),prefs.getLong(LAST,0)))check(false);
    }
    private void note(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    private AlertDialog progress(String title){
        ProgressBar bar=new ProgressBar(a);
        bar.setPadding(0,a.dp(16),0,0);
        return new AlertDialog.Builder(a).setTitle(title).setView(bar).setNegativeButton("Cancel",null).show();
    }
    private void problem(Exception e){
        String message=e instanceof GitHubRelease.Problem?e.getMessage():
            "Check your internet connection and try again. You can still practice offline.";
        new AlertDialog.Builder(a).setTitle("Update unavailable").setMessage(message).setPositiveButton("OK",null).show();
    }
    void check(){check(true);}
    private void check(boolean manual){
        if(busy){if(manual)note("An update check is already in progress.");return;}
        busy=true;
        prefs.edit().putLong(LAST,System.currentTimeMillis()).apply();
        AlertDialog dialog=manual?progress("Checking GitHub…"):null;
        network.execute(()->{
            GitHubRelease release=null;
            Exception failure=null;
            try{release=GitHubRelease.latest(GitHubRelease.HTTPS);}
            catch(Exception e){failure=e;}
            GitHubRelease result=release;
            Exception error=failure;
            a.runOnUiThread(()->{
                busy=false;
                if(a.isDestroyed()||a.isFinishing())return;
                boolean show=manual&&dialog.isShowing()&&a.activeScreen();
                if(manual)dialog.dismiss();
                if(result!=null){
                    prefs.edit().putInt(AVAILABLE,result.build).apply();
                    a.updateBadge();
                }
                if(!show)return;
                if(error!=null){problem(error);return;}
                if(!available()){note("You have the latest Rangebook build.");return;}
                offer(result);
            });
        });
    }
    private void offer(GitHubRelease release){
        String title="Update to Rangebook "+release.version+"?";
        String size=android.text.format.Formatter.formatShortFileSize(a,release.size);
        new AlertDialog.Builder(a).setTitle(title)
            .setMessage("Build "+release.build+"   ·   "+size+
                "\n\nDownload and verify the APK from GitHub. Android will ask before installing. Your library stays on this phone.")
            .setNegativeButton("Later",null).setPositiveButton("Download",(d,i)->download(release)).show();
    }
    private void ready(byte[] verified){
        if(a.getPackageManager().canRequestPackageInstalls()){install(verified);return;}
        new AlertDialog.Builder(a).setTitle("Update verified")
            .setMessage("The signing certificate matches this app. Allow installs from Rangebook in Android settings and return here to confirm the update.")
            .setNegativeButton("Later",null).setPositiveButton("Open settings",(d,i)->{
                try{
                    waitingForPermission=verified;
                    a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));
                }catch(ActivityNotFoundException|SecurityException e){
                    waitingForPermission=null;
                    note("Install permission unavailable. Check Android settings.");
                }
            }).show();
    }
    private void install(byte[] verified){
        if(a.recording()||!a.activeScreen())return;
        busy=true;
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Opening Android installer…")
            .setCancelable(false).setView(new ProgressBar(a)).show();
        network.execute(()->{
            try{InstallResult.request(a,verified);}
            catch(Exception e){a.runOnUiThread(()->note("Couldn’t start installation. Check permissions and free space."));}
            finally{a.runOnUiThread(()->{busy=false;if(!a.isDestroyed())dialog.dismiss();});}
        });
    }
    private void download(GitHubRelease release){
        if(a.recording()||busy){note("Stop the camera and disconnect Square before updating.");return;}
        busy=true;
        AlertDialog dialog=progress("Downloading and verifying…");
        Future<?> job=network.submit(()->{
            byte[] apk=null;
            File temp=null;
            Exception failure=null;
            try{
                apk=release.download(GitHubRelease.HTTPS);
                temp=File.createTempFile("rangebook-update-",".apk",a.getCacheDir());
                try(FileOutputStream out=new FileOutputStream(temp)){out.write(apk);}
                release.verify(a,temp);
            }catch(Exception e){failure=e;}
            finally{if(temp!=null)temp.delete();}
            Exception error=failure;
            byte[] verified=apk;
            a.runOnUiThread(()->{
                busy=false;
                if(a.isDestroyed()||a.isFinishing()||!dialog.isShowing())return;
                dialog.dismiss();
                if(!a.activeScreen()||a.recording())return;
                if(error!=null){problem(error);return;}
                ready(verified);
            });
        });
        dialog.setOnDismissListener(d->{if(!job.isDone()){job.cancel(true);busy=false;}});
    }
}
