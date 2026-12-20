package com.rangebook.camera;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;
import static com.rangebook.camera.Training.*;

final class TrainingStats {
    private final Training t;
    private final ReviewHub hub;
    private final MainActivity a;
    private boolean wedges,consistency;
    private String selected="",shape="",clip="";
    private int limit=8;

    TrainingStats(Training t){this.t=t;hub=t.hub;a=t.a;}
    void reset(){
        wedges=consistency=false;
        selected=shape=clip="";
        limit=8;
    }
    void focus(String id){consistency=true;clip=id;limit=8;}
    void bag(LinearLayout feed){
        LinearLayout tabs=a.line(true);
        t.choices(tabs,new String[]{"Clubs & gaps","Wedge matrix"},wedges?1:0,i->{wedges=i==1;t.render(true);});
        feed.addView(tabs);
        if(wedges){matrix(feed);return;}
        JSONArray rows=t.rows("bag");
        LinearLayout heading=a.line(true);
        a.add(heading,hub.title("Your bag",22),1,-2);
        heading.addView(a.button("+ Add club",INK,t.forms::addClub),a.dp(112),a.dp(48));
        feed.addView(heading);
        feed.addView(a.text("Median carry from up to 30 stock shots. Gaps compare clubs with five or more readings.",14,MUTED));
        if(rows.length()==0)feed.addView(a.text("Add equipment to track carry and gaps.",15,INK));
        for(int i=0;i<rows.length();i++){
            JSONObject item=rows.optJSONObject(i);
            String code=str(item,"code"),flag=str(item,"flag"),above=str(item,"above");
            LinearLayout card=t.card(feed,Color.WHITE);
            LinearLayout header=a.line(true);
            a.add(header,hub.caption(code+(item.isNull("loft")?"":"   ·   "+number(item,"loft","°"))+"   ·   "+
                item.optInt("n")+" SHOTS"),1,-2);
            Button edit=a.button("Edit",PAPER,()->t.forms.equipment(code));
            edit.setContentDescription("Edit "+t.club(code));
            header.addView(edit,a.dp(64),a.dp(48));
            card.addView(header);
            card.addView(hub.title(str(item,"label").isEmpty()?t.club(code):str(item,"label"),19));
            if(item.optInt("n")>0){
                LinearLayout numbers=a.line(true);
                t.metric(numbers,"Carry",number(item,"carry"," yd"),false);
                t.metric(numbers,"Ball speed",number(item,"speed"," mph"),false);
                t.metric(numbers,above.isEmpty()?"Gap":"Gap to "+above,number(item,"gap"," yd"),false);
                card.addView(numbers);
                card.addView(a.text("Range  "+number(item,"low","")+"–"+number(item,"high"," yd")+
                    (item.optBoolean("estimated")?"   ·   Includes estimates":""),13,MUTED));
            }
            if(!flag.isEmpty())card.addView(a.text(flag,14,CLAY));
            if(t.active()==null)t.action(card,"Train gapping   ·   "+code,SAGE,()->t.forms.start("gapping",code,""));
        }
    }
    private void matrix(LinearLayout feed){
        feed.addView(hub.title("Wedge matrix",22));
        feed.addView(a.text("Median carry in yards by backswing length. Tap a cell to train five shots. Each cell shows the number of readings.",14,MUTED));
        JSONArray clubs=t.rows("clubs"),lengths=t.rows("lengths"),matrix=t.rows("matrix");
        LinearLayout card=t.card(feed,Color.WHITE),labels=a.line(true);
        labels.addView(a.text("Club",12,MUTED),a.dp(39),-2);
        for(int col=0;col<lengths.length();col++){
            String length=lengths.optString(col);
            TextView title=a.text(length.equals("Three-quarter")?"¾":length,12,INK);
            title.setGravity(Gravity.CENTER);
            title.setPadding(0,0,0,0);
            title.setContentDescription(length);
            a.add(labels,title,1,38);
        }
        card.addView(labels);
        for(int i=0;i<clubs.length();i++){
            String code=str(clubs.optJSONObject(i),"code");
            if(!TrainingMath.wedge(code))continue;
            LinearLayout row=a.line(true);
            TextView label=a.text(code,14,INK);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(label,a.dp(39),-2);
            for(int j=0;j<lengths.length();j++){
                String length=lengths.optString(j);
                JSONObject found=null;
                for(int k=0;k<matrix.length();k++){
                    JSONObject m=matrix.optJSONObject(k);
                    if(code.equals(str(m,"club"))&&length.equals(str(m,"length"))){found=m;break;}
                }
                int n=found==null?0:found.optInt("n");
                String value=number(found,"carry","");
                Button cell=a.button(n==0?"+":value+"\n("+n+")",n>=5?SAGE:PAPER,
                    ()->t.forms.start("wedge",code,length));
                cell.setTextSize(n==0?20:13);
                cell.setPadding(0,0,0,0);
                cell.setContentDescription(t.club(code)+" · "+length+" · "+(n>0?value+" yards · "+n+" readings":"Train"));
                a.add(row,cell,1,62);
            }
            card.addView(row);
        }
        feed.addView(a.text("¾ means three-quarter. Readings from a monitor use estimated carry. Select the matching wedge before hitting.",13,MUTED));
        if(t.active()==null)t.action(feed,"Start wedge practice",INK,()->t.forms.start("wedge","",""));
    }
    void stats(LinearLayout feed,boolean pointsReady){
        LinearLayout bar=a.line(true);
        t.choices(bar,new String[]{"Dispersion","Consistency"},consistency?1:0,i->{
            consistency=i==1;clip="";limit=8;t.render(true);
        });
        feed.addView(bar);
        t.action(feed,"Club   ·   "+(t.filter().isEmpty()?"All clubs":t.club(t.filter()))+"  ▾",Color.WHITE,this::chooseClub);
        if(consistency)consistency(feed);
        else if(pointsReady)dispersion(feed);
        else feed.addView(a.text("Waiting for club readings…",14,MUTED));
    }
    private void chooseClub(){
        JSONArray clubs=t.rows("clubs");
        String[] labels=new String[clubs.length()+1],codes=new String[labels.length];
        labels[0]="All clubs";codes[0]="";
        for(int i=1;i<labels.length;i++){
            JSONObject club=clubs.optJSONObject(i-1);
            labels[i]=str(club,"name");codes[i]=str(club,"code");
        }
        int scope=t.scope;
        a.choose("Filter by club",labels,Arrays.asList(codes).indexOf(t.filter()),i->{
            if(scope!=t.scope)return;
            clip=selected=shape="";
            limit=8;
            t.filter(codes[i]);
        });
    }
    private void dispersion(LinearLayout feed){
        JSONArray all=t.rows("points");
        if(all.length()==0){
            feed.addView(hub.title("Shot dispersion",21));
            feed.addView(a.text("No readings yet. Complete a drill or sync measured shots to see carry and direction here.",14,MUTED));return;
        }
        Map<String,Integer> counts=new LinkedHashMap<>();
        int estimated=0;
        for(int i=0;i<all.length();i++){
            JSONObject point=all.optJSONObject(i);
            counts.merge(str(point,"shape"),1,Integer::sum);
            if(point.optBoolean("estimated"))estimated++;
        }
        if(!counts.containsKey(shape))shape="";
        JSONArray points=new JSONArray();
        int index=0;
        for(int i=0;i<all.length();i++){
            JSONObject p=all.optJSONObject(i);
            if(!shape.isEmpty()&&!shape.equals(str(p,"shape")))continue;
            if(selected.equals(str(p,"id")))index=points.length();
            points.put(p);
        }
        feed.addView(hub.title("Shot dispersion",22));
        LinearLayout legend=a.line(true);
        legend.addView(a.text("●  "+estimated+" estimated",13,DispersionPlot.ESTIMATE));
        legend.addView(a.text("●  "+(all.length()-estimated)+" entered",13,INK));
        feed.addView(legend);
        HorizontalScrollView strip=new HorizontalScrollView(a);
        LinearLayout badges=a.line(true);
        strip.addView(badges);
        addBadge(badges,"",all.length());
        counts.forEach((key,n)->addBadge(badges,key,n));
        feed.addView(strip);
        LinearLayout card=t.card(feed,Color.WHITE);
        LinearLayout details=a.line(false);
        int[] position={index};
        DispersionPlot plot=new DispersionPlot(a,points,index);
        int height=Math.max(232,Math.min(345,a.getResources().getConfiguration().screenHeightDp*36/100));
        a.add(card,plot,0,height);
        LinearLayout selector=a.line(true);
        Button newer=a.button("‹ Newer",PAPER,()->{});
        Button older=a.button("Older ›",PAPER,()->{});
        TextView count=a.text("",13,MUTED);
        count.setGravity(Gravity.CENTER);
        a.add(selector,newer,1,48);
        a.add(selector,count,1,-2);
        a.add(selector,older,1,48);
        card.addView(selector);
        card.addView(details);
        Runnable update=()->{
            int i=position[0];
            plot.select(i);
            newer.setEnabled(i>0);newer.setAlpha(i>0?1:.4f);
            older.setEnabled(i<points.length()-1);older.setAlpha(older.isEnabled()?1:.4f);
            count.setText((i+1)+" / "+points.length());
            details.removeAllViews();
            JSONObject p=points.optJSONObject(i);
            if(p.optLong("at")>0)details.addView(a.text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
                .format(new Date(p.optLong("at")*1000)),12,MUTED));
            t.point(details,p);
        };
        plot.onSelect(i->{position[0]=i;selected=str(points.optJSONObject(i),"id");update.run();});
        newer.setOnClickListener(v->{position[0]--;selected=str(points.optJSONObject(position[0]),"id");update.run();});
        older.setOnClickListener(v->{position[0]++;selected=str(points.optJSONObject(position[0]),"id");update.run();});
        update.run();
        feed.addView(a.text("Tap a dot to see its shot. Both axes use the same yard scale. The dashed outline shows one standard deviation for groups of three or more.",13,MUTED));
    }
    private void addBadge(LinearLayout badges,String key,int count){
        Button badge=a.button((key.isEmpty()?"All":key)+"  "+count,key.equals(shape)?INK:SAGE,()->{
            selected="";shape=key;t.render(false);
        });
        badge.setSelected(key.equals(shape));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,a.dp(48));
        params.setMargins(a.dp(3),a.dp(3),a.dp(3),a.dp(3));
        badges.addView(badge,params);
        if(badge.isSelected())badge.post(()->{
            if(badges.getParent() instanceof HorizontalScrollView){
                HorizontalScrollView strip=(HorizontalScrollView)badges.getParent();
                strip.scrollTo(badge.getLeft()-(strip.getWidth()-badge.getWidth())/2,0);
            }
        });
    }
    private void consistency(LinearLayout feed){
        feed.addView(hub.title("Video consistency",22));
        feed.addView(a.text("Mark at least three other tracked swings with the same club, view and hand. Higher scores mean closer movement to your baseline.",14,MUTED));
        JSONArray scores=t.rows("scores");
        JSONObject pinned=find(scores,"clip",clip);
        if(!clip.isEmpty()&&pinned==null)feed.addView(a.text("This swing has no local score yet. Check its view, club and tracking.",14,CLAY));
        if(pinned!=null)scoreCard(feed,pinned);
        int n=0;
        for(int i=0;i<scores.length();i++){
            JSONObject s=scores.optJSONObject(i);
            if(s==pinned||!t.filter().isEmpty()&&!t.filter().equals(str(s,"club")))continue;
            if(++n<=limit)scoreCard(feed,s);
        }
        if(n>limit)t.action(feed,"Show more swings",INK,()->{limit+=8;t.render(false);});
        if(n==0&&pinned==null)feed.addView(a.text("Save a practice video with a known club and camera view to start building a baseline.",14,MUTED));
    }
    private void scoreCard(LinearLayout parent,JSONObject s){
        String id=str(s,"clip");
        int n=s.optInt("n");
        boolean ref=s.optBoolean("reference"),ready=n>=3&&!s.isNull("score");
        JSONArray metrics=array(s,"metrics");
        LinearLayout card=t.card(parent,ref?SAGE:Color.WHITE);
        card.addView(hub.caption((ref?"★  REFERENCE   ·   ":"")+str(s,"view")+"   ·   "+str(s,"hand")));
        LinearLayout head=a.line(true);
        a.add(head,hub.title(t.club(str(s,"club")),20),1,-2);
        if(ready)head.addView(hub.title(score(s)+" / 100",20));
        card.addView(head);
        JSONObject swing=hub.byId(id);
        if(swing!=null)card.addView(a.text(ReviewHub.date(swing),13,MUTED));
        card.addView(a.text(n+" compatible reference"+(n==1?"":"s")+(ready?"":metrics.length()<2?
            "   ·   Needs tracking and timing":n<3?"   ·   Need "+(3-n)+" more":"   ·   Need two shared metrics"),13,MUTED));
        if(metrics.length()>0){
            metricRow(card,"Metric","Swing","Median",true);
            for(int i=0;i<metrics.length();i++){
                JSONObject m=metrics.optJSONObject(i);
                String unit=str(m,"unit");
                metricRow(card,str(m,"name"),measure(m,"value",unit),n>=3?measure(m,"baseline",unit):"—",false);
            }
        }
        LinearLayout buttons=a.line(true);
        a.add(buttons,a.button("Replay",PAPER,()->hub.trainingReplay(id)),1,48);
        if(ref||metrics.length()>=2)a.add(buttons,a.button(ref?"Unmark reference":"Mark reference",INK,()->
            t.post(json("op","reference","clip",id,"enabled",!ref))),1.6f,48);
        card.addView(buttons);
    }
    private String measure(JSONObject metric,String key,String unit){
        if(metric.isNull(key))return "—";
        return String.format(Locale.US,"%.2f",metric.optDouble(key))+unit;
    }
    private void metricRow(LinearLayout card,String metric,String value,String baseline,boolean heading){
        LinearLayout row=a.line(true);
        for(String field:new String[]{metric,value,baseline}){
            TextView text=a.text(field,heading?12:13,heading?MUTED:INK);
            boolean label=row.getChildCount()==0;
            if(!label)text.setGravity(Gravity.END);
            a.add(row,text,label?1.3f:1,-2);
        }
        card.addView(row);
    }
}
