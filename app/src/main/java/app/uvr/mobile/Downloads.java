package app.uvr.mobile;

import android.content.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import static app.uvr.mobile.Catalog.Asset;

/** Shared, resumable, hash-checked transport. Partial bytes stay in private storage. */
final class Downloads {
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    static volatile int active=-1,revision;
    static volatile String status="";
    static volatile boolean paused;
    static volatile boolean succeeded;
    static void pause(){
        paused=true;FastDownload.cancel();

    }
    static final String[] PROXIES={"https://gh-proxy.com/","https://ghproxy.net/"};
    static HttpURLConnection open(String address,long from,boolean metadata)throws IOException{
        return open(address,from,metadata,-1);
    }
    static HttpURLConnection open(String address,long from,boolean metadata,long last)throws IOException{
        URL u=new URL(address);
        for(int i=0;i<6;i++){
            String host=u.getHost().toLowerCase(Locale.ROOT);
            if(!"https".equals(u.getProtocol()) || !(host.equals("github.com")||
                    host.equals("api.github.com")||host.endsWith(".githubusercontent.com")||
                    host.equals("gh-proxy.com")||host.equals("ghproxy.net")||host.equals("cdn.jsdelivr.net")||
                    host.equals("fastly.jsdelivr.net")||host.equals("gcore.jsdelivr.net")))
                throw new IOException("下载地址不受信任");
            HttpURLConnection h=(HttpURLConnection)u.openConnection();
            h.setConnectTimeout(metadata?3800:9000); h.setReadTimeout(metadata?5000:18000);
            h.setUseCaches(false);
            h.setRequestProperty("User-Agent","UVR-Android/"+Updates.VERSION);
            h.setRequestProperty("Accept-Encoding","identity");
            if(from>0||last>=0)h.setRequestProperty("Range","bytes="+from+"-"+(last<0?"":Long.toString(last)));
            h.setInstanceFollowRedirects(false);
            int code;
            try{code=h.getResponseCode();}catch(IOException e){h.disconnect();throw e;}
            if(code==200||code==206) return h;
            String target=h.getHeaderField("Location");h.disconnect();
            if(code<300||code>=400||target==null) throw new IOException("GitHub 请求失败 ("+code+")");
            u=new URL(u,target);
        }
        throw new IOException("下载跳转次数过多");
    }
    static String json(String url,int limit)throws IOException{
        HttpURLConnection h=open(url,0,true);
        try(InputStream in=h.getInputStream();ByteArrayOutputStream b=new ByteArrayOutputStream()){
            byte[] block=new byte[8192];int n;
            while((n=in.read(block))!=-1){
                if(b.size()+n>limit)throw new IOException("响应过大");
                b.write(block,0,n);
            }
            return b.toString("UTF-8");
        } finally{h.disconnect();}
    }
    static void verify(Asset a,File f)throws IOException{
        if(f.length()!=a.size)throw new IOException("文件大小不符，请重新下载");
        try(InputStream in=new FileInputStream(f)){
            MessageDigest md=MessageDigest.getInstance("SHA-256"); byte[] b=new byte[128*1024];int n;
            while((n=in.read(b))!=-1)md.update(b,0,n);
            StringBuilder hex=new StringBuilder();
            for(byte x:md.digest())hex.append(String.format(Locale.ROOT,"%02x",x&255));
            if(!a.hash.equalsIgnoreCase(hex.toString()))throw new IOException("文件校验失败，请重新下载");
        } catch(NoSuchAlgorithmException e){throw new IOException("缺少校验支持",e);}
    }
    static long prune(Context c,Asset next,boolean all){
        long released=0;
        synchronized(Downloads.class){
            if(active>=0)return 0;
            File[] list=c.getFilesDir().listFiles();
            if(list!=null)for(File f:list){
                String n=f.getName();
                if(!n.startsWith("UVR-Android-"))continue;
                if(!all&&next!=null&&(n.startsWith(next.name)||n.startsWith(next.name.replace("-universal.apk","-delta.zip")))&&!n.endsWith(".merge"))continue;
                long sz=f.length();if(f.delete())released+=sz;
            }
        }
        return released;
    }
    static boolean start(Context context,Asset apk,Runnable done){
        return start(context,apk,done,false);
    }
    static synchronized boolean start(Context context,Asset apk,Runnable done,boolean full){
        if(active>=0||apk==null)return false;
        active=8;paused=false;succeeded=false;status="正在准备…";revision++;
        Context c=context.getApplicationContext();
        IO.execute(()->{
            try{
                Asset patch=full?null:Updates.patch(c,apk);
                Asset item=patch==null?apk:patch;
                if(!apk.exists(c)&&!item.exists(c)){
                    new FastDownload(c,item,patch==null?"安装包":"增量包").fetch(c);
                }
                if(paused)throw new IOException();
                if(!apk.exists(c)&&patch!=null){
                    File tmp=new File(c.getFilesDir(),apk.name+".merge");
                    status="正在验证增量数据";
                    try{
                        verify(patch,patch.file(c));
                        Delta.apply(new File(c.getApplicationInfo().sourceDir),Updates.VERSION,patch.file(c),tmp,apk.size,apk.hash,(n,total)->{
                            if(paused)throw new IOException("已暂停");
                            status="正在合成安装包 · "+n*100/total+"%";
                        });
                        if(!tmp.renameTo(apk.file(c)))throw new IOException("无法保存合成结果");
                        patch.file(c).delete();
                    }catch(Exception e){if(!paused)patch.file(c).delete();throw e;}
                    finally{tmp.delete();}
                }
                status="正在验证安装包签名";
                Updates.validate(c,apk);
                Updates.installRequested=true;
                Updates.notifyUpdate(c,"更新已下载，点按确认安装");
                succeeded=true;status="安装包已校验";
            }catch(Exception e){
                String msg=String.valueOf(e.getMessage());
                status=paused?"已暂停，可继续下载":msg.matches(".*[一-龥].*")?msg:"下载失败，请切换线路重试";
            }finally{active=-1;revision++;if(done!=null)done.run();}
        });
        return true;
    }
}
