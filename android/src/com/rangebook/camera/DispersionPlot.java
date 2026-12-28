package com.rangebook.camera;

import android.graphics.*;
import android.view.*;
import java.util.function.IntConsumer;
import org.json.*;
import static com.rangebook.camera.MainActivity.*;

/** Downrange carry and signed offline distance. Landing-area zoom with equal yard scales. */
final class DispersionPlot extends View {
    private final JSONArray points;
    private IntConsumer choose;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float[] xs,ys;
    private final double[] sides,carries;
    private final Paint spread=new Paint(Paint.ANTI_ALIAS_FLAG);
    private LandingScale plot;
    private int selected;
    private float downX,downY;
    static final int ESTIMATE=0xffff8c66;

    DispersionPlot(MainActivity a,JSONArray points,int selected){
        super(a);
        this.points=points;
        this.selected=selected;
        density=getResources().getDisplayMetrics().density;
        xs=new float[points.length()];
        ys=new float[points.length()];
        sides=new double[points.length()];
        carries=new double[points.length()];
        for(int i=0;i<points.length();i++){
            JSONObject p=points.optJSONObject(i);
            sides[i]=p.optDouble("side",0);
            carries[i]=p.optDouble("carry",0);
        }
        spread.setStyle(Paint.Style.STROKE);
        spread.setStrokeWidth(1.5f*density);
        spread.setColor(0xcc77d99a);
        spread.setPathEffect(new DashPathEffect(new float[]{5*density,3*density},0));
        setClickable(true);
        setFocusable(true);
        setContentDescription(points.length()+" shots. Vertical axis is carry in yards. Left and right show distance offline. Use the shot controls below for values.");
    }
    void onSelect(IntConsumer listener){choose=listener;}
    void select(int i){selected=i;invalidate();}
    private void label(Canvas c,String text,float x,float y,Paint.Align align){
        pen.setColor(MUTED);pen.setTextAlign(align);
        c.drawText(text,x,y,pen);
    }
    @Override protected void onSizeChanged(int w,int h,int oldWidth,int oldHeight){
        super.onSizeChanged(w,h,oldWidth,oldHeight);
        double width=w-62*density,height=h-82*density;
        plot=width>0&&height>0?new LandingScale(sides,carries,width,height,density):null;
        if(plot==null)return;
        for(int i=0;i<xs.length;i++){
            xs[i]=40*density+(float)plot.x(sides[i]);
            ys[i]=32*density+(float)plot.y(carries[i]);
        }
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(plot==null)return;
        float left=40*density,right=getWidth()-22*density,top=32*density,bottom=getHeight()-50*density;
        pen.setColor(0xff0f1c17);
        c.drawRoundRect(left,top,right,bottom,8*density,8*density,pen);
        pen.setTextSize(11*density);
        label(c,"Carry (yd)",left,15*density,Paint.Align.LEFT);
        label(c,"Offline (yd)",(left+right)/2,getHeight()-5*density,Paint.Align.CENTER);
        double spacing=plot.tick*plot.scale;
        int xStride=(int)Math.ceil(38*density/spacing);
        int yStride=(int)Math.ceil(17*density/spacing);
        int low=(int)Math.ceil((plot.midCarry-plot.centreY/plot.scale)/plot.tick);
        int high=(int)Math.floor((plot.midCarry+plot.centreY/plot.scale)/plot.tick);
        for(int i=low;i<=high;i++){
            int yards=i*plot.tick;
            float y=top+(float)plot.y(yards);
            pen.setColor(yards==0?0xff4d7a66:0xff1f342b);
            pen.setStrokeWidth(density);
            c.drawLine(left,y,right,y,pen);
            if(i%yStride==0)label(c,Integer.toString(yards),left-6*density,y+4*density,Paint.Align.RIGHT);
        }
        int columns=(int)Math.floor(plot.centreX/spacing);
        for(int i=-columns;i<=columns;i++){
            float x=left+(float)plot.x(i*plot.tick);
            pen.setColor(i==0?0xff499471:0xff1f342b);
            pen.setStrokeWidth((i==0?1.6f:1)*density);
            c.drawLine(x,top,x,bottom,pen);
            String caption=i==0?"0":Math.abs(i*plot.tick)+(i>0?" R":" L");
            if(i%xStride==0||columns==1)label(c,caption,x,bottom+19*density,Paint.Align.CENTER);
        }
        if(plot.major>0){
            float rx=(float)(plot.major*plot.scale),ry=(float)(plot.minor*plot.scale);
            c.save();
            c.translate(left+(float)plot.x(plot.meanSide),top+(float)plot.y(plot.meanCarry));
            c.rotate((float)plot.angle);
            if(ry<.5f*density)c.drawLine(-rx,0,rx,0,spread);
            else c.drawOval(-rx,-ry,rx,ry,spread);
            c.restore();
        }
        for(int i=points.length()-1;i>=0;i--){
            JSONObject p=points.optJSONObject(i);
            pen.setColor(p.optBoolean("estimated")?ESTIMATE:INK);
            pen.setAlpha(200);
            c.drawCircle(xs[i],ys[i],4*density,pen);
        }
        if(selected>=0&&selected<xs.length){
            pen.setColor(DARK_TXT);c.drawCircle(xs[selected],ys[selected],8*density,pen);
            pen.setColor(GREEN);c.drawCircle(xs[selected],ys[selected],5.5f*density,pen);
        }
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){downX=e.getX();downY=e.getY();}
        if(e.getActionMasked()==MotionEvent.ACTION_UP&&Math.hypot(e.getX()-downX,e.getY()-downY)<12*density){
            performClick();
            double closest=26*density;
            int hit=-1;
            for(int i=0;i<xs.length;i++){
                double distance=Math.hypot(e.getX()-xs[i],e.getY()-ys[i]);
                if(distance<closest){hit=i;closest=distance;}
            }
            if(hit>=0&&choose!=null)choose.accept(hit);
        }
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
