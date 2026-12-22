package com.rangebook.camera;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.widget.Toast;
import java.io.*;

/** Private, explicit callback for a user-requested update. Android presents the final confirmation. */
public final class InstallResult extends BroadcastReceiver {
    static void request(Context context,byte[] apk)throws Exception{
        PackageInstaller installer=context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length);
        int id=installer.createSession(params);
        try(PackageInstaller.Session session=installer.openSession(id)){
            try(OutputStream out=session.openWrite("base.apk",0,apk.length)){
                out.write(apk);
                session.fsync(out);
            }
            // PackageInstaller supplies status and the confirmation intent in this pending intent.
            PendingIntent reply=PendingIntent.getBroadcast(context,id,new Intent(context,InstallResult.class),
                PendingIntent.FLAG_MUTABLE|PendingIntent.FLAG_CANCEL_CURRENT);
            session.commit(reply.getIntentSender());
        }catch(Exception e){
            installer.abandonSession(id);
            throw e;
        }
    }
    @SuppressWarnings("deprecation")
    @Override public void onReceive(Context context,Intent intent){
        int result=intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);
        if(result==PackageInstaller.STATUS_SUCCESS)return;
        if(result==PackageInstaller.STATUS_PENDING_USER_ACTION){
            Intent prompt=intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if(prompt!=null){
                try{context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));return;}
                catch(ActivityNotFoundException|SecurityException ignored){}
            }
        }
        Toast.makeText(context,result==PackageInstaller.STATUS_FAILURE_ABORTED
            ?"Update cancelled.":"Update not installed. Keep the current app and retry from Settings.",Toast.LENGTH_LONG).show();
    }
}
