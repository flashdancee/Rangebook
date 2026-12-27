package com.rangebook.camera;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static com.rangebook.camera.PhoneLibrary.invalid;

/** Direct Google Gemini Interactions API client (v1) using AndroidKeyStore AES-GCM and HTTPS. */
final class GeminiAccount {
    private static final String ENDPOINT="https://generativelanguage.googleapis.com/v1/interactions";
    private static final String ALIAS="rangebook.gemini.v1";
    private static final int B64=Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING;
    static final String DEFAULT_MODEL="gemini-helium";
    static final String[] MODELS={"gemini-helium","gemini-4-neon","gemini-4-carbon","gemini-3.5-flash-lite"};

    final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final SharedPreferences vault;
    private JSONObject record=new JSONObject();

    GeminiAccount(Context context){
        vault=context.getApplicationContext().getSharedPreferences("gemini_ai",Context.MODE_PRIVATE);
        load();
    }

    private synchronized void load(){
        try{
            String blob=vault.getString("cfg",null);
            if(blob!=null){
                byte[] bytes=Base64.decode(blob,B64);
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,bytes,0,12));
                record=new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
            }
        }catch(Exception ignored){record=new JSONObject();}
    }

    private SecretKey key()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    private synchronized void save(JSONObject next)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        ByteArrayOutputStream blob=new ByteArrayOutputStream();
        blob.write(cipher.getIV());
        blob.write(cipher.doFinal(next.toString().getBytes(StandardCharsets.UTF_8)));
        if(!vault.edit().putString("cfg",Base64.encodeToString(blob.toByteArray(),B64)).commit())throw new IOException();
        record=next;
    }

    synchronized boolean ready(){return !record.optString("apiKey","").isEmpty();}
    synchronized String model(){
        String m=record.optString("model",DEFAULT_MODEL);
        return m.isEmpty()?DEFAULT_MODEL:m;
    }
    synchronized String session(){return record.optString("session","");}

    synchronized void configure(String rawKey,String chosenModel)throws Exception{
        String k=rawKey==null?"":rawKey.trim();
        if(k.isEmpty())k=record.optString("apiKey","");
        if(k.length()<12||!k.matches("[\\x21-\\x7E]+"))throw invalid("Enter a valid Google AI Studio Gemini API key.");
        String m=chosenModel==null||chosenModel.trim().isEmpty()?DEFAULT_MODEL:chosenModel.trim();
        JSONObject next=new JSONObject()
            .put("apiKey",k)
            .put("model",m)
            .put("session",UUID.randomUUID().toString());
        save(next);
    }

    synchronized void selectModel(String chosenModel)throws Exception{
        if(!ready())throw invalid("Connect Gemini first.");
        configure("",chosenModel);
    }

    synchronized void disconnect(){
        vault.edit().clear().apply();
        record=new JSONObject();
    }

    String infer(String systemInstruction,String textInput,List<String> base64Jpegs,int maxTokens)throws Exception{
        String apiKey,activeModel;
        synchronized(this){
            apiKey=record.optString("apiKey","");
            activeModel=model();
        }
        if(apiKey.isEmpty())throw invalid("Connect your Gemini API key in Coach or Settings.");
        JSONArray input=new JSONArray();
        if(textInput!=null&&!textInput.isEmpty()){
            input.put(new JSONObject().put("type","text").put("text",textInput));
        }
        if(base64Jpegs!=null){
            for(String b64:base64Jpegs){
                input.put(new JSONObject().put("type","image").put("mime_type","image/jpeg").put("data",b64));
            }
        }
        JSONObject body=new JSONObject()
            .put("model",activeModel)
            .put("store",false)
            .put("input",input)
            .put("generation_config",new JSONObject().put("max_output_tokens",maxTokens));
        if(systemInstruction!=null&&!systemInstruction.isEmpty()){
            body.put("system_instruction",systemInstruction);
        }

        HttpsURLConnection c=(HttpsURLConnection)new URL(ENDPOINT).openConnection();
        c.setRequestMethod("POST");
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(90000);
        c.setRequestProperty("Content-Type","application/json");
        c.setRequestProperty("x-goog-api-key",apiKey);
        try{
            byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int status=c.getResponseCode();
            String resp=readAll(status/100==2?c.getInputStream():c.getErrorStream(),512*1024);
            if(status==401||status==403)throw invalid("Gemini rejected the API key (HTTP "+status+"). Check your key in Google AI Studio.");
            if(status==429)throw invalid("Gemini rate limit reached (HTTP 429). Wait a moment and retry.");
            if(status/100!=2)throw invalid("Gemini API returned HTTP "+status+". Check your key and model access.");
            String text=extractText(resp);
            if(text.isEmpty())throw invalid("Gemini returned an empty response. Try again.");
            return text;
        }finally{c.disconnect();}
    }

    void testConnection()throws Exception{
        infer("Reply with OK.","Ping",null,16);
    }

    private static String readAll(InputStream in,int limit)throws IOException{
        if(in==null)return "";
        try(InputStream s=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=s.read(buf))!=-1){
                if(out.size()+n>limit)break;
                out.write(buf,0,n);
            }
            return out.toString("UTF-8");
        }
    }

    /** Extracts trailing model_output text from a Gemini Interactions API REST response. */
    static String extractText(String rawJson)throws JSONException{
        JSONObject root=new JSONObject(rawJson);
        JSONArray steps=root.optJSONArray("steps");
        if(steps!=null&&steps.length()>0){
            ArrayList<String> trailing=new ArrayList<>();
            for(int i=steps.length()-1;i>=0;i--){
                JSONObject step=steps.optJSONObject(i);
                if(step==null)continue;
                if(!"model_output".equals(step.optString("type"))){
                    if(!trailing.isEmpty())break;
                    continue;
                }
                JSONArray content=step.optJSONArray("content");
                if(content==null)continue;
                StringBuilder chunk=new StringBuilder();
                for(int j=0;j<content.length();j++){
                    JSONObject part=content.optJSONObject(j);
                    if(part!=null&&"text".equals(part.optString("type"))){
                        String t=part.optString("text","");
                        if(!t.isEmpty())chunk.append(t);
                    }
                }
                if(chunk.length()>0)trailing.add(chunk.toString());
            }
            if(!trailing.isEmpty()){
                Collections.reverse(trailing);
                StringBuilder out=new StringBuilder();
                for(String s:trailing)out.append(s);
                return out.toString().trim();
            }
        }
        // Fallback for outputs array if returned
        JSONArray outputs=root.optJSONArray("outputs");
        if(outputs!=null){
            StringBuilder out=new StringBuilder();
            for(int i=0;i<outputs.length();i++){
                JSONObject part=outputs.optJSONObject(i);
                if(part!=null&&"text".equals(part.optString("type"))){
                    out.append(part.optString("text",""));
                }
            }
            return out.toString().trim();
        }
        return "";
    }
}
