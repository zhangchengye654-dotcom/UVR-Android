package app.uvr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.*;

/** Optional direct mirror. Neither the address nor the access token ships in this build. */
public final class PrivateLine {
    private static final String CHANNEL="uvr", PREFIX="UVR1-";
    private static final String CA="MIIBrzCCAVagAwIBAgIUTpaKZ5+rDW9wI/OSN7aUat+wEGUwCgYIKoZIzj0EAwIwJDEiMCAGA1UEAwwZU2hlbmd5dSBQcml2YXRlIFRlc3QgUm9vdDAeFw0yNjEyMzAwNzM3MjNaFw0zNjEyMjcwNzM3MjNaMCQxIjAgBgNVBAMMGVNoZW5neXUgUHJpdmF0ZSBUZXN0IFJvb3QwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAARHMdhXW/ChAKBUQnoty5zqE1B6ASVubjs4d+GqedXNLIX+id1NqSbnnXBSPzr44HeSgkQyqldUg8x0bopbnzk9o2YwZDAdBgNVHQ4EFgQUL//rr89nNK0mPu9ym8ZPL1WgcugwHwYDVR0jBBgwFoAUL//rr89nNK0mPu9ym8ZPL1WgcugwEgYDVR0TAQH/BAgwBgEB/wIBADAOBgNVHQ8BAf8EBAMCAQYwCgYIKoZIzj0EAwIDRwAwRAIgSNhIyBe2/lu+b1iYESfIbdm0aRoMrCb4ieBYtKc7d6QCIBIO6Kn5pUZ3L1jhvWiTbdgA7Ag8omSRWQ7ju5FbYahu";
    private static final String CHECK="FpjxWA+p+YlKtlTvKeUKs8jnEFBQUbAtDqQ1Ig83JpY=";
    private static final String ALIAS="app.download.mirror.v1";
    private static volatile PrivateLine cached;
    private static volatile boolean loaded;
    private final String origin, access;
    private final SSLSocketFactory sockets;

    private PrivateLine(byte[] data)throws Exception {
        byte[] check=MessageDigest.getInstance("SHA-256").digest(data);
        if(data.length!=36||!MessageDigest.isEqual(check,Base64.getDecoder().decode(CHECK)))
            throw new IOException();
        origin="https://"+InetAddress.getByAddress(Arrays.copyOf(data,4)).getHostAddress();
        StringBuilder token=new StringBuilder();
        for(int i=4;i<data.length;i++)token.append(String.format(Locale.ROOT,"%02X",data[i]&255));
        access=token.toString();
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null,null);
        trust.setCertificateEntry("mirror",CertificateFactory.getInstance("X.509").generateCertificate(
            new ByteArrayInputStream(Base64.getDecoder().decode(CA))));
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,tm.getTrustManagers(),null);
        sockets=ctx.getSocketFactory();
    }
    private static SecretKey key(boolean create)throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k=(SecretKey)ks.getKey(ALIAS,null);
        if(k!=null||!create)return k;
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("private-line",0);}
    public static synchronized PrivateLine get(Context c){
        if(loaded)return cached;
        try{
            String rec=prefs(c).getString("profile","");
            if(!rec.isEmpty()){
                byte[] bytes=Base64.getDecoder().decode(rec);
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,bytes,0,12));
                cached=new PrivateLine(cipher.doFinal(bytes,12,bytes.length-12));
            }
            loaded=true;
        }catch(Exception ignored){return null;}
        return cached;
    }
    private static synchronized void activate(Context c,String raw)throws Exception{
        String code=raw.replaceAll("\\s+","");
        if(!code.startsWith(PREFIX)||code.length()!=PREFIX.length()+48)throw new IOException();
        byte[] value=Base64.getUrlDecoder().decode(code.substring(PREFIX.length()));
        PrivateLine profile=new PrivateLine(value);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        out.write(cipher.getIV());out.write(cipher.doFinal(value));
        if(!prefs(c).edit().putString("profile",Base64.getEncoder().encodeToString(out.toByteArray())).commit())
            throw new IOException();
        cached=profile;loaded=true;
    }
    private static synchronized void clear(Context c){
        prefs(c).edit().clear().apply();cached=null;loaded=true;
        try{
            KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);ks.deleteEntry(ALIAS);
        }catch(Exception ignored){}
    }
    public static void edit(Activity a,Runnable refresh,boolean locked){
        if(get(a)!=null){
            if(locked){
                Toast.makeText(a,"云账户正在使用这条专线，请保留激活信息。",Toast.LENGTH_LONG).show();return;
            }
            new AlertDialog.Builder(a).setTitle("停用专线？").setMessage("将清除本机的激活信息，已安装的模型会保留。以后可再次输入激活码。")
                .setNegativeButton("取消",null).setPositiveButton("停用",(d,k)->{clear(a);refresh.run();}).show();return;
        }
        EditText field=new EditText(a);
        field.setSingleLine(true);field.setHint("粘贴 "+PREFIX+" 开头的激活码");
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setSaveEnabled(false);
        int pad=(int)(22*a.getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box=new android.widget.FrameLayout(a);
        box.setPadding(pad,pad/2,pad,0);box.addView(field);
        AlertDialog dlg=new AlertDialog.Builder(a).setTitle("启用专线")
            .setMessage("仅供获邀设备使用。激活码在本机验证，普通下载和软件更新无需激活。")
            .setView(box).setNegativeButton("取消",null)
            .setPositiveButton("启用",null).create();
        dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dlg.show();
        dlg.getButton(-1).setOnClickListener(v->{
            try{activate(a,field.getText().toString());}
            catch(Exception e){field.setError("激活失败，请核对应用和完整激活码");return;}
            field.setText("");dlg.dismiss();refresh.run();
            Toast.makeText(a,"专线已启用，自动线路将优先使用专线",Toast.LENGTH_LONG).show();
        });
    }
    private HttpsURLConnection connect(String path)throws IOException{
        HttpsURLConnection h=(HttpsURLConnection)new URL(origin+path).openConnection();
        h.setSSLSocketFactory(sockets);h.setInstanceFollowRedirects(false);
        h.setConnectTimeout(4500);h.setReadTimeout(9000);h.setUseCaches(false);
        h.setRequestProperty("X-SY-Access",access);h.setRequestProperty("Accept-Encoding","identity");
        return h;
    }
    // Only fixed, verified app assets ever use the authenticated connection.
    HttpURLConnection asset(String file,long from,long last)throws IOException{
        if(file.contains("..")||!file.matches("models/[a-zA-Z0-9._-]+|github/releases/v[0-9.]+/[a-zA-Z0-9._-]+|github/update[.]json"))
            throw new IOException("无效的专线文件");
        HttpsURLConnection h=connect("/"+CHANNEL+"/"+file);
        if(from>=0)h.setRequestProperty("Range","bytes="+from+"-"+last);
        try{
            int status=h.getResponseCode();
            if(status==200||status==206)return h;
            throw new IOException("专线暂时不可用");
        }catch(IOException e){h.disconnect();throw e;}
    }
    static String feed(Context c)throws IOException{
        PrivateLine line=get(c);if(line==null)throw new IOException();
        HttpURLConnection h=line.asset("github/update.json",-1,-1);
        try(InputStream in=h.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[4096];int n;
            while((n=in.read(b))!=-1){
                if(out.size()+n>65536)throw new IOException();out.write(b,0,n);
            }
            return out.toString("UTF-8");
        }finally{h.disconnect();}
    }
}
