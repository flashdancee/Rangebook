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

/** Direct Google Gemini API client using AndroidKeyStore AES-GCM, live model discovery, and HTTPS. */
final class GeminiAccount {
    private static final String INTERACTIONS_URL="https://generativelanguage.googleapis.com/v1beta/interactions";
    private static final String MODELS_URL="https://generativelanguage.googleapis.com/v1beta/models?pageSize=100";
    private static final String GENERATE_PREFIX="https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String ALIAS="rangebook.gemini.v1";
    private static final int B64=Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING;
    static final String DEFAULT_MODEL="gemini-helium";
    static final String[] DEFAULT_MODELS={"gemini-helium","gemini-4-neon","gemini-4-carbon","gemini-3.5-flash-lite"};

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
    synchronized String[] availableModels(){
        JSONArray saved=record.optJSONArray("models");
        if(saved!=null&&saved.length()>0){
            String[] list=new String[saved.length()];
            for(int i=0;i<saved.length();i++)list[i]=saved.optString(i,DEFAULT_MODEL);
            return list;
        }
        return DEFAULT_MODELS.clone();
    }

    synchronized void configure(String rawKey,String chosenModel)throws Exception{
        String k=rawKey==null?"":rawKey.trim();
        if(k.isEmpty())k=record.optString("apiKey","");
        if(k.length()<12||!k.matches("[\\x21-\\x7E]+"))throw invalid("Enter a valid Google AI Studio Gemini API key.");
        String m=chosenModel==null||chosenModel.trim().isEmpty()?DEFAULT_MODEL:chosenModel.trim();
        JSONObject next=new JSONObject(record.toString())
            .put("apiKey",k)
            .put("model",m)
            .put("session",UUID.randomUUID().toString());
        save(next);
    }

    synchronized void disconnect(){
        vault.edit().clear().apply();
        record=new JSONObject();
    }

