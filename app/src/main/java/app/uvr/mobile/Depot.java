package app.uvr.mobile;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

final class Depot {
    interface BuiltIn {
        boolean busy();
        boolean readyToInstall();
        void pause();
        String status();
        void run(Context c,int id,boolean select)throws Exception;
        void go(Activity a,int tab);
    }
    static volatile BuiltIn builtIn;
    static volatile boolean paused;
    static volatile String running="",info="";
    static volatile int revision;
    static SharedPreferences db(Context c){return c.getSharedPreferences("transferQueue",0);}
    static synchronized JSONArray read(Context c){
        try{return new JSONArray(db(c).getString("list","[]"));}catch(Exception e){return new JSONArray();}
    }
    static void save(Context c,JSONArray a){db(c).edit().putString("list",a.toString()).commit();revision++;}
    static File temp(Context c,String key){return new File(c.getFilesDir(),"fetch-"+key+".bin");}
    static synchronized void change(Context c,String key,String state,String detail){
        JSONArray list=read(c);
        try{
            for(int i=0;i<list.length();i++){
                JSONObject item=list.getJSONObject(i);if(!key.equals(item.getString("key")))continue;
                if(state.equals("remove")){
                    if(key.equals(running))return;
                    File t=temp(c,key);t.delete();RangeTransfer.map(t).delete();list.remove(i);
                }else{
                    item.put("state",state).put("detail",detail);
                    if("done".equals(state))item.remove("url");
                }
                save(c,list);break;
            }
        }catch(Exception ignored){}
    }
    static String safe(String name){
        name=name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]","_").trim();
        if(name.isEmpty()||name.startsWith("."))name="下载文件"+name;
        return name.length()>80?name.substring(0,80):name;
    }
    static synchronized void add(Context c,String url,String name,String sha,int id,boolean use,boolean mirrored)throws Exception{
        if(id==0){
            URL link=new URL(url);
            if(!"https".equalsIgnoreCase(link.getProtocol())||link.getUserInfo()!=null||url.length()>8192||link.getHost().isEmpty())
                throw new IOException("请输入完整的 HTTPS 文件直链");
            if(!sha.isEmpty()&&!sha.matches("[A-Fa-f0-9]{64}"))throw new IOException("SHA-256 应为 64 位十六进制");
            if(name.trim().isEmpty())name=Uri.parse(url).getLastPathSegment();
        }
        JSONArray list=read(c);
        for(int i=0;i<list.length();i++){
            JSONObject old=list.getJSONObject(i);
            if(id!=0&&old.optInt("model")==id&&!old.optString("state").equals("done")){
                if(!running.equals(old.optString("key"))){
                    old.put("state","waiting").put("use",use);save(c,list);
                }
                return;
            }
        }
        if(list.length()>=120)throw new IOException("请先清理已完成的记录");
        list.put(new JSONObject().put("key",UUID.randomUUID().toString()).put("url",url)
            .put("name",safe(name==null?"":name)).put("hash",sha).put("state","waiting")
            .put("model",id).put("use",use).put("mirror",mirrored));
        save(c,list);
    }
    static void kick(Context c){try{c.startForegroundService(new Intent(c,TransferService.class));}catch(RuntimeException e){info="请在前台继续下载";revision++;}}
    static void pause(){paused=true;Pipe.abort();if(builtIn!=null&&builtIn.busy())builtIn.pause();}
    static synchronized JSONObject next(Context c){
        JSONArray list=read(c);
        for(int i=0;i<list.length();i++){
            JSONObject item=list.optJSONObject(i);
            if("waiting".equals(item.optString("state"))){
                paused=false;running=item.optString("key");info="准备下载";Meter.reset(c,item.optString("name"),0);
                change(c,running,"active","");return item;
            }
        }
        return null;
    }
    static void run(Context c,JSONObject item){
        try{
            int id=item.getInt("model");
            if(id!=0){
                if(builtIn==null)throw new IOException("请回到首页后继续");
                builtIn.run(c,id,item.optBoolean("use"));
                info=id<0?"安装包已校验":"模型已安装";
            }else{
                String link=item.getString("url");
                String sha=item.optString("hash");
                File file=temp(c,running);
                Pipe pipe=new Pipe(c,link,file,-1,sha,()->paused,t->info=t);
                boolean publicFile=item.optBoolean("mirror")&&link.matches("https://github\\.com/[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+/releases/download/[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+");
                pipe.custom(item.optString("name"),publicFile);
                pipe.guard();
                info="正在校验文件";
                if(!sha.isEmpty()&&!sha.equalsIgnoreCase(Pipe.checksum(file))){
                    file.delete();RangeTransfer.map(file).delete();throw new IOException("校验值不匹配，已丢弃");
                }
                String name=item.getString("name");
                ContentResolver resolver=c.getContentResolver();ContentValues v=new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME,name);v.put(MediaStore.Downloads.RELATIVE_PATH,"Download/UVR/");
                v.put(MediaStore.Downloads.MIME_TYPE,"application/octet-stream");v.put(MediaStore.Downloads.IS_PENDING,1);
                Uri dest=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
                if(dest==null)throw new IOException("无法创建下载文件");
                boolean ok=false;
                try{
                    info="正在保存到下载目录";
                    try(InputStream src=new FileInputStream(file);OutputStream out=resolver.openOutputStream(dest,"w")){
                        byte[] b=new byte[131072];int n;
                        while((n=src.read(b))!=-1){if(paused)throw new InterruptedIOException();out.write(b,0,n);}
                    }
                    v.clear();v.put(MediaStore.Downloads.IS_PENDING,0);
                    if(resolver.update(dest,v,null,null)!=1)throw new IOException("文件保存失败");
                    ok=true;
                }finally{if(!ok)resolver.delete(dest,null,null);}
                info="Download/UVR · "+Meter.mb(file.length())+(sha.isEmpty()?"":" · 已校验");
                file.delete();RangeTransfer.map(file).delete();
            }
            change(c,running,"done",info);
        }catch(Exception e){
            String msg=String.valueOf(e.getMessage());
            info=paused?"已暂停":msg.matches(".*[一-龥].*")?msg:"下载失败，检查网络或链接有效期";
            change(c,running,"paused",info);
        }finally{running="";revision++;}
    }
}
