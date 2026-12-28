package com.rangebook.camera;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;
import static com.rangebook.camera.MainActivity.*;

/** Continuous voice-to-text dictation modal that stays open across pauses until the golfer taps Done. */
final class VoiceDictation implements RecognitionListener {
    private final MainActivity a;
    private final Consumer<String> onDone;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final StringBuilder committed=new StringBuilder();
    private String partial="";
    private SpeechRecognizer recognizer;
    private AlertDialog dialog;
    private TextView statusView,transcriptView;
    private Button pauseBtn;
    private boolean paused,closed,listening;
    private final Runnable restartTask=this::startListening;

    VoiceDictation(MainActivity activity,String existing,Consumer<String> onDone){
        this.a=activity;
        this.onDone=onDone;
        if(existing!=null&&!existing.trim().isEmpty())committed.append(existing.trim());
    }

    void show(String prompt){
        if(!SpeechRecognizer.isRecognitionAvailable(a)){
            a.fallbackSpeechIntent(prompt,committed.toString(),onDone);
            return;
        }
        LinearLayout root=a.line(false);
        root.setPadding(a.dp(18),a.dp(12),a.dp(18),a.dp(12));
        root.setBackgroundColor(PAPER);

        statusView=a.text("● Listening… speak freely, pause anytime",14,INK);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(statusView);

        transcriptView=a.text("",16,INK);
        transcriptView.setMinLines(4);
        transcriptView.setPadding(a.dp(12),a.dp(10),a.dp(12),a.dp(10));
        GradientDrawable box=new GradientDrawable();
        box.setColor(Color.WHITE);
        box.setCornerRadius(a.dp(12));
        box.setStroke(a.dp(1),0xffdae1d6);
        transcriptView.setBackground(box);
        ScrollView scroll=new ScrollView(a);
        scroll.addView(transcriptView);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,a.dp(150));
        sp.setMargins(0,a.dp(8),0,a.dp(10));
        root.addView(scroll,sp);

        Button doneBtn=a.button("Done  ·  Save note",INK,()->{
            String result=combined();
            finish();
            onDone.accept(result);
        });
        doneBtn.setTextSize(16);
        a.add(root,doneBtn,0,54);

        pauseBtn=a.button("Pause mic",GREEN,this::togglePause);
        Button clearBtn=a.button("Clear",Color.WHITE,()->{
            committed.setLength(0);
            partial="";
            updateTranscript();
        });
        a.pair(root,pauseBtn,clearBtn);

        dialog=new AlertDialog.Builder(a)
            .setTitle(prompt!=null&&!prompt.isEmpty()?prompt:"Voice notes")
            .setView(root)
            .setNegativeButton("Cancel",(d,i)->finish())
            .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d->release());
        updateTranscript();
        dialog.show();

        recognizer=SpeechRecognizer.createSpeechRecognizer(a);
        recognizer.setRecognitionListener(this);
        startListening();
    }

    private void togglePause(){
        if(closed)return;
        paused=!paused;
        main.removeCallbacks(restartTask);
        if(paused){
            listening=false;
            if(recognizer!=null)try{recognizer.stopListening();}catch(Exception ignored){}
            pauseBtn.setText("Resume mic");
            statusView.setText("❚❚ Paused — tap Resume mic to keep talking");
        }else{
            pauseBtn.setText("Pause mic");
            startListening();
        }
    }

    private void startListening(){
        if(closed||paused||recognizer==null||a.isDestroyed())return;
        main.removeCallbacks(restartTask);
        Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,6000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,5000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,15000L);
        try{
            listening=true;
            statusView.setText("● Listening… speak freely, pause anytime");
            recognizer.startListening(intent);
        }catch(Exception e){
            listening=false;
            statusView.setText("Mic busy — retrying…");
            scheduleRestart(600);
        }
    }

    private void scheduleRestart(long delayMs){
        if(closed||paused)return;
        main.removeCallbacks(restartTask);
        main.postDelayed(restartTask,delayMs);
    }

    private String combined(){
        String base=committed.toString().trim();
        String p=partial==null?"":partial.trim();
        if(base.isEmpty())return p;
        if(p.isEmpty())return base;
        return base+" "+p;
    }

    private void updateTranscript(){
        String text=combined();
        if(text.isEmpty()){
            transcriptView.setText("Start talking whenever you’re ready.\n\nPausing won’t close this screen — tap \"Done · Save note\" when finished.");
            transcriptView.setTextColor(MUTED);
        }else{
            transcriptView.setText(text);
            transcriptView.setTextColor(INK);
        }
    }

    private void finish(){
        closed=true;
        if(dialog!=null&&dialog.isShowing())dialog.dismiss();
        release();
    }

    private void release(){
        closed=true;
        listening=false;
        main.removeCallbacksAndMessages(null);
        if(recognizer!=null){
            try{recognizer.cancel();}catch(Exception ignored){}
            try{recognizer.destroy();}catch(Exception ignored){}
            recognizer=null;
        }
    }

    @Override public void onReadyForSpeech(Bundle params){
        if(!closed&&!paused)statusView.setText("● Listening… speak freely, pause anytime");
    }
    @Override public void onBeginningOfSpeech(){
        if(!closed&&!paused)statusView.setText("● Hearing you…");
    }
    @Override public void onRmsChanged(float rmsdB){}
    @Override public void onBufferReceived(byte[] buffer){}
    @Override public void onEndOfSpeech(){
        if(!closed&&!paused)statusView.setText("● Processing pause… staying open");
    }
    @Override public void onPartialResults(Bundle partialResults){
        if(closed)return;
        ArrayList<String> list=partialResults!=null?partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION):null;
        if(list!=null&&!list.isEmpty()&&list.get(0)!=null){
            partial=list.get(0).trim();
            updateTranscript();
        }
    }
    @Override public void onResults(Bundle results){
        listening=false;
        if(closed)return;
        ArrayList<String> list=results!=null?results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION):null;
        String piece=(list!=null&&!list.isEmpty()&&list.get(0)!=null)?list.get(0).trim():"";
        if(!piece.isEmpty()){
            if(committed.length()>0)committed.append(". ");
            committed.append(piece);
        }
        partial="";
        updateTranscript();
        if(!paused)scheduleRestart(250);
    }
    @Override public void onError(int error){
        listening=false;
        if(closed)return;
        // Commit any partial words if recognizer timed out mid-thought
        if(partial!=null&&!partial.trim().isEmpty()){
            if(committed.length()>0)committed.append(" ");
            committed.append(partial.trim());
            partial="";
            updateTranscript();
        }
        if(error==SpeechRecognizer.ERROR_NO_MATCH||error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT){
            if(!paused){
                statusView.setText("● Listening… pause anytime (tap Done when finished)");
                scheduleRestart(350);
            }
            return;
        }
        if(error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY){
            scheduleRestart(600);
            return;
        }
        paused=true;
        pauseBtn.setText("Resume mic");
        String reason=error==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS?"Allow microphone permission in Android Settings."
            :error==SpeechRecognizer.ERROR_NETWORK||error==SpeechRecognizer.ERROR_NETWORK_TIMEOUT?"Speech recognition needs internet or an offline voice pack."
            :"Mic paused (error "+error+"). Tap Resume mic or Done to keep your note.";
        statusView.setText(reason);
    }
    @Override public void onEvent(int eventType,Bundle params){}
}
