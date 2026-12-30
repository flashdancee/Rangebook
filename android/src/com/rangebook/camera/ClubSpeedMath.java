package com.rangebook.camera;

import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java (zero Android dependency) pixel-math clubhead speed & smash factor analyzer.
 * Operates on compact cropped YUV420 (full-res Y, half-res U/Cb & V/Cr) hitting-zone strips
 * captured at 120-240 fps from a Face-On landscape camera.
 *
 * Physics & calibration:
 * - Pre-impact clubhead velocity: weighted centroid of background-subtracted orange toe sticker
 *   chroma (high V/Cr, low U/Cb over green turf) across consecutive pre-impact frames using exact
 *   frame presentation timestamps (ptsUs).
 * - Post-impact ball velocity: leading edge of background-subtracted bright neutral-chroma ball
 *   streak on the target side of the tee.
 * - Calibration: When a launch monitor provides exact ballSpeedMps, smash = ballPxPerSec /
 *   clubPxPerSec and clubSpeedMps = ballSpeedMps / smash (cancelling camera-distance error).
 *   Falls back to the 1.68 in golf ball horizontal diameter scale (with 0.95 bright-bloom factor).
 */
final class ClubSpeedMath {
    static final double BALL_DIAMETER_IN=1.68;
    static final double BLOOM_SCALE=0.95; // bright white ball edge bloom measured on 1080p240
    static final double TOE_LEVER_FACTOR=1.035; // toe sticker sits ~1.8 in further from hands than face center
    static final double MPS_TO_MPH=2.2369362920544;
    static final double IN_PER_SEC_TO_MPH=1.0/17.6;

    static final class BallPos {
        final double cx,cy,diamPx;
        final int brightCount;
        BallPos(double cx,double cy,double diamPx,int brightCount){
            this.cx=cx;this.cy=cy;this.diamPx=diamPx;this.brightCount=brightCount;
        }
    }

    /** Compact cropped YUV strip (even origin & even dimensions). */
    static final class YuvStrip {
        final long ptsUs;
        final int x0,y0,w,h;
        final byte[] y;  // w * h
        final byte[] u;  // (w/2) * (h/2), Cb
        final byte[] v;  // (w/2) * (h/2), Cr
        YuvStrip(long ptsUs,int x0,int y0,int w,int h,byte[] y,byte[] u,byte[] v){
            this.ptsUs=ptsUs;this.x0=x0;this.y0=y0;this.w=w;this.h=h;
            this.y=y;this.u=u;this.v=v;
        }
        int yAt(int lx,int ly){return y[ly*w+lx]&0xff;}
        int uAt(int lx,int ly){return u[(ly>>1)*(w>>1)+(lx>>1)]&0xff;}
        int vAt(int lx,int ly){return v[(ly>>1)*(w>>1)+(lx>>1)]&0xff;}
    }

    static final class Point2D {
        final long ptsUs;
        final double x,y;
        final int pixels;
        Point2D(long ptsUs,double x,double y,int pixels){
            this.ptsUs=ptsUs;this.x=x;this.y=y;this.pixels=pixels;
        }
    }

    static final class Result {
        final double clubSpeedMps;
        final double smash;
        final double ballSpeedMps;
        final double impactSec;
        final boolean calibratedByLm;
        final double clubPxPerSec;
        final double ballPxPerSec;
        Result(double clubSpeedMps,double smash,double ballSpeedMps,double impactSec,
               boolean calibratedByLm,double clubPxPerSec,double ballPxPerSec){
            this.clubSpeedMps=clubSpeedMps;
            this.smash=smash;
            this.ballSpeedMps=ballSpeedMps;
            this.impactSec=impactSec;
            this.calibratedByLm=calibratedByLm;
            this.clubPxPerSec=clubPxPerSec;
            this.ballPxPerSec=ballPxPerSec;
        }
        double clubSpeedMph(){return clubSpeedMps*MPS_TO_MPH;}
    }

    private ClubSpeedMath(){}

