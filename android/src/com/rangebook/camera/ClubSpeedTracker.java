package com.rangebook.camera;

import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java hardware-accelerated MediaExtractor + MediaCodec YUV420 clubhead speed tracker.
 * Decodes only the short window around impact (~0.5-1.5s), keeps a tiny 12-frame cropped ROI ring
 * buffer (<3 MB RAM), and delegates all pixel math to ClubSpeedMath.
 */
final class ClubSpeedTracker {
    private static final int RING_SIZE=12;
    private static final int MAX_DECODE_FRAMES=1200;

    private ClubSpeedTracker(){}

    /**
     * Analyzes a recorded Face-On high-speed swing video on-device.
     * @param file local MP4 file
     * @param approxImpactSec approximate impact time in seconds (e.g. lead - 0.5s), or <=0 to scan from 25%
     * @param leftHanded true for LH, false for RH
     * @param lmBallSpeedMps Launch Monitor ball speed in m/s (Double.NaN if camera-only)
     * @return Result if a clean clubhead reading was measured, or null if not confidently detected
     */
    static ClubSpeedMath.Result analyze(File file,double approxImpactSec,boolean leftHanded,double lmBallSpeedMps){
        if(file==null||!file.isFile()||file.length()<1024)return null;
        MediaExtractor extractor=new MediaExtractor();
        MediaCodec decoder=null;
        try{
            extractor.setDataSource(file.getAbsolutePath());
            int track=-1;
            MediaFormat format=null;
            for(int i=0;i<extractor.getTrackCount();i++){
                MediaFormat f=extractor.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("video/")){track=i;format=f;break;}
            }
            if(track<0||format==null)return null;
            extractor.selectTrack(track);

            long durUs=format.containsKey(MediaFormat.KEY_DURATION)?format.getLong(MediaFormat.KEY_DURATION):0;
            long startUs=approxImpactSec>1.0
                ?Math.max(0L,(long)((approxImpactSec-1.0)*1e6))
                :(durUs>0?durUs/5:0L);
            long endUs=approxImpactSec>1.0
                ?(long)((approxImpactSec+1.2)*1e6)
                :(durUs>0?Math.min(durUs,startUs+3_500_000L):startUs+3_500_000L);
            if(startUs>0)extractor.seekTo(startUs,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            String mime=format.getString(MediaFormat.KEY_MIME);
            decoder=MediaCodec.createDecoderByType(mime);
            decoder.configure(format,null,null,0);
            decoder.start();

            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean inputDone=false,outputDone=false;
            ClubSpeedMath.BallPos ball=null;
            int roiX=0,roiY=0,roiW=0,roiH=0;
            int baseBallPx=0;
            ArrayDeque<ClubSpeedMath.YuvStrip> ring=new ArrayDeque<>(RING_SIZE+2);
            int impactRingIdx=-1;
            int postFrames=0;
            int decoded=0;

            while(!outputDone&&decoded<MAX_DECODE_FRAMES){
                if(!inputDone){
                    int inIdx=decoder.dequeueInputBuffer(10_000);
                    if(inIdx>=0){
                        ByteBuffer inBuf=decoder.getInputBuffer(inIdx);
                        int size=inBuf!=null?extractor.readSampleData(inBuf,0):-1;
                        if(size<0){
                            decoder.queueInputBuffer(inIdx,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone=true;
                        }else{
                            long pts=extractor.getSampleTime();
                            decoder.queueInputBuffer(inIdx,0,size,pts,0);
                            extractor.advance();
                            if(pts>endUs)inputDone=true;
                        }
                    }
                }
                int outIdx=decoder.dequeueOutputBuffer(info,10_000);
                if(outIdx>=0){
                    boolean eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    if(info.size>0&&info.presentationTimeUs>=startUs-100_000L){
                        Image img=decoder.getOutputImage(outIdx);
                        if(img!=null){
                            try{
                                decoded++;
                                int fw=img.getWidth(),fh=img.getHeight();
                                if(ball==null){
                                    ball=detectBallFromImage(img,fw,fh);
                                    if(ball!=null){
                                        // Even-aligned hitting-zone ROI around the ball
                                        int rx1=Math.max(0,(int)ball.cx-420)&~1;
                                        int ry1=Math.max(0,(int)ball.cy-190)&~1;
                                        int rx2=Math.min(fw,(int)ball.cx+520)&~1;
                                        int ry2=Math.min(fh,(int)ball.cy+84)&~1;
                                        roiX=rx1;roiY=ry1;roiW=rx2-rx1;roiH=ry2-ry1;
                                        if(roiW<120||roiH<100){ball=null;}
                                        else{
                                            ClubSpeedMath.YuvStrip s0=cropStrip(img,info.presentationTimeUs,roiX,roiY,roiW,roiH);
                                            baseBallPx=ClubSpeedMath.ballPixelsAtTee(s0,ball.cx,ball.cy);
                                            if(baseBallPx<60){ball=null;}
                                            else ring.addLast(s0);
                                        }
                                    }
                                }else{
                                    ClubSpeedMath.YuvStrip strip=cropStrip(img,info.presentationTimeUs,roiX,roiY,roiW,roiH);
                                    ring.addLast(strip);
                                    if(impactRingIdx<0){
                                        while(ring.size()>RING_SIZE)ring.removeFirst();
                                        int curBallPx=ClubSpeedMath.ballPixelsAtTee(strip,ball.cx,ball.cy);
                                        if(ring.size()>=4 && curBallPx < baseBallPx*4/10){
                                            // Exact impact frame: ball just left the tee (previous frame was last frame on tee)
                                            impactRingIdx=ring.size()-1;
                                            postFrames=0;
                                        }
                                    }else{
                                        postFrames++;
                                        if(postFrames>=2)outputDone=true;
                                    }
                                }
                            }finally{img.close();}
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx,false);
                    if(eos)outputDone=true;
                }
            }

            if(ball==null||impactRingIdx<2){
                android.util.Log.i("Rangebook","ClubSpeedTracker miss: decoded="+decoded+" ball="+(ball!=null?String.format(java.util.Locale.US,"(%.0f,%.0f,d=%.0f)",ball.cx,ball.cy,ball.diamPx):"null")+" baseBallPx="+baseBallPx+" impactRingIdx="+impactRingIdx+" startUs="+startUs+" endUs="+endUs);
                return null;
            }
            List<ClubSpeedMath.YuvStrip> list=new ArrayList<>(ring);
            // Try impactRingIdx-1 and impactRingIdx (in case ball launched mid-exposure of the previous frame)
            ClubSpeedMath.Result r=ClubSpeedMath.analyze(list,impactRingIdx-1,ball,leftHanded,lmBallSpeedMps);
            if(r==null)r=ClubSpeedMath.analyze(list,impactRingIdx,ball,leftHanded,lmBallSpeedMps);
            android.util.Log.i("Rangebook","ClubSpeedTracker done: decoded="+decoded+" ball=("+(int)ball.cx+","+(int)ball.cy+",d="+(int)ball.diamPx+") impactIdx="+impactRingIdx+" res="+(r!=null?String.format(java.util.Locale.US,"%.1fmph/%.2f/cal=%s",r.clubSpeedMph(),r.smash,r.calibratedByLm):"null"));
            return r;
        }catch(Throwable t){
            android.util.Log.w("Rangebook","ClubSpeedTracker error",t);
            return null;
        }finally{
            if(decoder!=null){
                try{decoder.stop();}catch(Throwable ignored){}
                try{decoder.release();}catch(Throwable ignored){}
            }
            try{extractor.release();}catch(Throwable ignored){}
        }
    }

    private static ClubSpeedMath.BallPos detectBallFromImage(Image img,int fw,int fh){
        Image.Plane[] planes=img.getPlanes();
        if(planes==null||planes.length<3)return null;
        byte[] y=copyPlane(planes[0],0,0,fw,fh);
        byte[] u=copyPlane(planes[1],0,0,fw>>1,fh>>1);
        byte[] v=copyPlane(planes[2],0,0,fw>>1,fh>>1);
        return ClubSpeedMath.findBall(y,u,v,fw,fh);
    }

    private static ClubSpeedMath.YuvStrip cropStrip(Image img,long ptsUs,int x0,int y0,int w,int h){
        Image.Plane[] planes=img.getPlanes();
        byte[] y=copyPlane(planes[0],x0,y0,w,h);
        byte[] u=copyPlane(planes[1],x0>>1,y0>>1,w>>1,h>>1);
        byte[] v=copyPlane(planes[2],x0>>1,y0>>1,w>>1,h>>1);
        return new ClubSpeedMath.YuvStrip(ptsUs,x0,y0,w,h,y,u,v);
    }

    private static byte[] copyPlane(Image.Plane plane,int x0,int y0,int w,int h){
        ByteBuffer buf=plane.getBuffer();
        int rowStride=plane.getRowStride();
        int pixelStride=plane.getPixelStride();
        byte[] out=new byte[w*h];
        if(pixelStride==1){
            for(int row=0;row<h;row++){
                buf.position((y0+row)*rowStride+x0);
                buf.get(out,row*w,w);
            }
        }else{
            for(int row=0;row<h;row++){
                int base=(y0+row)*rowStride+x0*pixelStride;
                int dst=row*w;
                for(int col=0;col<w;col++)out[dst+col]=buf.get(base+col*pixelStride);
            }
        }
        return out;
    }
}
