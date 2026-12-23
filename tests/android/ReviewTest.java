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
    private static void checkOverlays(){
        OverlayModel m=new OverlayModel();
        assert m.tool()==OverlayModel.Tool.NONE&&m.isEmpty();
        m.toggle(OverlayModel.Tool.LINE);
        assert m.tool()==OverlayModel.Tool.LINE;
        m.toggle(OverlayModel.Tool.LINE);
        assert m.tool()==OverlayModel.Tool.NONE;
        m.toggle(OverlayModel.Tool.CIRCLE);
        assert m.tool()==OverlayModel.Tool.CIRCLE;
        // Ignore tiny accidental drags or invalid view bounds
        assert OverlayModel.fromDrag(OverlayModel.Tool.LINE,0,10,10,12,12,400,600,8)==null;
        assert OverlayModel.fromDrag(OverlayModel.Tool.NONE,0,0,0,100,100,400,600,8)==null;
        assert OverlayModel.fromDrag(OverlayModel.Tool.LINE,0,0,0,100,100,0,600,8)==null;
        // Line clamps to [0, 1] normalized coordinates
        OverlayModel.Shape line=OverlayModel.fromDrag(OverlayModel.Tool.LINE,0,-20,300,500,600,400,600,8);
        assert line!=null&&line.kind==OverlayModel.Tool.LINE&&line.track==0;
        assert line.x1==0f&&Math.abs(line.y1-.5f)<1e-6f&&line.x2==1f&&line.y2==1f;
        // Circle radius is normalized to min(width, height) so it stays circular across resizes
        OverlayModel.Shape circle=OverlayModel.fromDrag(OverlayModel.Tool.CIRCLE,1,200,300,300,300,400,600,8);
        assert circle!=null&&circle.kind==OverlayModel.Tool.CIRCLE&&circle.track==1;
        assert Math.abs(circle.x1-.5f)<1e-6f&&Math.abs(circle.y1-.5f)<1e-6f&&Math.abs(circle.radius()-.25f)<1e-6f;
        assert m.add(line)&&m.add(circle)&&m.size()==2;
        assert m.undo()&&m.size()==1&&m.shapes().get(0)==line;
        assert m.clear()&&m.isEmpty()&&!m.undo()&&!m.clear();
        // Enforces MAX_SHAPES cap by dropping oldest
        for(int i=0;i<OverlayModel.MAX_SHAPES+5;i++)m.add(OverlayModel.Shape.line(0,0,0,1,1));
        assert m.size()==OverlayModel.MAX_SHAPES;
    }
    private static void checkGcsConfig(){
        assert GcsConfig.bucket("gs://My-Golf_Swings.1/").equals("my-golf_swings.1");
        assert GcsConfig.prefix("/rangebook/swings/").equals("rangebook/swings/");
        assert GcsConfig.prefix("").equals("");
        String id="0123456789abcdef0123456789abcdef";
        String obj=GcsConfig.objectName("rangebook",3,id);
        assert obj.equals("rangebook/golfer-3/"+id+".mp4");
        assert GcsConfig.uploadUrl("my-bucket",obj).equals(
            "https://storage.googleapis.com/upload/storage/v1/b/my-bucket/o?uploadType=media&name=rangebook%2Fgolfer-3%2F"+id+".mp4");
        assert GcsConfig.downloadUrl("my-bucket",obj).equals(
            "https://storage.googleapis.com/storage/v1/b/my-bucket/o/rangebook%2Fgolfer-3%2F"+id+".mp4?alt=media");
        for(String bad:new String[]{"","ab","192.168.1.1","bad..bucket","-leading","has space"}){
            boolean threw=false;
            try{GcsConfig.bucket(bad);}catch(IllegalArgumentException e){threw=true;}
            assert threw:"Expected rejection for "+bad;
        }
        boolean badPrefix=false;
        try{GcsConfig.prefix("../escape");}catch(IllegalArgumentException e){badPrefix=true;}
        assert badPrefix;
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,120,240})checkWindow(fps);
        checkPlayback();
        checkOverlays();
        checkGcsConfig();
        System.out.println("Square and manual windows, comparison timeline, frame steps, aspect fit, overlays and GCS config passed.");
    }
}
