package com.rangebook.camera;

import android.content.*;
import android.net.Uri;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static com.rangebook.camera.LocalDrills.obj;

/** All HTTPS in the throwaway QA process terminates here. No online account or traffic. */
final class TestPlan extends URLStreamHandler {
    private final KeyPair pair;
    private Uri authorize;
    private final AtomicInteger inferences=new AtomicInteger();
    private boolean refreshed,revoked;
    private static final String client="oaiapp_qa_only";
    private static void check(boolean value){if(!value)throw new AssertionError("Plan contract");}
    TestPlan()throws Exception{
        KeyPairGenerator factory=KeyPairGenerator.getInstance("RSA");
        factory.initialize(2048);pair=factory.generateKeyPair();
        URL.setURLStreamHandlerFactory(protocol->"https".equals(protocol)?this:null);
    }
    private static String encode(byte[] data){return Base64.encodeToString(data,Base64.NO_PADDING|Base64.NO_WRAP|Base64.URL_SAFE);}
    private String signedToken()throws Exception{
        String header=encode(obj("alg","RS256","kid","fixture").toString().getBytes("UTF-8"));
        String data=header+"."+encode(obj("iss","https://auth.openai.com","aud",client,"nonce",authorize.getQueryParameter("nonce"),
            "exp",System.currentTimeMillis()/1000+150,"email","fixture@example.invalid","sub","example").toString().getBytes("UTF-8"));
        Signature signature=Signature.getInstance("SHA256withRSA");
        signature.initSign(pair.getPrivate());
        signature.update(data.getBytes("US-ASCII"));
        return data+"."+encode(signature.sign());
    }
    private String answer(URL url,String body,String authorization)throws Exception{
        if(url.getHost().equals("auth.openai.com")){
            switch(url.getPath()){
                case "/.well-known/openid-configuration":return obj("revocation_endpoint","https://auth.openai.com/api/accounts/oauth/revoke").toString();
                case "/.well-known/jwks.json":
                    RSAPublicKey pub=(RSAPublicKey)pair.getPublic();
                    return obj("keys",new JSONArray().put(obj("kty","RSA","kid","fixture",
                        "e",encode(pub.getPublicExponent().toByteArray()),"n",encode(pub.getModulus().toByteArray())))).toString();
                case "/api/accounts/oauth/token":{
                    Uri params=Uri.parse("https://example.invalid/?"+body);
                    check(client.equals(params.getQueryParameter("client_id")));
                    if(params.getQueryParameter("grant_type").equals("refresh_token")){
                        check("test-session".equals(params.getQueryParameter("refresh_token")));
                        refreshed=true;
                        return obj("access_token","new","expires_in",3600,"refresh_token","rotated").toString();
                    }
                    check(authorize.getQueryParameter("redirect_uri").equals(params.getQueryParameter("redirect_uri")));
                    String challenge=encode(MessageDigest.getInstance("SHA-256").digest(params.getQueryParameter("code_verifier").getBytes("US-ASCII")));
                    check(challenge.equals(authorize.getQueryParameter("code_challenge")));
                    return obj("id_token",signedToken(),"scope",authorize.getQueryParameter("scope"),"access_token","first",
                        "expires_in",1,"refresh_token","test-session").toString();
                }
                case "/api/accounts/oauth/revoke":
                    revoked=body.contains("token=rotated");
                    return "";
            }
        }
        check(url.getHost().equals("api.openai.com")&&refreshed&&"Bearer new".equals(authorization));
        if(url.getPath().equals("/v1/models"))
            return obj("models",new JSONArray().put(obj("slug","qa-model","visibility","list","display_name","Mock review"))).toString();
        check(url.getPath().equals("/v1/responses"));
        JSONObject data=new JSONObject(body);
        check(!data.getBoolean("store")&&data.getBoolean("stream")&&body.contains("input_image")&&!body.contains("First"));
        inferences.incrementAndGet();
        return "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Fixture feedback\"}\n\ndata: {\"type\":\"response.completed\"}\n\n";
    }
    @Override protected URLConnection openConnection(URL url){
        return new HttpsURLConnection(url){
            final ByteArrayOutputStream out=new ByteArrayOutputStream();
            @Override public void disconnect(){}
            @Override public void connect(){}
            @Override public boolean usingProxy(){return false;}
            @Override public int getResponseCode()throws IOException{
                if(url.getPath().endsWith("/revoke"))getInputStream();
                return 200;
            }
            @Override public InputStream getInputStream()throws IOException{
                try{return new ByteArrayInputStream(answer(url,out.toString("UTF-8"),getRequestProperty("Authorization")).getBytes(StandardCharsets.UTF_8));}
                catch(Exception e){throw new IOException(e);}
            }
            @Override public OutputStream getOutputStream(){return out;}
            @Override public String getCipherSuite(){return "QA";}
            @Override public Certificate[] getLocalCertificates(){return null;}
            @Override public Certificate[] getServerCertificates(){return null;}
        };
    }
    private void browser(Uri uri){
        authorize=uri;
        Uri callback=Uri.parse(uri.getQueryParameter("redirect_uri"));
        check(callback.getHost().equals("127.0.0.1"));
        try(Socket socket=new Socket(callback.getHost(),callback.getPort())){
            String request="GET /auth/callback?state="+uri.getQueryParameter("state")+"&client_id="+client+
                "&code=fixture HTTP/1.1\r\nHost: "+callback.getAuthority()+"\r\n\r\n";
            socket.getOutputStream().write(request.getBytes("US-ASCII"));
        }catch(Exception e){throw new AssertionError(e);}
    }
    void run(Context c,PhoneLibrary lib,int owner,JSONObject preview)throws Exception{
        lib.account.login(this::browser,false);
        check(lib.account.ready()&&new PlanAccount(c).ready());
        JSONObject data=lib.request(owner,"coach",preview);
        check(inferences.get()==0);
        JSONObject confirm=obj("op","confirm","confirmed",true,"ticket",data.getString("ticket"));
        lib.request(owner,"coach",confirm);
        lib.account.worker.submit(()->{}).get();
        check(inferences.get()==1);
        check(lib.request(owner,"coach/history",null).getJSONArray("reviews").getJSONObject(0).getString("review").equals("Fixture feedback"));
        try{lib.request(owner,"coach",confirm);throw new AssertionError("Duplicate confirmation");}catch(PhoneLibrary.RejectedMessage expected){}
        check(inferences.get()==1);
        lib.account.logout();
        check(!new PlanAccount(c).ready()&&revoked);
    }
}
