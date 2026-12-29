package com.rangebook.camera;

/** Pure-Java high-speed camera mode ranking, FPS range selection, and bitrate math. */
final class CaptureMath {
    private CaptureMath(){}

    /** Sort priority: 240 fps first, then 120, 60, 30, then other rates. */
    static int fpsRank(int fps){
        if(fps==240)return 0;
        if(fps==120)return 1;
        if(fps==60)return 2;
        if(fps==30)return 3;
        return 4;
    }

    /**
     * Picks the best lower FPS bound for a target high-speed upper bound (240 or 120).
     * Prefers fixed [target, target] when available; otherwise accepts Samsung-style
     * variable high-speed ranges like [30, 240] (preferring the highest lower bound).
     * Returns -1 if targetFps is not present in ranges.
     */
    static int pickHighSpeedLower(int[][] ranges,int targetFps){
        if(ranges==null)return -1;
        int best=-1;
        for(int[] r:ranges){
            if(r==null||r.length<2||r[1]!=targetFps||r[0]<=0)continue;
            if(r[0]==targetFps)return targetFps;
            if(r[0]>best)best=r[0];
        }
        return best;
    }

    /**
     * Computes a crisp yet storage- and encoder-friendly H.264 target bitrate.
     * High-speed 240/120 fps frames are only 4-8 ms apart, so inter-frame compression is very high.
     */
    static int bitrate(int width,int height,int fps,long capacityBytes){
        long cap=Math.min(48_000_000L,Math.max(4_000_000L,capacityBytes*8L/15L));
        long target;
        if(fps>=240)target=height>=1080?24_000_000L:(height>=720?14_000_000L:8_000_000L);
        else if(fps>=120)target=height>=1080?20_000_000L:(height>=720?12_000_000L:6_000_000L);
        else target=(long)width*height*fps/8L;
        return (int)Math.max(4_000_000L,Math.min(cap,target));
    }
}
