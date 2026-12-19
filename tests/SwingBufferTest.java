package com.rangebook.camera;

import java.util.List;
import com.rangebook.camera.SwingBuffer.Frame;

// Pure Java stress test. The frame lengths model variable-rate 1080p AVC.
public final class SwingBufferTest {
    private static void test(int fps,int bitrate){
        SwingBuffer buffer=new SwingBuffer(96L*1024*1024);
        int size=bitrate/8/fps;
        long now=1_000_000;
        for(int n=0;n<fps*36;n++){
            boolean key=n%fps==0;
            now+=1_000_000/fps+(n%3-1)*90;
            Frame f=new Frame(now,key?1:0,new byte[key?size*3:size]);
            assert buffer.append(f);
            assert !buffer.append(f);
            if(n<fps*10)assert !buffer.ready();
            if(n>=fps*12 && n%7==0){
                assert buffer.ready();
                assert buffer.rate()==fps;
                for(boolean auto:new boolean[]{false,true}){
                    List<Frame> lead=buffer.snapshot(auto);
                    assert lead.get(0).sync();
                    long span=now-lead.get(0).time;
                    assert span>=(auto?10_600_000L:10_000_000L);
                    assert span<12_000_000;
                    assert lead.get(lead.size()-1)==f;
                }
            }
        }
        buffer.clear();
        assert !buffer.ready();
        System.out.println("Passed "+fps+" fps at "+bitrate/1_000_000+" Mb/s");
    }
    public static void main(String[] args){
        test(30,8_000_000);
        test(120,31_000_000);
        test(240,48_000_000);
        SwingBuffer small=new SwingBuffer(30);
        assert !small.append(new Frame(1,0,new byte[4]));
        small.append(new Frame(2,1,new byte[10]));
        small.append(new Frame(3,0,new byte[10]));
        small.append(new Frame(4,1,new byte[11]));
        assert small.snapshot(true).get(0).time==4;
    }
}
