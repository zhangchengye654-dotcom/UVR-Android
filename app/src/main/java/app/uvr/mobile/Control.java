package app.uvr.mobile;

import android.content.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.*;

/** Configuration is limited to presentation and public resource preferences. */
public final class Control {
    public static byte[] payload(String b64){return ("uvr-config-v1\n"+b64).getBytes(StandardCharsets.UTF_8);}
    public static JSONObject verify(JSONObject signed)throws Exception{
        String b64=signed.getString("body64");
        if(b64.length()>5200||!NoticeCodec.verify(payload(b64),Base64.getDecoder().decode(signed.getString("signature"))))
            throw new IOException("配置签名无效");
        JSONObject cfg=new JSONObject(new String(Base64.getDecoder().decode(b64),StandardCharsets.UTF_8));
        if(cfg.getLong("issued")>System.currentTimeMillis()+600000||cfg.getLong("issued")<1||
                cfg.optString("banner").length()>100||cfg.optString("releaseNote").length()>240||
                cfg.optInt("model")<0||cfg.optInt("model")>8||cfg.optInt("accent")<0||cfg.optInt("accent")>4||
                cfg.optString("routes").length()>600||cfg.optString("routes").split("\n").length>3)
            throw new IOException("配置超出范围");
        for(String line:cfg.optString("routes").split("\n"))if(!line.isEmpty())Routes.prefix(line);
        return cfg;
    }
    public static JSONObject get(Context c){
        try{return new JSONObject(Routes.prefs(c).getString("control","{}"));}catch(Exception e){return new JSONObject();}
    }
    public static boolean hidden(Context c,int id){return id>0&&(get(c).optInt("hidden")&(1<<id))!=0;}
    static void store(SharedPreferences p,SharedPreferences.Editor edit,JSONObject data){
        if(data!=null&&data.optLong("issued")>p.getLong("configTime",0)){
            edit.putString("control",data.toString()).putLong("configTime",data.optLong("issued"))
                .putString("remoteRoutes",data.optString("routes"));
        }
    }
}
