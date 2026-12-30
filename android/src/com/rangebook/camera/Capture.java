package com.rangebook.camera;

import android.annotation.SuppressLint;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.os.Handler;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import org.json.JSONObject;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import com.rangebook.camera.SwingBuffer.Frame;

/** Camera2 to an AVC surface, retaining compressed frames only. All state lives on the camera handler. */
final class Capture {
    static final class Mode {
        final String id, lens;
        final int sensor;
        final boolean front, fast, main;
        final Size size;
        final Range<Integer> range;
        Mode(String id, CameraCharacteristics c, Size size, Range<Integer> range, boolean fast, boolean firstOnSide, float mainSideFocal) {
            this.id=id;
            this.size=size;
            this.range=range;
            this.fast=fast;
            sensor=c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            front=c.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT;
            float[] focal=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            float f=(focal!=null && focal.length>0)?focal[0]:0f;
            String role=CaptureMath.lensRole(firstOnSide,f,mainSideFocal);
            this.main="Main".equals(role);
            String base=(front?"Front":"Rear")+" "+id+(role.isEmpty()?"":" ("+role+")");
            lens=base+(f>0f?String.format(Locale.US,"  ·  %.1f mm",f):"");
        }
        int fps(){return range.getUpper();}
        int rotation(int physical){return (sensor+(front?-physical:physical)+360)%360;}
        String label(){return size.getHeight()+"p   /   "+fps()+" fps"+(range.getLower()<fps()?" max":"");}
    }

