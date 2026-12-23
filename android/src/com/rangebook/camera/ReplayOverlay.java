package com.rangebook.camera;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import java.util.List;
import static com.rangebook.camera.MainActivity.GREEN;

/** Lightweight drawing layer aligned to a single video surface. */
final class ReplayOverlay extends View {
    private static final int CIRCLE_COLOR=0xffffc857;
    private static final int HALO_COLOR=0xb8081f19;

    private final OverlayModel model;
    private final int track;
    private final Runnable onChanged;
    private final Paint halo=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circlePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float minDragPx,dotRadius;
    private float downX,downY;
    private OverlayModel.Shape draft;

    ReplayOverlay(Context context,OverlayModel model,int track,Runnable onChanged){
        super(context);
        this.model=model;
        this.track=track;
        this.onChanged=onChanged;
        float density=context.getResources().getDisplayMetrics().density;
        minDragPx=8f*density;
        dotRadius=3.5f*density;

        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeCap(Paint.Cap.ROUND);
        halo.setStrokeWidth(5f*density);
        halo.setColor(HALO_COLOR);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeWidth(2.5f*density);
        linePaint.setColor(GREEN);

        circlePaint.setStyle(Paint.Style.STROKE);
        circlePaint.setStrokeWidth(2.5f*density);
        circlePaint.setColor(CIRCLE_COLOR);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(GREEN);
    }

    @Override public boolean onTouchEvent(MotionEvent e){
        OverlayModel.Tool tool=model.tool();
        if(tool==OverlayModel.Tool.NONE)return false;
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                downX=e.getX();
                downY=e.getY();
                draft=null;
                ViewParent p=getParent();
                if(p!=null)p.requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                draft=OverlayModel.fromDrag(tool,track,downX,downY,e.getX(),e.getY(),getWidth(),getHeight(),minDragPx);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                OverlayModel.Shape finalShape=OverlayModel.fromDrag(tool,track,downX,downY,e.getX(),e.getY(),getWidth(),getHeight(),minDragPx);
                draft=null;
                if(finalShape!=null&&model.add(finalShape)){
                    invalidate();
                    onChanged.run();
                }else invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                draft=null;
                invalidate();
                return true;
            default:
                return false;
        }
    }

    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=getHeight();
        if(w<1||h<1)return;
        int minDim=Math.min(w,h);
        List<OverlayModel.Shape> list=model.shapes();
        for(int i=0,n=list.size();i<n;i++){
            OverlayModel.Shape s=list.get(i);
            if(s.track==track)drawShape(c,s,w,h,minDim,255);
        }
        if(draft!=null)drawShape(c,draft,w,h,minDim,200);
    }

    private void drawShape(Canvas c,OverlayModel.Shape s,int w,int h,int minDim,int alpha){
        if(s.kind==OverlayModel.Tool.LINE){
            float x1=s.x1*w,y1=s.y1*h,x2=s.x2*w,y2=s.y2*h;
            c.drawLine(x1,y1,x2,y2,halo);
            linePaint.setAlpha(alpha);
            dotPaint.setAlpha(alpha);
            c.drawLine(x1,y1,x2,y2,linePaint);
            c.drawCircle(x1,y1,dotRadius,dotPaint);
            c.drawCircle(x2,y2,dotRadius,dotPaint);
        }else if(s.kind==OverlayModel.Tool.CIRCLE){
            float cx=s.x1*w,cy=s.y1*h,r=s.radius()*minDim;
            c.drawCircle(cx,cy,r,halo);
            circlePaint.setAlpha(alpha);
            c.drawCircle(cx,cy,r,circlePaint);
        }
    }
}
