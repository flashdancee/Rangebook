package com.rangebook.camera;

import android.app.AlertDialog;
import android.graphics.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Six-frame Swing Review setup, consent preview, and live camera AlignmentPreview for Coach. */
final class CoachReviewDialog {
    private static final String[] GOALS={"General improvement","Contact","Direction","Distance and power",
        "Slice or hook","Balance","Tempo"};

    private CoachReviewDialog(){}

    private static Button pick(MainActivity a,String name,String[] values,int[] choices,int field){
        Button b=a.button(name+"  ·  "+values[choices[field]]+"   ▾",SURFACE2,()->{});
        b.setOnClickListener(v->a.choose(name,values,choices[field],index->{
            choices[field]=index;
            b.setText(name+"  ·  "+values[index]+"   ▾");
        }));
        return b;
    }

    private static int match(String[] values,String text){
        for(int i=1;i<values.length;i++)if(values[i].equalsIgnoreCase(text))return i;
        return 0;
    }

    private static String label(JSONObject r){
        String stamp=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
            .format(new Date(r.optLong("created")*1000));
        return stamp+"   ·   "+r.optString("club")+"   "+r.optString("view");
    }

    static void setup(Coach coach,ReviewHub hub,JSONObject[] shots,double[] hits){
        MainActivity a=hub.a;
        LinearLayout form=hub.panel();
        form.addView(hub.caption(hub.golfer+"   ·   PHONE PREVIEW"));
        form.addView(a.text("Choose what to work on. No frames go to Google Gemini until you confirm the preview.",14,MUTED));
        int[] goal={0};
        a.add(form,pick(a,"Focus",GOALS,goal,0),0,52);
        CheckBox training=new CheckBox(a);
        training.setText("Include training goals, cues and progress");
        training.setTextColor(INK);
        training.setTextSize(14);
        training.setMinHeight(a.dp(48));
        form.addView(training);
        form.addView(a.text("Optional for this review only. Check the exact details with the frames before sending.",13,MUTED));
        String[] previous={""};
        Button context=a.button("Previous review  ·  None   ▾",SURFACE2,()->{});
        TextView quote=a.text("",13,MUTED);
        context.setOnClickListener(v->{
            if(!coach.isLoaded()){coach.fetchNow();hub.note("Loading history. Try again shortly.");return;}
            JSONArray items=coach.savedReviews();
            if(items.length()==0){hub.note("No previous reviews for this golfer.");return;}
            String[] labels=new String[items.length()+1];
            labels[0]="None";
            int selected=0;
            for(int i=0;i<items.length();i++){
                JSONObject r=items.optJSONObject(i);
                labels[i+1]=r.optString("focus")+"\n"+label(r);
                if(r.optString("id").equals(previous[0]))selected=i+1;
            }
            a.choose("Include one previous review",labels,selected,i->{
                JSONObject r=i==0?null:items.optJSONObject(i-1);
                previous[0]=r==null?"":r.optString("id");
                context.setText("Previous review  ·  "+(r==null?"None":r.optString("focus"))+"   ▾");
                quote.setText(r==null?"":r.optString("review"));
            });
        });
        a.add(form,context,0,52);
        form.addView(quote);
        String[] hands={"Omit","RH","LH"},views={"Omit","Face on","Down the line"};
        String[] clubs=new String[a.clubs.length+1];
        clubs[0]="Omit";
        System.arraycopy(a.clubs,0,clubs,1,a.clubs.length);
        int[][] fields=new int[shots.length][3];
        for(int i=0;i<shots.length;i++){
            JSONObject shot=shots[i];
            form.addView(hub.title((shots.length>1?(i==0?"A   ·   ":"B   ·   "):"")+ReviewHub.date(shot),17));
            int[] f=fields[i];
            f[0]=match(clubs,shot.optString("club"));
            if(f[0]==0)f[0]=Arrays.asList(Square.CLUBS).indexOf(shot.optString("club"))+1;
            f[1]=match(hands,shot.optString("hand"));
            if(f[1]==0)f[1]=a.left()?2:1;
            f[2]=match(views,shot.optString("view"));
            a.pair(form,pick(a,"Club",clubs,f,0),pick(a,"Hand",hands,f,1));
            a.add(form,pick(a,"View",views,f,2),0,48);
            form.addView(a.text(hits[i]<0?"Even spacing across the clip":String.format(Locale.US,"Impact cue   ·   %.3f s",hits[i]),13,MUTED));
        }
        int owner=hub.owner;
        new AlertDialog.Builder(a).setTitle("Swing review").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).setPositiveButton("Preview frames",(d,which)->{
                if(owner!=hub.owner)return;
                try{
                    JSONArray clips=new JSONArray();
                    for(int i=0;i<shots.length;i++){
                        int[] f=fields[i];
                        clips.put(new JSONObject().put("id",shots[i].getString("id")).put("key",shots[i].getString("key"))
                            .put("impact",hits[i]>=0?hits[i]:JSONObject.NULL)
                            .put("club",f[0]==0?"":Square.CLUBS[f[0]-1]).put("view",f[2]==0?"":views[f[2]])
                            .put("hand",f[1]==0?"":hands[f[1]]));
                    }
                    JSONObject body=new JSONObject().put("op","preview").put("focus",GOALS[goal[0]]).put("clips",clips);
                    if(training.isChecked())body.put("useProfile",true);
                    if(!previous[0].isEmpty())body.put("previous",previous[0]);
                    preview(coach,hub,body,shots.length);
                }catch(JSONException e){hub.note("Could not prepare swing preview.");}
            }).show();
        coach.fetchNow();
    }

    private static void preview(Coach coach,ReviewHub hub,JSONObject body,int count){
        MainActivity a=hub.a;
        AlertDialog wait=new AlertDialog.Builder(a).setTitle("Preparing frames…")
            .setMessage("Selecting six frames on this phone. Nothing has been sent.")
            .setNegativeButton("Cancel",null).show();
        hub.call("coach",body,data->{
            if(!wait.isShowing())return;
            wait.dismiss();
            try{consent(coach,hub,data,count);}
            catch(Exception e){hub.note("Preview incomplete. No review was sent.");}
        },e->{
            if(!wait.isShowing())return;
            wait.dismiss();
            hub.note(ReviewHub.problem(e));
        });
    }

    private static String readings(JSONObject launch)throws JSONException{
        ArrayList<String> parts=new ArrayList<>();
        String[] names={"hand","club","view","speed","vla","hla","axis","spin","path","face","faceToPath","attack","loft","smash"};
        String[] units={"","",""," m/s ball speed","° launch","° start","° spin axis"," rpm","° path","° face","° face-to-path","° AoA","° loft"," smash"};
        for(int i=0;i<names.length;i++)if(launch.has(names[i]))parts.add(launch.getString(names[i])+units[i]);
        return parts.isEmpty()?"No launch data or club details":String.join("   ·   ",parts);
    }

    private static void consent(Coach coach,ReviewHub hub,JSONObject data,int count)throws Exception{
        MainActivity a=hub.a;
        String ticket=data.getString("ticket"),provider=data.getString("destination");
        JSONArray sheets=data.getJSONArray("sheets");
        if(sheets.length()!=count||ticket.isEmpty()||provider.isEmpty())throw new JSONException("Incomplete preview");
        LinearLayout form=hub.panel();
        form.addView(hub.title(data.getString("focus"),20));
        form.addView(a.text(provider+"   ·   "+data.getString("model"),14,INK));
        form.addView(a.text(data.optBoolean("connected")
            ?"Using "+provider+"   ·   "+data.optString("model")
            :"Connect Google Gemini in Settings → AI Coach to send a review.",14,MUTED));
        for(int i=0;i<count;i++){
            JSONObject sheet=sheets.getJSONObject(i);
            byte[] jpeg=Base64.decode(sheet.getString("image"),Base64.DEFAULT);
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,options);
            if(options.outWidth<=0||options.outHeight<=0||options.outWidth>2304||options.outHeight>1600)throw new JSONException("Unexpected sheet size");
            Bitmap bitmap=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
            if(bitmap==null)throw new JSONException("Missing image");
            form.addView(hub.caption((i==0?"A":"B")+"   ·   SIX FRAMES   ·   TAP TO ENLARGE"));
            ImageView image=new ImageView(a);
            image.setImageBitmap(bitmap);
            image.setAdjustViewBounds(true);
            image.setContentDescription("Six swing frames in time order. Tap to enlarge.");
            image.setOnClickListener(v->{
                ImageView large=new ImageView(a);
                large.setImageBitmap(bitmap);
                large.setAdjustViewBounds(true);
                HorizontalScrollView strip=new HorizontalScrollView(a);
                strip.addView(large,a.dp(768),a.dp(Math.round(768f*bitmap.getHeight()/bitmap.getWidth())));
                ScrollView vertical=new ScrollView(a);
                vertical.addView(strip);
                new AlertDialog.Builder(a).setView(vertical).setNegativeButton("Back",null).show();
            });
            a.add(form,image,0,-2);
            form.addView(a.text(readings(sheet.getJSONObject("launch")),14,INK));
            JSONArray offsets=sheet.optJSONArray("offsets");
            form.addView(a.text(offsets==null?"Even spacing across the clip":"Seconds from impact   "+offsets.join(", "),13,MUTED));
        }
        String training=data.optString("training","");
        if(!training.isEmpty()){
            form.addView(hub.caption("INCLUDED TRAINING DETAILS"));
            form.addView(a.text(training,14,INK));
        }
        String context=data.optString("context","");
        if(!context.isEmpty()){
            form.addView(hub.caption("INCLUDED PREVIOUS REVIEW"));
            form.addView(a.text(context,14,INK));
        }
        form.addView(a.text("Share these frames, details, focus and any displayed context with "+provider+
            "? Get permission from everyone pictured. The full video stays in your library. Preview expires in three minutes.",14,INK));
        int owner=hub.owner;
        if(!data.optBoolean("connected")){
            new AlertDialog.Builder(a).setTitle("Local preview").setView(hub.scroll(form))
                .setPositiveButton("Connect Gemini",(d,i)->a.geminiOptions())
                .setNegativeButton("Close",null).show();
            return;
        }
        Button send=a.button("Send to "+provider,GREEN,()->{});
        a.add(form,send,0,52);
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Confirm AI review").setView(hub.scroll(form))
            .setNegativeButton("Cancel",null).show();
        send.setOnClickListener(v->{
            send.setEnabled(false);
            dialog.dismiss();
            if(owner!=hub.owner)return;
            try{
                JSONObject confirmation=new JSONObject().put("op","confirm").put("confirmed",true)
                    .put("ticket",ticket).put("background",true);
                hub.call("coach",confirmation,result->{
                    String id=result.optString("job");
                    if(id.isEmpty()){hub.note("Check Coach history for your result.");return;}
                    coach.watchJob(id);
                },e->hub.note(ReviewHub.problem(e)+" Check Coach before retrying."));
            }catch(JSONException e){hub.note("Open a new preview.");}
        });
    }

    static final class AlignmentPreview extends View {
        private Bitmap frame;
        private final Paint imgPaint=new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint guidePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBg=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeText=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst=new RectF();
        private final float density;

        AlignmentPreview(MainActivity a){
            super(a);
            density=a.getResources().getDisplayMetrics().density;
            setBackgroundColor(0xff081f19);
            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setColor(0x99d6f879);
            guidePaint.setStrokeWidth(1.5f*density);
            guidePaint.setPathEffect(new DashPathEffect(new float[]{8f*density,6f*density},0));
            badgeBg.setColor(0xb8103a29);
            badgeText.setColor(GREEN);
            badgeText.setTextSize(11f*density);
            badgeText.setTypeface(Typeface.DEFAULT_BOLD);
        }
        void setFrame(Bitmap b){frame=b;invalidate();}
        @Override protected void onDraw(Canvas c){
            int w=getWidth(),h=getHeight();
            if(w<1||h<1)return;
            if(frame!=null&&!frame.isRecycled()){
                float scale=Math.min(w/(float)frame.getWidth(),h/(float)frame.getHeight());
                float dw=frame.getWidth()*scale,dh=frame.getHeight()*scale;
                float left=(w-dw)/2f,top=(h-dh)/2f;
                dst.set(left,top,left+dw,top+dh);
                c.drawBitmap(frame,null,dst,imgPaint);
            }
            c.drawLine(w/2f,h*.08f,w/2f,h*.92f,guidePaint);
            c.drawLine(w*.12f,h*.78f,w*.88f,h*.78f,guidePaint);
            float pad=6f*density;
            String label="ALIGNMENT PREVIEW · TAP TO ENLARGE";
            float tw=badgeText.measureText(label);
            c.drawRoundRect(pad,pad,pad*3+tw,pad*3+12f*density,6f*density,6f*density,badgeBg);
            c.drawText(label,pad*2,pad*2+10f*density,badgeText);
        }
    }
}
