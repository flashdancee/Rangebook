package com.rangebook.camera;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Soft, zero-asset synthesized audio chimes for Launch Monitor ball-ready and shot-read events. */
final class Chime {
    private static final int RATE=24000;
    private static final ExecutorService AUDIO=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"rangebook-chime");
        t.setDaemon(true);
        return t;
    });

    private Chime(){}

    /** Single crisp, pleasant bell ping (A5, 880 Hz) when the LM detects the ball is set. */
    static void ballReady(){
        play("ballReady",new double[][]{{880.0,0.18,0.85}});
    }

    /** Subtle ascending two-note confirmation chime (D5 -> A5) when the LM reads a hit. */
    static void shotRead(){
        play("shotRead",new double[][]{{587.33,0.12,0.82},{880.0,0.22,0.90}});
    }

    private static void play(String tag,double[][] notes){
        AUDIO.execute(()->{
            AudioTrack track=null;
            try{
                int lead=(int)(RATE*0.08);  // 80ms silence wakes up Bluetooth/speaker amp cleanly
                int tail=(int)(RATE*0.08);
                int body=0;
                for(double[] n:notes)body+=(int)(RATE*n[1]);
                if(body<=0)return;
                short[] pcm=new short[lead+body+tail];
                int pos=lead;
                for(double[] n:notes){
                    double freq=n[0],dur=n[1],amp=n[2];
                    int len=(int)(RATE*dur);
                    int attack=Math.max(1,(int)(RATE*0.006));
                    for(int i=0;i<len&&pos<lead+body;i++,pos++){
                        double t=i/(double)RATE;
                        double env=(i<attack?i/(double)attack:1.0)*Math.exp(-t*7.5);
                        double sample=Math.sin(2.0*Math.PI*freq*t)*0.78
                            +Math.sin(4.0*Math.PI*freq*t)*0.22;
                        pcm[pos]=(short)Math.max(-32767,Math.min(32767,Math.round(sample*env*amp*32767.0)));
                    }
                }
                int minBuf=AudioTrack.getMinBufferSize(RATE,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
                int bufBytes=Math.max(minBuf,pcm.length*2);
                track=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                    .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
                if(track.getState()!=AudioTrack.STATE_INITIALIZED){
                    Log.w("Rangebook","Chime init failed ("+tag+") state="+track.getState());
                    return;
                }
                track.play();
                int written=track.write(pcm,0,pcm.length,AudioTrack.WRITE_BLOCKING);
                Log.i("Rangebook","Chime played "+tag+" samples="+written);
                Thread.sleep((long)(pcm.length*1000L/RATE)+60L);
            }catch(Throwable t){
                Log.w("Rangebook","Chime error ("+tag+")",t);
            }finally{
                if(track!=null){
                    try{track.stop();}catch(Throwable ignored){}
                    try{track.release();}catch(Throwable ignored){}
                }
            }
        });
    }
}