    private static HttpsURLConnection open(String url,String method,String apiKey,int readTimeoutMs)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(readTimeoutMs);
        c.setRequestProperty("x-goog-api-key",apiKey);
        if("POST".equals(method))c.setRequestProperty("Content-Type","application/json; charset=UTF-8");
        return c;
    }

    /** Validates the API key via models.list, updates available models, and runs a quick inference check. */
    String testConnection()throws Exception{
        String apiKey,chosen;
        synchronized(this){
            apiKey=record.optString("apiKey","");
            chosen=model();
        }
        if(apiKey.isEmpty())throw invalid("Enter your Gemini API key first.");

        // 1. Fast key check + live model discovery (~300ms)
        List<String> discovered=listModels(apiKey);
        String resolved=pickBestModel(chosen,discovered);
        synchronized(this){
            JSONObject next=new JSONObject(record.toString()).put("model",resolved);
            if(!discovered.isEmpty())next.put("models",new JSONArray(discovered));
            save(next);
        }

        // 2. Quick end-to-end inference check (25s timeout, low thinking effort)
        inferWithTimeout("Reply with OK.","Ping",null,256,25000);
        return resolved;
    }

    private List<String> listModels(String apiKey)throws Exception{
        HttpsURLConnection c=open(MODELS_URL,"GET",apiKey,15000);
        try{
            int status=c.getResponseCode();
            String resp=readAll(status/100==2?c.getInputStream():c.getErrorStream(),512*1024);
            if(status/100!=2){
                String detail=extractError(resp);
                if(status==400||status==401||status==403)
                    throw invalid("Gemini rejected the API key (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
                throw invalid("Gemini models check failed (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
            }
            return parseModels(resp);
        }finally{c.disconnect();}
    }

    static List<String> parseModels(String rawJson)throws JSONException{
        JSONObject root=new JSONObject(rawJson);
        JSONArray arr=root.optJSONArray("models");
        ArrayList<String> out=new ArrayList<>();
        if(arr==null)return out;
        for(int i=0;i<arr.length();i++){
            JSONObject m=arr.optJSONObject(i);
            if(m==null)continue;
            String name=m.optString("name","");
            if(name.startsWith("models/"))name=name.substring(7);
            if(!name.startsWith("gemini-"))continue;
            String lower=name.toLowerCase(Locale.ROOT);
            if(lower.contains("embedding")||lower.contains("tts")||lower.contains("image")||
               lower.contains("omni")||lower.contains("live")||lower.contains("transcribe")||
               lower.contains("decision")||lower.contains("robotics")||lower.contains("audio"))continue;
            JSONArray methods=m.optJSONArray("supportedGenerationMethods");
            boolean canGenerate=methods==null;
            if(methods!=null){
                for(int j=0;j<methods.length();j++){
                    if("generateContent".equals(methods.optString(j))){canGenerate=true;break;}
                }
            }
            if(canGenerate&&!out.contains(name))out.add(name);
        }
        // Prefer current fast/frontier models first
        List<String> preferred=Arrays.asList(DEFAULT_MODELS);
        out.sort((a,b)->{
            int pa=preferred.indexOf(a),pb=preferred.indexOf(b);
            if(pa>=0&&pb>=0)return Integer.compare(pa,pb);
            if(pa>=0)return -1;
            if(pb>=0)return 1;
            boolean fa=a.contains("flash")||a.contains("helium"),fb=b.contains("flash")||b.contains("helium");
            if(fa!=fb)return fa?-1:1;
            return b.compareTo(a);
        });
        return out;
    }

    static String pickBestModel(String requested,List<String> discovered){
        if(discovered==null||discovered.isEmpty())return requested==null||requested.isEmpty()?DEFAULT_MODEL:requested;
        if(requested!=null&&discovered.contains(requested))return requested;
        for(String pref:DEFAULT_MODELS)if(discovered.contains(pref))return pref;
        return discovered.get(0);
    }

    String infer(String systemInstruction,String textInput,List<String> base64Jpegs,int maxTokens)throws Exception{
        return inferWithTimeout(systemInstruction,textInput,base64Jpegs,Math.max(maxTokens,1400),60000);
    }

    private String inferWithTimeout(String systemInstruction,String textInput,List<String> base64Jpegs,
                                    int maxTokens,int readTimeoutMs)throws Exception{
        String apiKey,activeModel;
        synchronized(this){
            apiKey=record.optString("apiKey","");
            activeModel=model();
        }
        if(apiKey.isEmpty())throw invalid("Connect your Gemini API key in Coach or Settings.");

        // 1. Primary path: modern Interactions API (v1beta/interactions)
        try{
            return callInteractions(apiKey,activeModel,systemInstruction,textInput,base64Jpegs,maxTokens,readTimeoutMs,true);
        }catch(InteractionsFallback fallback){
            // Fallback for keys/models not yet enabled on Interactions or rejecting thinking_level
            if(fallback.retryWithoutThinking){
                try{
                    return callInteractions(apiKey,activeModel,systemInstruction,textInput,base64Jpegs,maxTokens,readTimeoutMs,false);
                }catch(InteractionsFallback second){
                    return callGenerateContent(apiKey,activeModel,systemInstruction,textInput,base64Jpegs,maxTokens,readTimeoutMs);
                }
            }
            return callGenerateContent(apiKey,activeModel,systemInstruction,textInput,base64Jpegs,maxTokens,readTimeoutMs);
        }
    }

    private static final class InteractionsFallback extends Exception {
        final boolean retryWithoutThinking;
        InteractionsFallback(boolean retryWithoutThinking){this.retryWithoutThinking=retryWithoutThinking;}
    }

    private String callInteractions(String apiKey,String activeModel,String systemInstruction,String textInput,
                                    List<String> base64Jpegs,int maxTokens,int readTimeoutMs,boolean withThinking)throws Exception{
        JSONArray input=new JSONArray();
        if(textInput!=null&&!textInput.isEmpty()){
            input.put(new JSONObject().put("type","text").put("text",textInput));
        }
        if(base64Jpegs!=null){
            for(String b64:base64Jpegs){
                input.put(new JSONObject().put("type","image").put("mime_type","image/jpeg").put("data",b64));
            }
        }
        JSONObject genCfg=new JSONObject().put("max_output_tokens",maxTokens);
        if(withThinking)genCfg.put("thinking_level","low");
        JSONObject body=new JSONObject()
            .put("model",activeModel)
            .put("store",false)
            .put("input",input)
            .put("generation_config",genCfg);
        if(systemInstruction!=null&&!systemInstruction.isEmpty()){
            body.put("system_instruction",systemInstruction);
        }

        HttpsURLConnection c=open(INTERACTIONS_URL,"POST",apiKey,readTimeoutMs);
        try{
            byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int status=c.getResponseCode();
            String resp=readAll(status/100==2?c.getInputStream():c.getErrorStream(),512*1024);
            if(status==404)throw new InteractionsFallback(false);
            if(status==400&&withThinking&&resp.toLowerCase(Locale.ROOT).contains("thinking"))
                throw new InteractionsFallback(true);
            if(status/100!=2){
                String detail=extractError(resp);
                if(status==401||status==403)throw invalid("Gemini rejected the API key (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
                if(status==429)throw invalid("Gemini quota/rate limit reached (HTTP 429)"+(detail.isEmpty()?"":": "+detail));
                if(status==400)throw new InteractionsFallback(false);
                throw invalid("Gemini API error (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
            }
            String text=extractText(resp);
            if(text.isEmpty())throw invalid("Gemini returned an empty response. Try another model.");
            return text;
        }finally{c.disconnect();}
    }

    private String callGenerateContent(String apiKey,String activeModel,String systemInstruction,String textInput,
                                       List<String> base64Jpegs,int maxTokens,int readTimeoutMs)throws Exception{
        JSONArray parts=new JSONArray();
        if(textInput!=null&&!textInput.isEmpty()){
            parts.put(new JSONObject().put("text",textInput));
        }
        if(base64Jpegs!=null){
            for(String b64:base64Jpegs){
                parts.put(new JSONObject().put("inline_data",new JSONObject()
                    .put("mime_type","image/jpeg").put("data",b64)));
            }
        }
        JSONObject body=new JSONObject()
            .put("contents",new JSONArray().put(new JSONObject().put("role","user").put("parts",parts)))
            .put("generationConfig",new JSONObject().put("maxOutputTokens",maxTokens));
        if(systemInstruction!=null&&!systemInstruction.isEmpty()){
            body.put("system_instruction",new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text",systemInstruction))));
        }

        HttpsURLConnection c=open(GENERATE_PREFIX+activeModel+":generateContent","POST",apiKey,readTimeoutMs);
        try{
            byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int status=c.getResponseCode();
            String resp=readAll(status/100==2?c.getInputStream():c.getErrorStream(),512*1024);
            if(status/100!=2){
                String detail=extractError(resp);
                if(status==401||status==403)throw invalid("Gemini rejected the API key (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
                if(status==429)throw invalid("Gemini quota/rate limit reached (HTTP 429)"+(detail.isEmpty()?"":": "+detail));
                throw invalid("Gemini error for "+activeModel+" (HTTP "+status+")"+(detail.isEmpty()?"":": "+detail));
            }
            String text=extractGenerateContentText(resp);
            if(text.isEmpty())throw invalid("Gemini returned an empty response for "+activeModel+".");
            return text;
        }finally{c.disconnect();}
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

    static String extractError(String rawJson){
        if(rawJson==null||rawJson.trim().isEmpty())return "";
        try{
            String s=rawJson.trim();
            JSONObject obj=s.startsWith("[")?new JSONArray(s).optJSONObject(0):new JSONObject(s);
            if(obj==null)return "";
            JSONObject err=obj.optJSONObject("error");
            if(err!=null&&!err.optString("message").isEmpty())return err.optString("message").trim();
            return obj.optString("message","").trim();
        }catch(Exception ignored){return "";}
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

    static String extractGenerateContentText(String rawJson)throws JSONException{
        JSONObject root=new JSONObject(rawJson);
        JSONArray candidates=root.optJSONArray("candidates");
        if(candidates==null||candidates.length()==0)return "";
        JSONObject first=candidates.optJSONObject(0);
        if(first==null)return "";
        JSONObject content=first.optJSONObject("content");
        if(content==null)return "";
        JSONArray parts=content.optJSONArray("parts");
        if(parts==null)return "";
        StringBuilder out=new StringBuilder();
        for(int i=0;i<parts.length();i++){
            JSONObject part=parts.optJSONObject(i);
            if(part!=null&&!part.optBoolean("thought",false)){
                String t=part.optString("text","");
                if(!t.isEmpty())out.append(t);
            }
        }
        return out.toString().trim();
    }
}
