package com.rangebook.camera;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.widget.*;
import java.util.Arrays;
import static com.rangebook.camera.MainActivity.*;

final class PlanMenu {
    private final MainActivity a;
    private final PlanAccount account;
    private final Runnable changed;
    PlanMenu(MainActivity a,Runnable changed){
        this.a=a;this.changed=changed;account=a.phone.account;
    }
    private void message(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    private void browser(Uri url){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,url).addCategory(Intent.CATEGORY_BROWSABLE));}
        catch(ActivityNotFoundException e){account.cancel();message("Install a browser to sign in.");}
    }
    void manage(){browser(Uri.parse("https://chatgpt.com/settings/usage"));}
    private void error(Exception e){
        if(a.isDestroyed())return;
        String message=e instanceof PhoneLibrary.RejectedMessage?e.getMessage():"Couldn’t complete the ChatGPT request. Check the connection and retry.";
        new AlertDialog.Builder(a).setTitle("ChatGPT").setMessage(message).setPositiveButton("OK",null).show();
        changed.run();
    }
    private void login(boolean another){
        if(account.active()){message("Finish the pending browser sign-in.");return;}
        message("Complete sign-in in your browser, then return to Rangebook.");
        account.worker.execute(()->{
            try{
                account.login(uri->a.runOnUiThread(()->{
                    if(!a.isDestroyed())browser(uri);else account.cancel();
                }),another);
                a.runOnUiThread(()->{
                    if(a.isDestroyed())return;
                    SharedPreferences prefs=a.getSharedPreferences("studio",Context.MODE_PRIVATE);
                    a.phone.coach.setPreferredProvider("chatgpt");
                    if(!prefs.getBoolean("planWelcome",false)){
                        prefs.edit().putBoolean("planWelcome",true).apply();
                        new AlertDialog.Builder(a).setTitle("ChatGPT connected").setMessage(
                            "Confirmed swing reviews use your ChatGPT plan. All golfers on this phone share that allowance. Manage usage in ChatGPT settings.")
                            .setPositiveButton("Continue",null).setNeutralButton("Manage usage",(d,i)->manage()).show();
                    }else message("ChatGPT connected");
                    changed.run();
                });
            }catch(Exception e){a.runOnUiThread(()->error(e));}
        });
    }
    private void models(){
        message("Checking available models…");
        account.worker.execute(()->{
            try{
                String[] options=account.models();
                a.runOnUiThread(()->{
                    if(a.isDestroyed())return;
                    a.choose("Review model",options,Arrays.asList(options).indexOf(account.model()),i->account.worker.execute(()->{
                        try{account.select(options[i]);a.runOnUiThread(changed);}
                        catch(Exception e){a.runOnUiThread(()->error(e));}
                    }));
                });
            }catch(Exception e){a.runOnUiThread(()->error(e));}
        });
    }
    private void logout(){
        account.cancel();
        account.worker.execute(()->{
            try{account.logout();a.runOnUiThread(()->{if(!a.isDestroyed()){changed.run();message("Signed out on this phone.");}});}
            catch(Exception e){a.runOnUiThread(()->error(e));}
        });
    }
    void show(){
        LinearLayout v=a.line(false);
        v.setPadding(a.dp(18),a.dp(12),a.dp(18),a.dp(10));
        ScrollView scroll=new ScrollView(a);scroll.addView(v);
        AlertDialog d=new AlertDialog.Builder(a).setTitle("ChatGPT on this phone").setView(scroll).setNegativeButton("Close",null).create();
        boolean linked=!account.email().isEmpty();
        if(linked)v.addView(a.text(account.email(),16,INK));
        v.addView(a.text(account.ready()?"Using ChatGPT plan   ·   "+account.model():
            "Eligible ChatGPT plans can review one or two swings. You’ll see exactly what is shared and confirm every request.",15,INK));
        v.addView(a.text("This sign-in is shared by golfers on this phone. Local coaching needs no account.",14,MUTED));
        if(account.active())a.add(v,a.button("Cancel pending sign-in",PAPER,()->{d.dismiss();account.cancel();}),0,48);
        else if(account.broken())v.addView(a.text("This phone can no longer unlock the saved session. Sign out and reconnect.",14,INK));
        else if(!account.ready()){
            a.add(v,a.button("Continue with ChatGPT",INK,()->{d.dismiss();login(false);}),0,50);
            if(!linked&&account.registered())a.add(v,a.button("Use a different account",PAPER,()->{d.dismiss();login(true);}),0,48);
        }
        if(linked){
            a.add(v,a.button("Use ChatGPT as default AI",INK,()->{
                a.phone.coach.setPreferredProvider("chatgpt");
                d.dismiss();
                changed.run();
                message("Switched active AI coach to ChatGPT.");
            }),0,46);
            a.add(v,a.button("Choose model",GREEN,()->{d.dismiss();models();}),0,48);
            a.add(v,a.button("Manage usage",PAPER,this::manage),0,46);
        }
        if(linked||account.broken())a.add(v,a.button("Sign out",PAPER,()->{d.dismiss();logout();}),0,46);
        d.show();
    }
}
