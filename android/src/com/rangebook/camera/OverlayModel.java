package com.rangebook.camera;

import java.util.ArrayList;
import java.util.List;

/** Normalized video-space line and circle overlays for replay and side-by-side comparison. */
final class OverlayModel {
    enum Tool { NONE, LINE, CIRCLE }

    static final int MAX_SHAPES=24;

    static final class Shape {
        final Tool kind;
        final int track;
        final float x1,y1,x2,y2;

        private Shape(Tool kind,int track,float x1,float y1,float x2,float y2){
            this.kind=kind;
            this.track=track;
            this.x1=x1;
            this.y1=y1;
            this.x2=x2;
            this.y2=y2;
        }
        static Shape line(int track,float x1,float y1,float x2,float y2){
            return new Shape(Tool.LINE,track,clamp(x1),clamp(y1),clamp(x2),clamp(y2));
        }
        static Shape circle(int track,float cx,float cy,float radius){
            return new Shape(Tool.CIRCLE,track,clamp(cx),clamp(cy),Math.max(0f,Math.min(1.5f,radius)),0f);
        }
        float radius(){return x2;}
    }

    private final ArrayList<Shape> items=new ArrayList<>();
    private Tool active=Tool.NONE;

    Tool tool(){return active;}
    void tool(Tool next){active=next==null?Tool.NONE:next;}
    void toggle(Tool choice){active=active==choice?Tool.NONE:choice;}

    boolean add(Shape shape){
        if(shape==null)return false;
        if(items.size()>=MAX_SHAPES)items.remove(0);
        items.add(shape);
        return true;
    }
    boolean undo(){
        if(items.isEmpty())return false;
        items.remove(items.size()-1);
        return true;
    }
    boolean clear(){
        if(items.isEmpty())return false;
        items.clear();
        return true;
    }
    boolean isEmpty(){return items.isEmpty();}
    int size(){return items.size();}
    List<Shape> shapes(){return items;}

    static float clamp(float value){return Math.max(0f,Math.min(1f,value));}

    static Shape fromDrag(Tool tool,int track,float startX,float startY,float endX,float endY,int width,int height,float minPx){
        if(tool==null||tool==Tool.NONE||width<1||height<1)return null;
        float dist=(float)Math.hypot(endX-startX,endY-startY);
        if(dist<minPx)return null;
        float nx1=clamp(startX/width),ny1=clamp(startY/height);
        if(tool==Tool.LINE)return Shape.line(track,nx1,ny1,clamp(endX/width),clamp(endY/height));
        return Shape.circle(track,nx1,ny1,dist/Math.min(width,height));
    }
}
