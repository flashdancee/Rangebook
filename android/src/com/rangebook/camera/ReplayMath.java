package com.rangebook.camera;

/** Milliseconds on the first video's timeline. The second plays at t + offset. */
final class ReplayMath {
    int start,end,offset;
    void align(int duration,int second,int impact,int other){
        offset=impact>=0&&other>=0&&second>0?other-impact:0;
        start=Math.max(0,-offset);
        end=second>0?Math.min(duration,second-offset):duration;
    }
    int clamp(int t){return Math.max(start,Math.min(end-1,t));}
    static int frame(int t,double fps,int direction){
        if(!(fps>=1&&fps<=500))fps=30;
        return (int)Math.round((Math.round(t*fps/1000)+direction)*1000/fps);
    }
    static int[] fit(int width,int height,double aspect){
        if(!(aspect>0)||width<1||height<1)return new int[]{0,0};
        return new int[]{Math.min(width,(int)Math.round(height*aspect)),
                         Math.min(height,(int)Math.round(width/aspect))};
    }
}
