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

/** Camera2 to an AVC surface, retaining compressed frames only. All state lives on the camera handler. */
final class Capture {
    static final class Mode {
        final String id, lens;
        final int sensor;
        final boolean front, fast;
        final Size size;
        final Range<Integer> range;
        Mode(String id, CameraCharacteristics c, Size size, Range<Integer> range, boolean fast) {
            this.id=id;
            this.size=size;
            this.range=range;
            this.fast=fast;
            sensor=c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            front=c.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT;
            float[] focal=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            lens=(front?"Front":"Rear")+" "+id+(focal!=null && focal.length>0?
                String.format(Locale.US,"  ·  %.1f mm",focal[0]):"");
        }
        int fps(){return range.getUpper();}
        int rotation(int physical){return (sensor+(front?-physical:physical)+360)%360;}
        String label(){return size.getHeight()+"p   /   "+fps()+" fps"+(range.getLower()<fps()?" max":"");}
    }

    static List<Mode> modes(CameraManager manager) throws CameraAccessException {
        List<Mode> modes=new ArrayList<>();
        for(String id:manager.getCameraIdList()){
            CameraCharacteristics c=manager.getCameraCharacteristics(id);
            StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null)continue;
            Size[] enc=map.getOutputSizes(MediaCodec.class), view=map.getOutputSizes(SurfaceTexture.class);
            if(enc==null || view==null)continue;
            boolean high=false;
            for(int cap:c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))
                high |= cap==CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO;
            for(Size size:Arrays.asList(new Size(1920,1080),new Size(1280,720),new Size(640,480))){
                if(!Arrays.asList(view).contains(size)||!Arrays.asList(enc).contains(size))continue;
                if(high && Arrays.asList(map.getHighSpeedVideoSizes()).contains(size)){
                    for(Range<Integer> range:map.getHighSpeedVideoFpsRangesFor(size)){
                        if(range.getLower().equals(range.getUpper()) && (range.getUpper()==120||range.getUpper()==240))
                            modes.add(new Mode(id,c,size,range,true));
                    }
                }
                long min=Math.max(map.getOutputMinFrameDuration(MediaCodec.class,size),
                                  map.getOutputMinFrameDuration(SurfaceTexture.class,size));
                for(int fps:new int[]{60,30}){
                    Range<Integer> best=null;
                    for(Range<Integer> r:c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)){
                        if(r.getUpper()==fps && min*fps<=1_050_000_000L &&
                            (best==null||best.getLower()<r.getLower()))best=r;
                    }
                    if(best!=null)modes.add(new Mode(id,c,size,best,false));
                }
            }
        }
        // Prefer the main rear camera, 120 fps if exposed, then a sustainable regular rate.
        modes.sort(Comparator.comparingInt((Mode m)->m.front?1:0)
            .thenComparingInt(m->m.fps()==120?0:m.fps()==60?1:m.fps()==30?2:3)
            .thenComparingInt(m->-m.size.getHeight()));
        return modes;
    }

    interface Events {
        void state(Capture from,String text,boolean ready);
        void failed(Capture from,String text);
        void saved(File file,JSONObject meta);
        void message(String text);
    }
    private static final class Frame {
        final long time;
        final int flags;
        final byte[] bytes;
        Frame(ByteBuffer data, MediaCodec.BufferInfo info){
            time=info.presentationTimeUs;
            flags=info.flags;
            bytes=new byte[info.size];
            data.get(bytes);
        }
        boolean sync(){return (flags & MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;}
    }
    private final Deque<Frame> ring=new ArrayDeque<>();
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
    private int bytes,orientation;
    private long lastReport,trigger;
    private boolean closed;
    private JSONObject pending;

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
            config.setInteger(MediaFormat.KEY_BIT_RATE,Math.max(4_000_000,Math.min(48_000_000,w*h*fps/8)));
            codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.setCallback(callback,handler);
            codec.configure(config,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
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
            handler.postDelayed(()->{if(!closed && ring.isEmpty())fail();},9000);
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
                    if(data!=null)append(new Frame(data,info));
                }
                c.releaseOutputBuffer(index,false);
            }catch(RuntimeException e){fail();}
        }
    };

    private void append(Frame f){
        if(!ring.isEmpty() && f.time<=ring.getLast().time)return;
        if(ring.isEmpty() && !f.sync())return;
        ring.add(f);
        bytes+=f.bytes.length;
        while(!ring.isEmpty() && (f.time-ring.getFirst().time>6_500_000 || bytes>48*1024*1024 || !ring.getFirst().sync()))
            bytes-=ring.removeFirst().bytes.length;
        if(ring.isEmpty())return;
        long duration=f.time-ring.getFirst().time;
        if(pending!=null && f.time-trigger>=1_400_000)finishClip();
        if(f.time-lastReport>=500_000 && duration>0){
            lastReport=f.time;
            boolean ready=duration>=2_000_000 && pending==null;
            String status=pending!=null?"Saving…":ready?"Ready":"Buffering…";
            events.state(this,status+"   ·   "+mode.size.getHeight()+"p   ·   "+
                Math.round((ring.size()-1)*1e6/duration)+" fps",ready);
        }
    }

    void save(JSONObject meta,int degrees){
        if(closed || format==null || pending!=null || ring.size()<2 ||
           ring.getLast().time-ring.getFirst().time<1_000_000){
            events.message("Camera busy or still buffering. Try again.");
            return;
        }
        pending=meta;
        orientation=mode.rotation(degrees);
        trigger=ring.getLast().time;
        events.state(this,"Saving follow-through…",false);
        handler.postDelayed(()->{if(pending==meta)finishClip();},3500);
    }

    private void finishClip(){
        JSONObject meta=pending;
        pending=null;
        if(ring.size()<2 || ring.getFirst().time>=trigger){events.message("Capture interrupted");return;}
        // Cut only at a sync frame so the first picture is decodable.
        List<Frame> copy=new ArrayList<>(ring);
        int start=0;
        for(int i=0;i<copy.size()&&copy.get(i).time<=trigger-3_500_000;i++)if(copy.get(i).sync())start=i;
        List<Frame> frames=copy.subList(start,copy.size());
        long tail=ring.getLast().time-trigger;
        int rotation=orientation;
        MediaFormat track=format;
        writer.execute(()->write(frames,track,meta,rotation,tail));
    }

    private void write(List<Frame> frames,MediaFormat track,JSONObject meta,int rotation,long tail){
        File file=new File(folder,meta.optString("id")+".mp4");
        try{
            long first=frames.get(0).time;
            double fps=(frames.size()-1)*1e6/(frames.get(frames.size()-1).time-first);
            meta.put("fps",Math.round(fps*100)/100.0).put("tail",tail/1e6);
            MediaMuxer mux=new MediaMuxer(file.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                mux.setOrientationHint(rotation);
                int index=mux.addTrack(track);
                mux.start();
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                for(Frame f:frames){
                    info.set(0,f.bytes.length,f.time-first,f.flags);
                    mux.writeSampleData(index,ByteBuffer.wrap(f.bytes),info);
                }
                mux.stop();
            }finally{mux.release();}
            events.saved(file,meta);
        }catch(Exception e){
            file.delete();
            events.message("Couldn’t save the video. Check phone storage.");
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
        if(pending!=null)finishClip();
        if(session!=null)session.close();
        if(device!=null)device.close();
        if(codec!=null)codec.release();
        if(encoder!=null)encoder.release();
        if(preview!=null)preview.release();
        ring.clear();
    }
}
