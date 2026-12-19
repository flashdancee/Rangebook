package com.rangebook.camera;

import java.util.Arrays;
import java.util.List;
import com.rangebook.camera.SwingBuffer.Frame;

public final class ReviewTest {
    private static void checkWindow(int fps) {
        SwingBuffer buffer=new SwingBuffer(4096);
        for(int n=0;n<=fps*25;n++){
            long now=Math.round(n*1e6/fps);
            Frame frame=new Frame(now,n%fps==0?1:0,new byte[1]);
            assert buffer.append(frame);
            if(now==3_600_000)assert buffer.ready(true)&&!buffer.ready(false);
            if(now<11_000_000||n%11!=0)continue;
            for(boolean manual:new boolean[]{false,true}){
                for(boolean brief:new boolean[]{false,true}){
                    List<Frame> frames=buffer.snapshot(!manual,brief);
                    assert frames.get(0).sync()&&frames.get(frames.size()-1)==frame;
                    long lead=now-frames.get(0).time;
                    long target=manual?10_000_000:brief?3_600_000:10_600_000;
                    assert lead>=target&&lead<target+1_000_000;
                }
            }
        }
        assert SwingBuffer.after(true)==3_000_000;
        assert SwingBuffer.after(false)==10_000_000;
    }
    private static void checkPlayback(){
        ReplayMath t=new ReplayMath();
        for(int a:new int[]{0,1,4200,8299})for(int b:new int[]{0,3100,7999}){
            t.align(8300,8000,a,b);
            assert t.clamp(a)==a&&a+t.offset==b;
            assert t.start>=0&&t.end<=8300;
            assert t.start+t.offset>=0&&t.end+t.offset<=8000;
            assert t.clamp(-200)==t.start&&t.clamp(20000)==t.end-1;
        }
        t.align(16000,9000,-1,2000);
        assert t.start==0&&t.end==9000&&t.offset==0;
        t.align(16000,0,200,-1);
        assert t.start==0&&t.end==16000;
        for(double rate:new double[]{29.97,60,119.98,240}){
            int ms=0;
            for(int n=1;n<=1000;n++){
                ms=ReplayMath.frame(ms,rate,1);
                assert ms==Math.round(n*1000/rate);
            }
            for(int n=0;n<1000;n++)ms=ReplayMath.frame(ms,rate,-1);
            assert ms==0;
        }
        assert ReplayMath.frame(0,Double.NaN,1)==33;
        assert ReplayMath.frame(0,0,1)==33;
        assert Arrays.equals(ReplayMath.fit(320,640,16./9),new int[]{320,180});
        assert Arrays.equals(ReplayMath.fit(640,320,9./16),new int[]{180,320});
        assert Arrays.equals(ReplayMath.fit(1920,1080,16./9),new int[]{1920,1080});
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,120,240})checkWindow(fps);
        checkPlayback();
        System.out.println("Square and manual windows, comparison timeline, frame steps and aspect fit passed.");
    }
}
