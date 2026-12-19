package com.rangebook.camera;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Presentation times are in microseconds. A decodable clip always starts at a keyframe. */
final class SwingBuffer {
    static final long BEFORE=10_000_000, AFTER=10_000_000;
    static final long SHORT=3_000_000;
    // Square calculates the shot before notifying us. Allow extra lead-in for that delay.
    static final long SQUARE_LEAD=600_000;
    private static final long RETAIN=BEFORE+SQUARE_LEAD+2_000_000;
    static final class Frame {
        final long time;
        final int flags;
        final byte[] bytes;
        Frame(long time,int flags,byte[] bytes){
            this.time=time;
            this.flags=flags;
            this.bytes=bytes;
        }
        boolean sync(){return (flags&1)!=0;} // MediaCodec.BUFFER_FLAG_KEY_FRAME
    }

    private final ArrayDeque<Frame> history=new ArrayDeque<>();
    private final long capacity;
    private long bytes;
    SwingBuffer(long capacity){this.capacity=capacity;}

    boolean append(Frame f){
        if(!history.isEmpty() && f.time<=now())return false;
        if(history.isEmpty() && !f.sync())return false;
        history.add(f);
        bytes+=f.bytes.length;
        while(!history.isEmpty() && (duration()>RETAIN || bytes>capacity || !history.getFirst().sync()))
            bytes-=history.removeFirst().bytes.length;
        return true;
    }
    void clear(){history.clear();bytes=0;}
    long now(){return history.getLast().time;}
    long duration(){return history.isEmpty()?0:now()-history.getFirst().time;}
    boolean ready(){return ready(false);}
    boolean ready(boolean shortSquare){return duration()>=before(shortSquare);}
    static long before(boolean shortSquare){return (shortSquare?SHORT:BEFORE)+SQUARE_LEAD;}
    static long after(boolean shortSquare){return shortSquare?SHORT:AFTER;}
    int rate(){return duration()==0?0:(int)Math.round((history.size()-1)*1e6/duration());}
    List<Frame> snapshot(boolean square){return snapshot(square,false);}
    List<Frame> snapshot(boolean square,boolean shortSquare){
        long start=now()-(square?before(shortSquare):BEFORE);
        List<Frame> result=new ArrayList<>();
        for(Frame f:history){
            if(f.sync() && f.time<=start)result.clear();
            result.add(f);
        }
        return result;
    }
}
