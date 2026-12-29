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
    private static void checkDriveConfig(){
        assert DriveConfig.folderName("").equals("Rangebook");
        assert DriveConfig.folderName("  My Golf Swings  ").equals("My Golf Swings");
        String id="0123456789abcdef0123456789abcdef";
        assert DriveConfig.fileName(3,id).equals("golfer-3-"+id+".mp4");
        assert DriveConfig.findFolderUrl("Rangebook").startsWith("https://www.googleapis.com/drive/v3/files?q=");
        assert DriveConfig.downloadUrl("1AbCdEfGhIjKlMnOpQr").equals(
            "https://www.googleapis.com/drive/v3/files/1AbCdEfGhIjKlMnOpQr?alt=media");
        for(String bad:new String[]{"a/b","bad'name","bad\"name"}){
            boolean threw=false;
            try{DriveConfig.folderName(bad);}catch(IllegalArgumentException e){threw=true;}
            assert threw:"Expected rejection for "+bad;
        }
        boolean badId=false;
        try{DriveConfig.downloadUrl("../etc/passwd");}catch(IllegalArgumentException e){badId=true;}
        assert badId;
        assert DriveConfig.redirectUri("3130718053-abc.apps.googleusercontent.com")
            .equals("com.googleusercontent.apps.3130718053-abc:/oauth2redirect");
    }
    private static void checkCoachPhysics(){
        // 1. LH baseline slice benchmark (145 mph, 6260 rpm, -30.3° axis, ~195 yd carry)
        List<CoachPhysics.Shot> baseline=Arrays.asList(
            new CoachPhysics.Shot("DR","LH",145.0,10.2,1.5,6260,5400,-3150,-30.3,195.0,-34.0),
            new CoachPhysics.Shot("DR","LH",144.2,10.5,2.0,6500,5600,-3200,-29.8,192.0,-38.0),
            new CoachPhysics.Shot("DR","LH",145.5,10.0,1.2,6100,5300,-3000,-29.5,198.0,-31.0)
        );
        CoachPhysics.BlockSummary base=CoachPhysics.summarize(baseline,null,"");
        assert base.sliceCount==3&&base.drawCount==0:"LH negative axis must be slice";
        boolean hasLeak=false,hasLowFace=false,hasHeel=false;
        for(String f:base.flags){
            if(f.contains("Energy leak"))hasLeak=true;
            if(f.contains("Low-face"))hasLowFace=true;
            if(f.contains("Heel / glancing-blow"))hasHeel=true;
        }
        assert hasLeak&&hasLowFace&&hasHeel:"Expected energy leak, low-face, and heel/glancing flags";

        // 2. RH sign inversion check
        CoachPhysics.Shot rhSlice=new CoachPhysics.Shot("DR","RH",145,12,0,3000,2800,1000,20.0,235,28);
        CoachPhysics.Shot rhDraw=new CoachPhysics.Shot("DR","RH",145,12,0,2400,2300,-700,-16.0,245,-12);
        assert rhSlice.isSlice()&&!rhSlice.isDrawOrHook();
        assert rhDraw.isDrawOrHook()&&!rhDraw.isSlice();

        // 3. Spin axis ratio trap (low backspin inflates spin axis)
        List<CoachPhysics.Shot> lowSpinBlock=Arrays.asList(
            new CoachPhysics.Shot("DR","LH",124.4,13.5,0.5,2338,2090,-1040,-26.5,191.6,-18.0),
            new CoachPhysics.Shot("DR","LH",125.0,13.8,0.2,2280,2050,-990,-25.8,194.0,-16.0),
            new CoachPhysics.Shot("DR","LH",123.8,13.2,0.4,2400,2150,-1060,-26.2,190.0,-19.0)
        );
        CoachPhysics.BlockSummary ratioSum=CoachPhysics.summarize(lowSpinBlock,base,"leaned back");
        boolean hasTrap=false;
        for(String f:ratioSum.flags)if(f.contains("Spin axis ratio trap"))hasTrap=true;
        assert hasTrap:"Expected spin axis ratio trap flag";

        // 4. First pull-hook milestone (crossing zero line for LH slicer)
        List<CoachPhysics.Shot> milestoneShots=Arrays.asList(
            new CoachPhysics.Shot("DR","LH",144.0,14.5,-2.0,2489,2070,1370,33.5,238.0,51.5)
        );
        CoachPhysics.BlockSummary milestone=CoachPhysics.summarize(milestoneShots,base,"closed face");
        boolean hasMilestone=false,hasHighFace=false;
        for(String f:milestone.flags){
            if(f.contains("crossed the zero line"))hasMilestone=true;
            if(f.contains("High-face"))hasHighFace=true;
        }
        assert hasMilestone&&hasHighFace:"Expected zero-line milestone and high-face flags";

        // 5. Playable fairway-finder window
        List<CoachPhysics.Shot> fairway=Arrays.asList(
            new CoachPhysics.Shot("DR","LH",146.7,13.0,1.0,2600,2590,-180,-3.5,240.0,-4.4),
            new CoachPhysics.Shot("DR","LH",148.5,14.2,0.5,1980,1975,-120,-3.0,251.3,-3.2),
            new CoachPhysics.Shot("DR","LH",144.8,12.8,1.5,2423,2400,-340,-7.5,238.0,-9.5)
        );
        CoachPhysics.BlockSummary playable=CoachPhysics.summarize(fairway,null,"flatter swing felt easy");
        boolean hasPlayable=false;
        for(String f:playable.flags)if(f.contains("Playable window"))hasPlayable=true;
        assert hasPlayable:"Expected playable window recognition";

        // 6. Video-aware & handedness-locked system prompts
        String dtlPrompt=CoachPhysics.systemPrompt(true,"Down the line","LH");
        String foPrompt=CoachPhysics.systemPrompt(true,"Face on","RH");
        String numOnly=CoachPhysics.systemPrompt(false,"","LH");
        assert dtlPrompt.contains("What I see in the video")&&dtlPrompt.contains("Down the Line");
        assert dtlPrompt.contains("LEFT-HANDED (LH)")&&dtlPrompt.contains("LEAD side (target side) = RIGHT side");
        assert foPrompt.contains("What I see in the video")&&foPrompt.contains("Face On")&&foPrompt.contains("RIGHT-HANDED (RH)");
        assert !numOnly.contains("What I see in the video")&&numOnly.contains("LEFT-HANDED (LH)");

        // 7. Club-sticker metrics forwarding & LH/RH formatting
        CoachPhysics.Shot withClub=new CoachPhysics.Shot("DR","LH",146.7,13.0,1.0,2423,2400,-340,-4.2,244.9,-4.4)
            .withClubData(2.6,1.8,-0.8,2.4,14.2,43.8,1.49);
        assert withClub.hasClubData();
        assert CoachPhysics.formatPath(2.6,"LH").equals("2.6° O-I");
        assert CoachPhysics.formatPath(-2.6,"LH").equals("2.6° I-O");
        assert CoachPhysics.formatPath(2.6,"RH").equals("2.6° I-O");
        assert CoachPhysics.formatAoA(2.4).equals("2.4° U");
        assert CoachPhysics.formatAoA(-2.7).equals("2.7° D");
        CoachPhysics.BlockSummary clubSum=CoachPhysics.summarize(Arrays.asList(withClub),null,"solid strike");
        assert clubSum.clubDataCount==1;
        String aiPayload=CoachPhysics.buildSessionInput(1,clubSum,null,Arrays.asList(withClub),"solid","Baseball","");
        assert aiPayload.contains("clubPath=2.6° O-I")&&aiPayload.contains("aoa=2.4° U")&&aiPayload.contains("smash=1.49");

        // 6. Alignment sanity check trigger
        CoachPhysics.BlockSummary stubborn=CoachPhysics.summarize(baseline,base,"trying to swing in to out opposite field");
        boolean hasAlign=false;
        for(String f:stubborn.flags)if(f.contains("Alignment sanity check"))hasAlign=true;
        assert hasAlign:"Expected alignment sanity check flag";

        // 7. Prompt builder includes sport background and spoken feel
        String prompt=CoachPhysics.buildSessionInput(2,playable,base,fairway,"kept shoulders quiet","Baseball","Use opposite-field swing");
        assert prompt.contains("Baseball")&&prompt.contains("kept shoulders quiet")&&prompt.contains("BLOCK 2");
    }
    private static void checkCaptureMath(){
        assert CaptureMath.fpsRank(240)<CaptureMath.fpsRank(120);
        assert CaptureMath.fpsRank(120)<CaptureMath.fpsRank(60);
        assert CaptureMath.fpsRank(60)<CaptureMath.fpsRank(30);
        // Prefer fixed [240,240] over [30,240]
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{240,240},{30,120}},240)==240;
        // Accept Samsung-style variable [30,240] when fixed range is not listed
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{30,120}},240)==30;
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{120,240}},240)==120;
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,120}},240)==-1;
        // Lean high-speed bitrates
        assert CaptureMath.bitrate(1920,1080,240,96L*1024*1024)==24_000_000;
        assert CaptureMath.bitrate(1280,720,240,96L*1024*1024)==14_000_000;
        assert CaptureMath.bitrate(1920,1080,120,96L*1024*1024)==20_000_000;
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,120,240})checkWindow(fps);
        checkPlayback();
        checkOverlays();
        checkDriveConfig();
        checkCoachPhysics();
        checkCaptureMath();
        System.out.println("Square and manual windows, comparison timeline, frame steps, aspect fit, overlays, Drive config, CoachPhysics and CaptureMath passed.");
    }
}
