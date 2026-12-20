package com.rangebook.camera;

/** Only an in-session local save can arm playback. Reloading the studio never arms it. */
final class AutoReplay {
    private String clip;
    private int lead;
    private boolean touching;
    private long savedAt,lastInput;
    void touch(boolean down,long now){
        touching=down;
        lastInput=now;
        if(down)clear();
    }
    String id(){return clip;}
    void clear(){clip=null;}
    void arm(String id,double seconds,long now){
        if(touching||id.isEmpty())return;
        clip=id;
        lead=(int)Math.round(1000*seconds);
        savedAt=now;
    }
    int consume(String id,long now,boolean available){
        if(!id.equals(clip))return -1;
        clear();
        return available&&!touching&&now-lastInput>1200&&now-savedAt<=30_000?lead:-1;
    }
}
