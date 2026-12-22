package com.rangebook.camera;

import android.content.*;
import android.net.Uri;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

import static com.rangebook.camera.PhoneLibrary.invalid;

/** OpenAI's public, locally hosted client flow. No developer secret or studio credentials. */
final class PlanAccount {
    private static final String AUTH="https://auth.openai.com", API="https://api.openai.com/v1";
    private static final String TOKEN=AUTH+"/api/accounts/oauth/token", ALIAS="rangebook.phone.account.v1";
    private static final String DIRECT="chatgpt.tokens.use.direct", NEW="dynamic_agent_client";
    private static final String REQUIRED="openid profile email offline_access resource.invoke "+DIRECT;
    private static final int B64=Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING;
    private final SharedPreferences vault;
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile ServerSocket pending;
    private volatile String email="",model="",session="";
    private volatile boolean authorized;
    private JSONObject record=new JSONObject();
    private boolean broken;
    PlanAccount(Context context){
        vault=context.getSharedPreferences("plan",Context.MODE_PRIVATE);
        try{
            String blob=vault.getString("credentials",null);
            if(blob!=null){
                byte[] bytes=Base64.decode(blob,B64);
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,bytes,0,12));
                record=new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
                status();
            }
        }catch(Exception ignored){broken=true;}
    }
    String email(){return email;}
    String model(){return model;}
    String session(){return session;}
    boolean ready(){return authorized&&!model.isEmpty();}
    boolean active(){return pending!=null;}
    boolean broken(){return broken;}
    boolean registered(){return vault.contains("client");}
    private void status(){
        email=record.optString("email","");
        model=record.optString("model","");
        session=record.optString("session","");
        authorized=Arrays.asList(record.optString("scope").split("\\s+")).contains(DIRECT)
            &&!record.optString("access_token").isEmpty();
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
    private void save(JSONObject next)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        ByteArrayOutputStream blob=new ByteArrayOutputStream();
        blob.write(cipher.getIV());
        blob.write(cipher.doFinal(next.toString().getBytes(StandardCharsets.UTF_8)));
        if(!vault.edit().putString("credentials",Base64.encodeToString(blob.toByteArray(),B64))
            .putString("client",next.getString("client_id")).putString("subject",next.getString("sub")).commit())throw new IOException();
        record=next;broken=false;status();
    }
    private static String random(){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.encodeToString(bytes,B64);
    }
    static String form(String... pairs)throws Exception{
        StringJoiner output=new StringJoiner("&");
        for(int i=0;i<pairs.length;i+=2)output.add(pairs[i]+"="+URLEncoder.encode(pairs[i+1],"UTF-8"));
        return output.toString();
    }
    private static HttpsURLConnection request(String url,String type,String body,String bearer)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        c.setConnectTimeout(12000);c.setReadTimeout(url.endsWith("/responses")?120000:20000);
        if(bearer!=null)c.setRequestProperty("Authorization","Bearer "+bearer);
        if(url.endsWith("/responses"))c.setRequestProperty("Accept","text/event-stream");
        try{
            if(body!=null){
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type",type);
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            }
            int status=c.getResponseCode();
            if(status==429)throw invalid("ChatGPT usage limit reached. Check Manage usage or try later.");
            if(status==401||status==403)throw invalid("Check your ChatGPT plan permissions and sign in again.");
            if(status/100!=2)throw invalid("ChatGPT could not complete this request ("+status+"). Check access, model and connection.");
            return c;
        }catch(Exception e){c.disconnect();throw e;}
    }
    private static JSONObject json(String url,String post,String bearer)throws Exception{
        HttpsURLConnection c=request(url,"application/x-www-form-urlencoded",post,bearer);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[8192];int n;
            while((n=in.read(b))!=-1){
                if(out.size()+n>4194304)throw new IOException();
                out.write(b,0,n);
            }
            return new JSONObject(out.toString("UTF-8"));
        }finally{c.disconnect();}
    }
    private static JSONObject decode(String part)throws Exception{
        return new JSONObject(new String(Base64.decode(part,B64),StandardCharsets.UTF_8));
    }
    static JSONObject verify(String jwt,String client,String nonce,JSONArray keys,long now)throws Exception{
        String[] parts=jwt.split("\\.",-1);
        if(parts.length!=3)throw new GeneralSecurityException();
        JSONObject header=decode(parts[0]);
        if(!"RS256".equals(header.getString("alg"))||header.has("crit"))throw new GeneralSecurityException();
        boolean trusted=false;
        for(int i=0;i<keys.length();i++){
            JSONObject jwk=keys.getJSONObject(i);
            if(!header.getString("kid").equals(jwk.optString("kid"))||!"RSA".equals(jwk.optString("kty"))||
               !"sig".equals(jwk.optString("use","sig"))||!"RS256".equals(jwk.optString("alg","RS256")))continue;
            RSAPublicKeySpec spec=new RSAPublicKeySpec(new BigInteger(1,Base64.decode(jwk.getString("n"),B64)),
                new BigInteger(1,Base64.decode(jwk.getString("e"),B64)));
            Signature signature=Signature.getInstance("SHA256withRSA");
            signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec));
            signature.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
            trusted=signature.verify(Base64.decode(parts[2],B64));
            break;
        }
        if(!trusted)throw new GeneralSecurityException();
        JSONObject claims=decode(parts[1]);
        JSONArray aud=claims.optJSONArray("aud");
        boolean matches=client.equals(claims.opt("aud"));
        if(aud!=null)for(int i=0;i<aud.length();i++)matches|=client.equals(aud.optString(i));
        if(!matches||!AUTH.equals(claims.getString("iss"))||!nonce.equals(claims.getString("nonce"))||
            claims.getLong("exp")<=now||claims.optLong("nbf")>now+60||claims.optLong("iat")>now+60||
            claims.getString("sub").isEmpty()||((aud!=null&&aud.length()>1||claims.has("azp"))&&!client.equals(claims.optString("azp"))))
            throw new GeneralSecurityException();
        return claims;
    }
    static String callback(String line,String address,String expected,String state,String client)throws Exception{
        String[] parts=line.split(" ");
        if(parts.length!=3||!"GET".equals(parts[0])||!parts[1].startsWith("/auth/callback?")||
            !expected.equals(address))return null;
        Uri uri=Uri.parse("http://"+expected+parts[1]);
        for(String k:new String[]{"state","code","error","client_id"})if(uri.getQueryParameters(k).size()>1)return null;
        if(!state.equals(uri.getQueryParameter("state")))return null;
        if(uri.getQueryParameter("error")!=null)return "";
        String code=uri.getQueryParameter("code"),id=uri.getQueryParameter("client_id");
        if(NEW.equals(client)){
            if(id==null||NEW.equals(id)||!id.matches("[a-zA-Z0-9_-]{5,256}"))return null;
        }else if(id!=null&&!client.equals(id))return null;
        if(code==null||code.isEmpty())return null;
        return (id==null?client:id)+" "+code;
    }
    private static String readLine(InputStream in)throws IOException{
        StringBuilder s=new StringBuilder();int n;
        while((n=in.read())!=-1&&n!='\n'){if(n!='\r')s.append((char)n);if(s.length()>16384)throw new IOException();}
        return s.toString();
    }
    private static String listen(ServerSocket listener,String address,String state,String client)throws Exception{
        long stop=android.os.SystemClock.elapsedRealtime()+240000;
        while(android.os.SystemClock.elapsedRealtime()<stop&&!listener.isClosed()){
            listener.setSoTimeout(1500);
            try(Socket socket=listener.accept()){
                socket.setSoTimeout(2500);
                InputStream in=new BufferedInputStream(socket.getInputStream());
                String first=readLine(in),host="";
                for(int i=0;i<80;i++){
                    String line=readLine(in);if(line.isEmpty())break;
                    if(line.regionMatches(true,0,"Host:",0,5))host=line.substring(5).trim();
                }
                String result=callback(first,host,address,state,client);
                String message=result==null?"Invalid callback.":"Return to Rangebook to finish sign-in.";
                String page="HTTP/1.1 "+(result==null?"400 Bad Request":"200 OK")+"\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"+message;
                socket.getOutputStream().write(page.getBytes(StandardCharsets.UTF_8));
                if(result!=null)return result;
            }catch(SocketTimeoutException ignored){}
        }
        throw invalid("Sign-in timed out or was cancelled. Try again.");
    }
    void cancel(){ServerSocket listener=pending;if(listener!=null)try{listener.close();}catch(IOException ignored){}}
    void login(java.util.function.Consumer<Uri> open,boolean newAccount)throws Exception{
        String host=vault.getString("host",null);
        if(host==null){
            host="urn:uuid:"+UUID.randomUUID();
            if(!vault.edit().putString("host",host).commit())throw new IOException();
        }
        String client=newAccount?NEW:vault.getString("client",NEW);
        String verifier=random(),nonce=random(),state=random();
        String challenge=Base64.encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(verifier.getBytes(StandardCharsets.US_ASCII)),B64);
        String response,redirect;
        try(ServerSocket socket=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
            pending=socket;
            String address="127.0.0.1:"+socket.getLocalPort();
            redirect="http://"+address+"/auth/callback";
            String params=form("client_id",client,"ext_agent_host_id",host,"response_type","code",
                "scope",REQUIRED,"resource",API,"redirect_uri",redirect,"state",state,"nonce",nonce,
                "code_challenge",challenge,"code_challenge_method","S256");
            if(NEW.equals(client))params+="&agent_name_hint=Rangebook";
            open.accept(Uri.parse(AUTH+"/api/accounts/authorize?"+params));
            response=listen(socket,address,state,client);
        }finally{pending=null;}
        if(response.isEmpty())throw invalid("Sign-in cancelled.");
        String[] issued=response.split(" ",2);
        JSONObject data=json(TOKEN,form("grant_type","authorization_code","client_id",issued[0],
            "code",issued[1],"code_verifier",verifier,"redirect_uri",redirect,"resource",API),null);
        JSONArray keys=json(AUTH+"/.well-known/jwks.json",null,null).getJSONArray("keys");
        JSONObject claims=verify(data.getString("id_token"),issued[0],nonce,keys,System.currentTimeMillis()/1000);
        if(!NEW.equals(client)&&!claims.getString("sub").equals(vault.getString("subject","")))throw invalid("Signed in to a different account. Choose another account to switch.");
        data.put("session",random()).put("client_id",issued[0]).put("sub",claims.getString("sub"))
            .put("email",claims.optString("email","Connected")).put("expires",System.currentTimeMillis()/1000+data.getLong("expires_in"));
        save(data);
        if(!authorized)throw invalid("Signed in without plan access. Enable ChatGPT plan usage, then reconnect.");
        models();
    }
    private String token()throws Exception{
        if(!authorized)throw invalid("Connect a ChatGPT plan in Coach.");
        if(record.optLong("expires")<=System.currentTimeMillis()/1000+90){
            if(!record.has("refresh_token"))throw invalid("Sign in again in Coach.");
            JSONObject fresh=json(TOKEN,form("grant_type","refresh_token","refresh_token",record.getString("refresh_token"),
                "client_id",record.getString("client_id"),"resource",API),null);
            JSONObject next=new JSONObject(record.toString());
            next.put("access_token",fresh.getString("access_token"));
            for(String k:new String[]{"refresh_token","scope","id_token"})if(fresh.has(k))next.put(k,fresh.getString(k));
            next.put("expires",System.currentTimeMillis()/1000+fresh.getLong("expires_in"));
            save(next);
            if(!authorized)throw invalid("Plan access has changed. Sign in again.");
        }
        return record.getString("access_token");
    }
    String[] models()throws Exception{
        JSONArray rows=json(API+"/models",null,token()).getJSONArray("models");
        ArrayList<String> ids=new ArrayList<>();
        for(int i=0;i<rows.length();i++){
            JSONObject item=rows.getJSONObject(i);
            if(!"list".equals(item.optString("visibility")))continue;
            JSONArray modes=item.optJSONArray("input_modalities");
            if(modes!=null&&!modes.toString().contains("\"image\""))continue;
            ids.add(item.getString("slug"));
        }
        if(ids.isEmpty())throw invalid("No compatible models for this plan. Check ChatGPT settings.");
        if(!ids.contains(model))select(ids.contains("gpt-6.2-sol")?"gpt-6.2-sol":ids.get(0));
        return ids.toArray(new String[0]);
    }
    void select(String value)throws Exception{save(new JSONObject(record.toString()).put("model",value));}
    void logout()throws Exception{
        boolean revoked=!record.has("refresh_token");
        try{
            if(!revoked){
                String endpoint=json(AUTH+"/.well-known/openid-configuration",null,null).getString("revocation_endpoint");
                if(!endpoint.equals(AUTH+"/api/accounts/oauth/revoke"))throw new IOException();
                HttpsURLConnection c=request(endpoint,"application/x-www-form-urlencoded",
                    form("client_id",record.getString("client_id"),"token_type_hint","refresh_token","token",record.getString("refresh_token")),null);
                c.disconnect();revoked=true;
            }
        }catch(Exception ignored){}
        finally{
            if(!vault.edit().remove("credentials").commit())throw invalid("Couldn’t clear sign-in data. Retry.");
            record=new JSONObject();broken=false;status();
        }
        if(!revoked)throw invalid("Signed out here. Remote revocation unconfirmed. Disconnect Rangebook in ChatGPT settings.");
    }
    static String readReview(BufferedReader reader)throws Exception{
        StringBuilder text=new StringBuilder();
        String line;
        while((line=reader.readLine())!=null){
            if(!line.startsWith("data:"))continue;
            String payload=line.substring(5).trim();
            if(payload.equals("[DONE]"))break;
            JSONObject event=new JSONObject(payload);
            String type=event.getString("type");
            if(type.equals("response.output_text.delta"))text.append(event.getString("delta"));
            if(type.equals("response.completed")&&!text.toString().trim().isEmpty())return text.toString().trim();
            if(type.equals("response.failed")||type.equals("response.incomplete")||type.equals("error")||text.length()>12000)break;
        }
        throw invalid("ChatGPT didn’t return a complete review. Check usage before retrying.");
    }
    String infer(String bound,String selected,JSONObject payload)throws Exception{
        if(!ready()||!session.equals(bound)||!model.equals(selected))throw invalid("Account or model changed. Preview again.");
        HttpsURLConnection c=request(API+"/responses","application/json",payload.toString(),token());
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){
            return readReview(reader);
        }finally{c.disconnect();}
    }
}
