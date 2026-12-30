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
        // Accept only locked fixed [240,240]; reject variable [30,240] that AE drops to 60fps indoors
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{240,240},{30,120}},240)==240;
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{30,120}},240)==-1;
        assert CaptureMath.pickHighSpeedLower(new int[][]{{30,240},{120,240}},240)==-1;
        assert CaptureMath.pickHighSpeedLower(new int[][]{{120,120},{30,120}},120)==120;
        // Lean high-speed bitrates
        assert CaptureMath.bitrate(1920,1080,240,96L*1024*1024)==24_000_000;
        assert CaptureMath.bitrate(1280,720,240,96L*1024*1024)==14_000_000;
        assert CaptureMath.bitrate(1920,1080,120,96L*1024*1024)==20_000_000;
        // Brand-agnostic lens role labels (both rear and front)
        assert CaptureMath.lensRole(true,5.4f,5.4f).equals("Main");
        assert CaptureMath.lensRole(false,2.2f,5.4f).equals("Ultrawide");
        assert CaptureMath.lensRole(false,7.5f,5.4f).equals("Tele");
        assert CaptureMath.lensRole(true,2.8f,2.8f).equals("Main");
        assert CaptureMath.lensRole(false,0f,2.8f).equals("");
        // Live high-speed throttle detection
        assert !CaptureMath.isThrottled(true,240,60,2_000_000L):"Do not flag during warmup";
        assert CaptureMath.isThrottled(true,240,60,4_000_000L):"60 fps on 240 fps must flag";
        assert !CaptureMath.isThrottled(true,240,222,4_000_000L):"222 fps on 240 fps is healthy";
        assert !CaptureMath.isThrottled(false,60,30,4_000_000L):"Only flag high-speed modes";
        assert CaptureMath.throttleHint(240).contains("120 fps");
        assert CaptureMath.throttleHint(120).contains("60 fps");
    }
    private static ClubSpeedMath.YuvStrip makeStrip(long ptsUs,int x0,int y0,int w,int h,
            int ballX,int ballY,int ballR,int clubX,int clubY,int flyX,int flyY){
        byte[] y=new byte[w*h],u=new byte[(w/2)*(h/2)],v=new byte[(w/2)*(h/2)];
        // Green hitting mat background: Y=95, U=108, V=112
        Arrays.fill(y,(byte)95);Arrays.fill(u,(byte)108);Arrays.fill(v,(byte)112);
        // Stationary white ball on tee
        if(ballR>0){
            for(int ly=0;ly<h;ly++)for(int lx=0;lx<w;lx++){
                int dx=(x0+lx)-ballX,dy=(y0+ly)-ballY;
                if(dx*dx+dy*dy<=ballR*ballR){
                    y[ly*w+lx]=(byte)235;
                    u[(ly>>1)*(w>>1)+(lx>>1)]=(byte)128;
                    v[(ly>>1)*(w>>1)+(lx>>1)]=(byte)128;
                }
            }
        }
        // Moving orange toe sticker streak (60x14 px): Y=150, U=82, V=182
        if(clubX>0){
            for(int ly=0;ly<h;ly++)for(int lx=0;lx<w;lx++){
                int ax=x0+lx,ay=y0+ly;
                if(Math.abs(ax-clubX)<=30&&Math.abs(ay-clubY)<=7){
                    y[ly*w+lx]=(byte)150;
                    u[(ly>>1)*(w>>1)+(lx>>1)]=(byte)82;
                    v[(ly>>1)*(w>>1)+(lx>>1)]=(byte)182;
                }
            }
        }
        // Flying white ball streak (80x16 px): Y=220, U=128, V=128
        if(flyX>0){
            for(int ly=0;ly<h;ly++)for(int lx=0;lx<w;lx++){
                int ax=x0+lx,ay=y0+ly;
                if(Math.abs(ax-flyX)<=40&&Math.abs(ay-flyY)<=8){
                    y[ly*w+lx]=(byte)220;
                    u[(ly>>1)*(w>>1)+(lx>>1)]=(byte)128;
                    v[(ly>>1)*(w>>1)+(lx>>1)]=(byte)128;
                }
            }
        }
        return new ClubSpeedMath.YuvStrip(ptsUs,x0,y0,w,h,y,u,v);
    }
    private static void checkClubSpeedMath(){
        // Synthetic LH 240fps swing: ball at (760,740), diam=36px, club moves 140px/frame left, ball moves 196px/frame left -> 1.40 smash
        ClubSpeedMath.BallPos ball=new ClubSpeedMath.BallPos(760,740,36,800);
        int x0=360,y0=540,w=880,h=280;
        long dt=4167L; // 240 fps
        List<ClubSpeedMath.YuvStrip> strips=Arrays.asList(
            makeStrip(1_000_000L,       x0,y0,w,h, 760,740,18, -1,  -1,  -1,  -1), // bg
            makeStrip(1_000_000L+dt*1,  x0,y0,w,h, 760,740,18, 1100,745, -1,  -1), // pre-2
            makeStrip(1_000_000L+dt*2,  x0,y0,w,h, 760,740,18, 960, 750, -1,  -1), // pre-1
            makeStrip(1_000_000L+dt*3,  x0,y0,w,h, 760,740,18, 820, 750, 700,720), // impact (club 140px, ball streak starts)
            makeStrip(1_000_000L+dt*4,  x0,y0,w,h, -1, -1, 0,  680, 750, 504,670)  // post-1 (ball moved 196px left, 50px up)
        );
        // LM reports 140 mph ball speed (62.5856 m/s) -> with ~1.44 smash ratio, club speed ~97 mph
        ClubSpeedMath.Result lmCal=ClubSpeedMath.analyze(strips,3,ball,true,140.0/ClubSpeedMath.MPS_TO_MPH);
        assert lmCal!=null&&lmCal.calibratedByLm:"Expected LM-calibrated club speed";
        assert lmCal.smash>1.35&&lmCal.smash<1.52:"Expected smash ~1.44, got "+lmCal.smash;
        assert lmCal.clubSpeedMph()>90&&lmCal.clubSpeedMph()<105:"Expected club ~97 mph, got "+lmCal.clubSpeedMph();
        // Camera-only fallback (no LM)
        ClubSpeedMath.Result camOnly=ClubSpeedMath.analyze(strips,3,ball,true,Double.NaN);
        assert camOnly!=null&&!camOnly.calibratedByLm:"Expected camera-only club speed";
        assert camOnly.clubSpeedMph()>85&&camOnly.clubSpeedMph()<105:"Expected camera-only club ~94 mph, got "+camOnly.clubSpeedMph();
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,120,240})checkWindow(fps);
        checkPlayback();
        checkDriveConfig();
        checkCoachPhysics();
        checkCaptureMath();
        checkClubSpeedMath();
        System.out.println("Square and manual windows, comparison timeline, frame steps, aspect fit, Drive config, CoachPhysics, CaptureMath and ClubSpeedMath passed.");
    }
}