    static List<Mode> modes(CameraManager manager) throws CameraAccessException {
        List<Mode> modes=new ArrayList<>();
        String firstRearId=null, firstFrontId=null;
        float mainRearFocal=0f, mainFrontFocal=0f;
        for(String id:manager.getCameraIdList()){
            CameraCharacteristics c=manager.getCameraCharacteristics(id);
            boolean isFront=c.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT;
            float[] focal=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            float f=(focal!=null && focal.length>0)?focal[0]:0f;
            if(!isFront && firstRearId==null){firstRearId=id;mainRearFocal=f;}
            if(isFront && firstFrontId==null){firstFrontId=id;mainFrontFocal=f;}
        }
        for(String id:manager.getCameraIdList()){
            CameraCharacteristics c=manager.getCameraCharacteristics(id);
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null)continue;
            Size[] enc=map.getOutputSizes(MediaCodec.class), view=map.getOutputSizes(SurfaceTexture.class);
            if(enc==null || view==null)continue;
            boolean isFront=c.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT;
            boolean firstOnSide=id.equals(isFront?firstFrontId:firstRearId);
            float mainSideFocal=isFront?mainFrontFocal:mainRearFocal;
            boolean high=false;
            for(int cap:c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))
                high |= cap==CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO;
            Size[] highSizes=high?map.getHighSpeedVideoSizes():null;
            for(Size size:Arrays.asList(new Size(1920,1080),new Size(1280,720),new Size(640,480))){
                if(!Arrays.asList(view).contains(size)||!Arrays.asList(enc).contains(size))continue;
                if(high && highSizes!=null && Arrays.asList(highSizes).contains(size)){
                    try{
                        Range<Integer>[] ranges=map.getHighSpeedVideoFpsRangesFor(size);
                        int[][] pairs=new int[ranges.length][2];
                        for(int i=0;i<ranges.length;i++){pairs[i][0]=ranges[i].getLower();pairs[i][1]=ranges[i].getUpper();}
                        for(int targetFps:new int[]{240,120}){
                            int lower=CaptureMath.pickHighSpeedLower(pairs,targetFps);
                            if(lower>0)modes.add(new Mode(id,c,size,new Range<>(lower,targetFps),true,firstOnSide,mainSideFocal));
                        }
                    }catch(IllegalArgumentException ignored){}
                }
                long min=Math.max(map.getOutputMinFrameDuration(MediaCodec.class,size),
                                  map.getOutputMinFrameDuration(SurfaceTexture.class,size));
                for(int fps:new int[]{60,30}){
                    Range<Integer> best=null;
                    for(Range<Integer> r:c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)){
                        if(r.getUpper()==fps && min*fps<=1_050_000_000L &&
                            (best==null||best.getLower()<r.getLower()))best=r;
                    }
                    if(best!=null)modes.add(new Mode(id,c,size,best,false,firstOnSide,mainSideFocal));
                }
            }
        }
        // Prefer the main rear camera, 240 fps then 120 fps if exposed, then a sustainable regular rate.
        modes.sort(Comparator.comparingInt((Mode m)->m.front?1:0)
            .thenComparingInt(m->m.main?0:1)
            .thenComparingInt(m->CaptureMath.fpsRank(m.fps()))
            .thenComparingInt(m->-m.size.getHeight()));
        return modes;
    }

    interface Events {
        void state(Capture from,String text,boolean ready,int remaining);
        void failed(Capture from,String text);
        void saved(File file,JSONObject meta);
        void message(String text);
    }
    private static final long CAPACITY=Math.min(96L*1024*1024,Runtime.getRuntime().maxMemory()*3/8);
    private final SwingBuffer buffer=new SwingBuffer(CAPACITY);
    private final List<Recording> recordings=new ArrayList<>();
    private final AtomicLong queuedBytes=new AtomicLong();
    private final Handler handler;
    private final Executor writer;
    private final File folder;
    private final Events events;
    final Mode mode;
    private MediaCodec codec;
    private CameraDevice device;
    private CameraCaptureSession session;
    private Surface encoder,preview;
    private MediaFormat format;
    private long lastReport;
    private boolean closed;
    volatile boolean shortSquare;

    Capture(Mode mode,Handler handler,Executor writer,File folder,Events events){
        this.mode=mode;
        this.handler=handler;
        this.writer=writer;
        this.folder=folder;
        this.events=events;
    }

    @SuppressLint("MissingPermission")
    void open(CameraManager manager,SurfaceTexture texture){
        if(closed)return;
        try {
            int w=mode.size.getWidth(),h=mode.size.getHeight(),fps=mode.fps();
            MediaFormat config=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,w,h);
            config.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            config.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
            config.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            config.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
            config.setInteger(MediaFormat.KEY_BIT_RATE,CaptureMath.bitrate(w,h,fps,CAPACITY));
            codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.setCallback(callback,handler);
            if(mode.fast){
                config.setInteger(MediaFormat.KEY_OPERATING_RATE,fps);
                try{codec.configure(config,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);}
                catch(Exception retry){
                    config.setInteger(MediaFormat.KEY_OPERATING_RATE,0);
                    codec.release();
                    codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
                    codec.setCallback(callback,handler);
                    codec.configure(config,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                }
            }else codec.configure(config,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder=codec.createInputSurface();
            codec.start();
            texture.setDefaultBufferSize(w,h);
            preview=new Surface(texture);
            manager.openCamera(mode.id,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice camera){
                    if(closed){camera.close();return;}
                    device=camera;
                    try {
                        List<Surface> targets=Arrays.asList(preview,encoder);
                        if(mode.fast)camera.createConstrainedHighSpeedCaptureSession(targets,configured,handler);
                        else camera.createCaptureSession(targets,configured,handler);
                    } catch(Exception e){fail();}
                }
                public void onError(CameraDevice d,int error){d.close();fail();}
                public void onDisconnected(CameraDevice d){d.close();fail();}
            },handler);
            handler.postDelayed(()->{if(!closed && buffer.duration()==0)fail();},9000);
        }catch(Exception e){fail();}
    }

    private final CameraCaptureSession.StateCallback configured=new CameraCaptureSession.StateCallback(){
        public void onConfigureFailed(CameraCaptureSession s){fail();}
        public void onConfigured(CameraCaptureSession s){
            if(closed){s.close();return;}
            session=s;
            try {
                CaptureRequest.Builder r=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                r.addTarget(preview);
                r.addTarget(encoder);
                r.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,mode.range);
                if(mode.fast){
                    r.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
                    CameraConstrainedHighSpeedCaptureSession high=(CameraConstrainedHighSpeedCaptureSession)s;
                    high.setRepeatingBurst(high.createHighSpeedRequestList(r.build()),null,handler);
                }else s.setRepeatingRequest(r.build(),null,handler);
            }catch(Exception e){fail();}
        }
    };

    private final MediaCodec.Callback callback=new MediaCodec.Callback(){
        public void onInputBufferAvailable(MediaCodec c,int index){}
        public void onOutputFormatChanged(MediaCodec c, MediaFormat f){format=f;}
        public void onError(MediaCodec c,MediaCodec.CodecException e){fail();}
        public void onOutputBufferAvailable(MediaCodec c,int index,MediaCodec.BufferInfo info){
            if(closed)return;
            try {
                if(info.size>0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                    ByteBuffer data=c.getOutputBuffer(index);
                    if(data!=null){
                        byte[] bytes=new byte[info.size];
                        data.get(bytes);
                        append(new Frame(info.presentationTimeUs,info.flags,bytes));
                    }
                }
                c.releaseOutputBuffer(index,false);
            }catch(RuntimeException e){fail();}
        }
    };

    private void append(Frame frame){
        if(!buffer.append(frame))return;
        int pending=recordings.size();
        for(int i=pending-1;i>=0;i--){
            Recording clip=recordings.get(i);
            boolean overflow=queuedBytes.get()>16L*1024*1024;
            if(!overflow)clip.enqueue(frame);
            if(overflow || frame.time>=clip.until)finish(clip);
        }
        // An upload on a fast LAN can finish before the next ordinary countdown tick.
        if((recordings.size()!=pending||frame.time-lastReport>=300_000)&&buffer.duration()>0){
            lastReport=frame.time;
            report();
        }
    }

    private void report(){
        if(closed)return;
        int remaining=0;
        if(!recordings.isEmpty()){
            long until=recordings.stream().mapToLong(r->r.until).max().orElse(0);
            remaining=(int)Math.max(0,Math.ceil((until-buffer.now())/1e6));
        }
        boolean brief=shortSquare;
        int actualFps=buffer.rate();
        String text=remaining>0?"Shot detected  ·  "+remaining+"s left":
            buffer.ready(brief)?"Ready":"Buffering  "+buffer.duration()/1_000_000+" / "+(brief?"3.6":"10.6")+"s";
        String hud=text+"  ·  "+mode.size.getHeight()+"p  ·  "+actualFps+" fps";
        if(remaining==0 && CaptureMath.isThrottled(mode.fast,mode.fps(),actualFps,buffer.duration()))
            hud+="  ·  "+CaptureMath.throttleHint(mode.fps());
        events.state(this,hud,buffer.ready(brief),remaining);
    }

    void save(JSONObject meta,int degrees,boolean brief){
        boolean square=meta.has("reading");
        if(closed || format==null || buffer.duration()<100_000){
            events.message("Camera is starting. Wait for Ready before hitting.");
            return;
        }
        // Independent Square triggers may overlap. Manual taps cannot duplicate a pending clip.
        if(!square && !recordings.isEmpty())return;
        if(recordings.size()>=4 || queuedBytes.get()>16L*1024*1024){
            events.message("Phone storage is too slow. Try a lower frame rate.");
            return;
        }
        Recording clip=new Recording(meta,mode.rotation(degrees),buffer.now(),format,square&&brief);
        recordings.add(clip);
        List<Frame> lead=buffer.snapshot(square,brief);
        writer.execute(()->clip.begin(lead));
        report();
        // Keep a partial recording if the encoder stops supplying frames.
        handler.postDelayed(()->{
            if(recordings.contains(clip)){
                finish(clip);
                if(!closed)fail();
            }
        },(clip.until-clip.trigger)/1000+5000);
    }

    private void finish(Recording clip){
        recordings.remove(clip);
        writer.execute(clip::end);
    }

    // All MediaMuxer calls run in order on the file executor. The initial batch shares the
    // ring's encoded frames. New frames stream straight to MP4 without another 10s of RAM.
    private final class Recording {
        final JSONObject meta;
        final int rotation;
        final long trigger,until;
        final MediaFormat track;
        final File file;
        final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        MediaMuxer mux;
        int index,count;
        long first,last;

        Recording(JSONObject meta,int rotation,long trigger,MediaFormat track,boolean brief){
            this.meta=meta;
            this.rotation=rotation;
            this.trigger=trigger;
            until=trigger+SwingBuffer.after(brief);
            this.track=track;
            file=new File(folder,meta.optString("id")+".mp4");
        }
        void begin(List<Frame> frames){
            try{
                first=frames.get(0).time;
                mux=new MediaMuxer(file.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                mux.setOrientationHint(rotation);
                index=mux.addTrack(track);
                mux.start();
                for(Frame frame:frames)write(frame);
            }catch(Exception e){abort();}
        }
        void enqueue(Frame frame){
            queuedBytes.addAndGet(frame.bytes.length);
            writer.execute(()->{
                try{if(mux!=null)write(frame);}
                catch(RuntimeException e){abort();}
                finally{queuedBytes.addAndGet(-frame.bytes.length);}
            });
        }
        void write(Frame frame){
            info.set(0,frame.bytes.length,frame.time-first,frame.flags);
            mux.writeSampleData(index,ByteBuffer.wrap(frame.bytes),info);
            last=frame.time;
            count++;
        }
        void end(){
            if(mux==null)return;
            try{
                mux.stop();
                mux.release();
                mux=null;
                double fps=(count-1)*1e6/(last-first);
                meta.put("fps",Math.round(fps*100)/100.0).put("tail",(last-trigger)/1e6)
                    .put("lead",(trigger-first)/1e6);
                events.saved(file,meta);
            }catch(Exception e){abort();}
        }
        void abort(){
            if(mux!=null){
                try{mux.release();}catch(RuntimeException ignored){}
                mux=null;
            }
            file.delete();
            events.message("Couldn’t save video. Check phone storage.");
        }
    }

    private void fail(){
        if(closed)return;
        close();
        events.failed(this,"Camera unavailable for this mode. Try 720p or a lower rate.");
    }
    void close(){
        if(closed)return;
        closed=true;
        for(Recording clip:new ArrayList<>(recordings))finish(clip);
        if(session!=null)session.close();
        if(device!=null)device.close();
        if(codec!=null)codec.release();
        if(encoder!=null)encoder.release();
        if(preview!=null)preview.release();
        buffer.clear();
    }
}
