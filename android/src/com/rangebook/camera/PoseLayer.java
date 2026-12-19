package com.rangebook.camera;

import android.content.Context;
import android.view.View;
import android.graphics.*;
import org.json.JSONArray;

/** Coordinates are normalized to the rotated picture, excluding any letterboxing. */
final class PoseLayer extends View {
    private static final int[][] BONES={{11,12},{11,23},{12,24},{23,24},{11,13},{13,15},{12,14},
        {14,16},{23,25},{25,27},{24,26},{26,28},{27,31},{28,32}};
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final float density;
    JSONArray frames;
    boolean bones=true,trail;
    int time,start;
    PoseLayer(Context c){
        super(c);
        density=getResources().getDisplayMetrics().density;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }
    private int nearest(int millis){
        int left=0,right=frames.length()-1;
        while(left<right){
            int mid=(left+right)/2;
            if(frames.optJSONArray(mid).optDouble(0)*1000<millis)left=mid+1;else right=mid;
        }
        if(left>0&&millis*2<(frames.optJSONArray(left-1).optDouble(0)+frames.optJSONArray(left).optDouble(0))*1000)left--;
        return left;
    }
    private JSONArray point(int index,int id){
        JSONArray pose=frames.optJSONArray(index).optJSONArray(1);
        JSONArray p=pose==null?null:pose.optJSONArray(id);
        if(p==null||!(p.optDouble(2)>=.5))return null;
        double x=p.optDouble(0),y=p.optDouble(1);
        return x>=0&&y>=0&&x<=1&&y<=1?p:null;
    }
    private float x(JSONArray p){return (float)p.optDouble(0)*getWidth();}
    private float y(JSONArray p){return (float)p.optDouble(1)*getHeight();}
    private void stroke(Canvas c,int color){
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xb0092e27);paint.setStrokeWidth(4*density);
        c.drawPath(path,paint);
        paint.setColor(color);paint.setStrokeWidth(2*density);
        c.drawPath(path,paint);
    }
    private void dot(Canvas c,JSONArray p,int color){
        if(p==null)return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff092e27);c.drawCircle(x(p),y(p),3.4f*density,paint);
        paint.setColor(color);c.drawCircle(x(p),y(p),2.5f*density,paint);
    }
    @Override protected void onDraw(Canvas c){
        if(frames==null||frames.length()==0||(!bones&&!trail))return;
        int current=nearest(time);
        if(Math.abs(frames.optJSONArray(current).optDouble(0)*1000-time)>150)return;
        if(bones){
            path.rewind();
            for(int[] pair:BONES){
                JSONArray from=point(current,pair[0]),to=point(current,pair[1]);
                if(from!=null&&to!=null){
                    path.moveTo(x(from),y(from));
                    path.lineTo(x(to),y(to));
                }
            }
            stroke(c,0xffd8fd76);
            for(int i=11;i<=32;i++)if(i<17||i>=23&&i<=28||i>30)dot(c,point(current,i),0xfff7ffea);
        }
        if(trail){
            path.rewind();
            boolean down=false;
            for(int i=nearest(start);i<=current;i++){
                JSONArray p=point(i,0);
                if(p!=null){
                    if(down)path.lineTo(x(p),y(p));else path.moveTo(x(p),y(p));
                }
                down=p!=null;
            }
            stroke(c,0xff70e4ff);
            dot(c,point(current,0),0xff70e4ff);
        }
    }
}