    /**
     * Locates the stationary white golf ball in the lower-middle hitting zone of a full YUV frame.
     * Returns the top circular white candidate, preferring lower (foreground) mat positions.
     */
    static BallPos findBall(byte[] yPlane,byte[] uPlane,byte[] vPlane,int fw,int fh){
        List<BallPos> cands=findBallCandidates(yPlane,uPlane,vPlane,fw,fh,8);
        return cands.isEmpty()?null:cands.get(0);
    }

    /**
     * Finds up to maxCandidates compact, circular white-ball candidates in the hitting zone.
     * Watching all candidates until one vanishes at impact makes detection immune to white socks/shoes.
     */
    static List<BallPos> findBallCandidates(byte[] yPlane,byte[] uPlane,byte[] vPlane,int fw,int fh,int maxCandidates){
        List<BallPos> out=new java.util.ArrayList<>();
        int sx1=(int)(fw*0.18),sx2=(int)(fw*0.76);
        int sy1=(int)(fh*0.50),sy2=(int)(fh*0.92);
        int cell=16;
        int gw=(sx2-sx1)/cell,gh=(sy2-sy1)/cell;
        if(gw<=2||gh<=2)return out;
        int[] grid=new int[gw*gh];
        int cw=fw>>1;
        for(int y=sy1;y<sy2;y+=2){
            int rowY=y*fw,rowC=(y>>1)*cw;
            int gy=(y-sy1)/cell;
            if(gy>=gh)continue;
            for(int x=sx1;x<sx2;x+=2){
                int lum=yPlane[rowY+x]&0xff;
                if(lum<185)continue;
                int cu=uPlane[rowC+(x>>1)]&0xff;
                int cv=vPlane[rowC+(x>>1)]&0xff;
                if(Math.abs(cu-128)<22 && Math.abs(cv-128)<22){
                    int gx=(x-sx1)/cell;
                    if(gx<gw)grid[gy*gw+gx]++;
                }
            }
        }
        // Score every 3x3 cell peak and pick up to maxCandidates well-separated circular blobs
        int[] scores=new int[gw*gh];
        for(int gy=1;gy<gh-1;gy++){
            for(int gx=1;gx<gw-1;gx++){
                int inner=0;
                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++)inner+=grid[(gy+dy)*gw+(gx+dx)];
                if(inner<6||inner>240)continue;
                int ring=0;
                for(int dy=-2;dy<=2;dy++)for(int dx=-2;dx<=2;dx++){
                    if(Math.abs(dx)<=1&&Math.abs(dy)<=1)continue;
                    int nx=gx+dx,ny=gy+dy;
                    if(nx>=0&&nx<gw&&ny>=0&&ny<gh)ring+=grid[ny*gw+nx];
                }
                int sc=inner*4-ring*3;
                if(sc>0)scores[gy*gw+gx]=sc;
            }
        }
        boolean[] used=new boolean[gw*gh];
        for(int pick=0;pick<maxCandidates*3 && out.size()<maxCandidates;pick++){
            int bestSc=0,bestGx=-1,bestGy=-1;
            for(int gy=1;gy<gh-1;gy++){
                for(int gx=1;gx<gw-1;gx++){
                    if(used[gy*gw+gx])continue;
                    int sc=scores[gy*gw+gx];
                    if(sc>bestSc){bestSc=sc;bestGx=gx;bestGy=gy;}
                }
            }
            if(bestGx<0)break;
            for(int dy=-3;dy<=3;dy++)for(int dx=-3;dx<=3;dx++){
                int nx=bestGx+dx,ny=bestGy+dy;
                if(nx>=0&&nx<gw&&ny>=0&&ny<gh)used[ny*gw+nx]=true;
            }
            int approxX=sx1+bestGx*cell+cell/2;
            int approxY=sy1+bestGy*cell+cell/2;
            int rx1=Math.max(0,approxX-36),rx2=Math.min(fw-1,approxX+36);
            int ry1=Math.max(0,approxY-36),ry2=Math.min(fh-1,approxY+36);
            double sumX=0,sumY=0;
            int count=0,maxRowSpan=0,minY=Integer.MAX_VALUE,maxY=-1;
            for(int y=ry1;y<=ry2;y++){
                int rowY=y*fw,rowC=(y>>1)*cw;
                int minX=Integer.MAX_VALUE,maxX=-1,rowCnt=0;
                for(int x=rx1;x<=rx2;x++){
                    int lum=yPlane[rowY+x]&0xff;
                    if(lum<175)continue;
                    int cu=uPlane[rowC+(x>>1)]&0xff;
                    int cv=vPlane[rowC+(x>>1)]&0xff;
                    if(Math.abs(cu-128)<24 && Math.abs(cv-128)<24){
                        sumX+=x;sumY+=y;count++;rowCnt++;
                        if(x<minX)minX=x;
                        if(x>maxX)maxX=x;
                    }
                }
                if(rowCnt>=4){
                    if(y<minY)minY=y;
                    if(y>maxY)maxY=y;
                    int span=maxX-minX+1;
                    if(span>maxRowSpan)maxRowSpan=span;
                }
            }
            int spanY=(maxY>=minY)?(maxY-minY+1):0;
            if(count<35||maxRowSpan<10||maxRowSpan>64||spanY<8)continue;
            double aspect=maxRowSpan/(double)spanY;
            if(aspect<0.65||aspect>2.35)continue; // allow overhead-lit half-moon golf balls while rejecting flat bars
            out.add(new BallPos(sumX/count,sumY/count,maxRowSpan,count));
        }
        // Sort most foreground (largest cy) and most circular first
        out.sort((a,b)->Double.compare(b.cy,a.cy));
        return out;
    }

    /** Counts bright neutral white pixels inside a ±20px box around the tee ball position. */
    static int ballPixelsAtTee(YuvStrip strip,double bx,double by){
        int lx1=Math.max(0,(int)Math.round(bx-20)-strip.x0);
        int lx2=Math.min(strip.w-1,(int)Math.round(bx+20)-strip.x0);
        int ly1=Math.max(0,(int)Math.round(by-20)-strip.y0);
        int ly2=Math.min(strip.h-1,(int)Math.round(by+20)-strip.y0);
        int count=0;
        for(int ly=ly1;ly<=ly2;ly++){
            for(int lx=lx1;lx<=lx2;lx++){
                if(strip.yAt(lx,ly)>185 && Math.abs(strip.uAt(lx,ly)-128)<24 && Math.abs(strip.vAt(lx,ly)-128)<24)
                    count++;
            }
        }
        return count;
    }

    /**
     * Tracks the weighted centroid of the moving orange toe sticker in the clubhead band
     * relative to a clean pre-impact background strip.
     * In YUV420: orange over green turf raises V (Cr) sharply and lowers U (Cb).
     */
    static Point2D trackOrangeClub(YuvStrip cur,YuvStrip bg,double bx,double by,boolean leftHanded){
        // Stay tightly at ball/clubhead height (below golfer's feet/ankles)
        int ly1=Math.max(0,(int)Math.round(by-16)-cur.y0);
        int ly2=Math.min(cur.h-1,(int)Math.round(by+48)-cur.y0);
        // Pre-impact club approaches from the trail side of the ball:
        // LH (hits right -> left): trail side is x > bx + 14
        // RH (hits left -> right): trail side is x < bx - 14
        int lx1=leftHanded?Math.max(0,(int)Math.round(bx+14)-cur.x0):0;
        int lx2=leftHanded?(cur.w-1):Math.min(cur.w-1,(int)Math.round(bx-14)-cur.x0);
        if(lx2<=lx1||ly2<=ly1)return null;
        double sumX=0,sumY=0,sumW=0;
        int count=0;
        for(int ly=ly1;ly<=ly2;ly+=2){
            for(int lx=lx1;lx<=lx2;lx+=2){
                int v=cur.vAt(lx,ly),bv=bg.vAt(lx,ly);
                int u=cur.uAt(lx,ly),bu=bg.uAt(lx,ly);
                int dV=v-bv;
                int dU=u-bu;
                int score=dV*2-dU;
                // Neon-orange sticker over green turf: strong V lift & orange chroma (excludes bare skin)
                if(dV>=9 && score>=20 && v>=136 && (v-u)>=18){
                    double w=(double)score*score;
                    sumX+=(cur.x0+lx)*w;
                    sumY+=(cur.y0+ly)*w;
                    sumW+=w;
                    count+=4; // 2x2 step equivalent pixels
                }
            }
        }
        if(count<24||sumW<=0)return null;
        return new Point2D(cur.ptsUs,sumX/sumW,sumY/sumW,count);
    }

    /**
     * Tracks the leading edge of the post-impact white ball streak on the target side of the tee.
     * Target side: x < bx - 20 for LH (right -> left), x > bx + 20 for RH (left -> right).
     */
    static Point2D trackBallLeadingEdge(YuvStrip cur,YuvStrip bg,double bx,double by,boolean leftHanded){
        int ly1=Math.max(0,(int)Math.round(by-180)-cur.y0);
        int ly2=Math.min(cur.h-1,(int)Math.round(by+8)-cur.y0);
        int lx1=leftHanded?0:Math.max(0,(int)Math.round(bx+20)-cur.x0);
        int lx2=leftHanded?Math.min(cur.w-1,(int)Math.round(bx-20)-cur.x0):(cur.w-1);
        if(lx2<=lx1||ly2<=ly1)return null;
        // Collect candidate bright moving neutral-chroma pixels
        int cap=2048;
        int[] xs=new int[cap],ys=new int[cap];
        int n=0;
        for(int ly=ly1;ly<=ly2;ly+=2){
            for(int lx=lx1;lx<=lx2;lx+=2){
                int lum=cur.yAt(lx,ly),blum=bg.yAt(lx,ly);
                int dY=lum-blum;
                if(dY<26||lum<135)continue;
                int cu=cur.uAt(lx,ly),cv=cur.vAt(lx,ly);
                if(Math.abs(cu-128)<24 && Math.abs(cv-128)<24){
                    if(n<cap){xs[n]=cur.x0+lx;ys[n]=cur.y0+ly;n++;}
                }
            }
        }
        if(n<12)return null;
        // Sort by target direction and average the leading 10% of the streak
        Integer[] idx=new Integer[n];
        for(int i=0;i<n;i++)idx[i]=i;
        Arrays.sort(idx,(a,b)->leftHanded?Integer.compare(xs[a],xs[b]):Integer.compare(xs[b],xs[a]));
        int k=Math.max(4,n/10);
        double sx=0,sy=0;
        for(int i=0;i<k;i++){sx+=xs[idx[i]];sy+=ys[idx[i]];}
        return new Point2D(cur.ptsUs,sx/k,sy/k,n*4);
    }

    /**
     * Computes clubhead speed & smash factor from a short sequence of strips around impact.
     * @param strips chronological YUV strips around impact (at least 5 frames: bg + pre + impact + post)
     * @param impactIdx index in strips where the ball first leaves the tee
     * @param ball initial stationary ball position & horizontal diameter
     * @param leftHanded true for LH (hits right -> left), false for RH (hits left -> right)
     * @param lmBallSpeedMps optional launch monitor ball speed in m/s (Double.NaN if camera-only)
     */
    static Result analyze(List<YuvStrip> strips,int impactIdx,BallPos ball,boolean leftHanded,double lmBallSpeedMps){
        if(strips==null||ball==null||impactIdx<2||impactIdx>=strips.size())return null;
        YuvStrip bg=strips.get(0); // Clean pre-impact frame ~35-45 ms before impact

        // 1. Track pre-impact clubhead across up to 3 frames leading into impact
        Point2D[] pre=new Point2D[3];
        int preCount=0;
        for(int i=Math.max(1,impactIdx-2);i<=impactIdx;i++){
            Point2D p=trackOrangeClub(strips.get(i),bg,ball.cx,ball.cy,leftHanded);
            if(p!=null)pre[preCount++]=p;
        }
        if(preCount<2)return null;

        // Pick the best pre-impact span: when 3 frames are tracked, prefer the 2-frame span (pre[0]->pre[2])
        // which halves single-frame jitter and avoids tee-boundary clipping right at impact.
        double clubPxPerSec=0;
        if(preCount>=3){
            Point2D a=pre[0],c=pre[preCount-1];
            double dt=(c.ptsUs-a.ptsUs)/1e6;
            double dx=c.x-a.x;
            if(dt>=0.004 && dt<=0.045 && (leftHanded?dx<-30:dx>30)){
                clubPxPerSec=(Math.hypot(dx,c.y-a.y)/dt)/TOE_LEVER_FACTOR;
            }
        }
        if(clubPxPerSec<=0){
            for(int i=preCount-1;i>=1;i--){
                Point2D a=pre[i-1],b=pre[i];
                double dt=(b.ptsUs-a.ptsUs)/1e6;
                if(dt<0.002||dt>0.035)continue;
                double dx=b.x-a.x;
                if(leftHanded?dx>-15:dx<15)continue;
                double dist=Math.hypot(dx,b.y-a.y);
                clubPxPerSec=(dist/dt)/TOE_LEVER_FACTOR;
                break;
            }
        }
        if(clubPxPerSec<=0)return null;

        // 2. Track post-impact white ball streak leading edge (impact -> impact+1, or impact+1 -> impact+2)
        double ballPxPerSec=0;
        Point2D prevBall=null;
        for(int i=impactIdx;i<=Math.min(strips.size()-1,impactIdx+2);i++){
            Point2D curBall=trackBallLeadingEdge(strips.get(i),bg,ball.cx,ball.cy,leftHanded);
            if(curBall!=null && prevBall!=null){
                double dt=(curBall.ptsUs-prevBall.ptsUs)/1e6;
                double dx=curBall.x-prevBall.x;
                if(dt>=0.002 && dt<=0.035 && (leftHanded?dx<-20:dx>20)){
                    ballPxPerSec=Math.hypot(dx,curBall.y-prevBall.y)/dt;
                    break;
                }
            }
            if(curBall!=null)prevBall=curBall;
        }

        // 3. Convert to physical speed (LM-calibrated smash preferred; ball-diameter scale fallback)
        double pxPerIn=(ball.diamPx*BLOOM_SCALE)/BALL_DIAMETER_IN;
        double clubMphScale=(clubPxPerSec/pxPerIn)*IN_PER_SEC_TO_MPH;
        double clubMpsScale=clubMphScale/MPS_TO_MPH;
        double impactSec=strips.get(impactIdx).ptsUs/1e6;

        boolean hasLm=Double.isFinite(lmBallSpeedMps)&&lmBallSpeedMps>10.0;
        double clubMps,ballMps,smash;
        boolean calibrated=false;

        if(hasLm){
            ballMps=lmBallSpeedMps;
            double ratio=ballPxPerSec>0?(ballPxPerSec/clubPxPerSec):Double.NaN;
            if(Double.isFinite(ratio)&&ratio>=1.02&&ratio<=1.56){
                smash=ratio;
                clubMps=ballMps/smash;
                calibrated=true;
            }else{
                clubMps=clubMpsScale;
                smash=ballMps/clubMps;
            }
        }else{
            clubMps=clubMpsScale;
            if(ballPxPerSec>0){
                double ballMphScale=(ballPxPerSec/pxPerIn)*IN_PER_SEC_TO_MPH;
                ballMps=ballMphScale/MPS_TO_MPH;
                smash=ballPxPerSec/clubPxPerSec;
            }else{
                ballMps=Double.NaN;
                smash=Double.NaN;
            }
        }

        // 4. Physical sanity guardrails (never store garbage readings)
        double clubMph=clubMps*MPS_TO_MPH;
        if(!Double.isFinite(clubMph)||clubMph<35.0||clubMph>145.0)return null;
        if(Double.isFinite(smash)&&(smash<0.95||smash>1.58))return null;

        return new Result(round2(clubMps),Double.isFinite(smash)?round2(smash):Double.NaN,
            Double.isFinite(ballMps)?round2(ballMps):Double.NaN,round2(impactSec),
            calibrated,Math.round(clubPxPerSec),Math.round(ballPxPerSec));
    }

    private static double round2(double v){return Math.round(v*100.0)/100.0;}
}
