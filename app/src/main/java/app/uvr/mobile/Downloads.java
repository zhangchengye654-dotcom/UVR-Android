package app.uvr.mobile;

import android.content.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import static app.uvr.mobile.Catalog.Asset;

/** Single, resumable, hash-checked transport. Partial bytes stay in private storage. */
final class Downloads {
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    static volatile int active=-1,revision;
    static volatile String status="";
    static volatile boolean paused;
    static volatile HttpURLConnection connection;
    static void pause(){
        paused=true;
        HttpURLConnection h=connection;
        if(h!=null)new Thread(h::disconnect).start();
    }
    static final String[] PROXIES={"https://gh-proxy.com/","https://ghproxy.net/"};
    static HttpURLConnection open(String address,long from,boolean metadata)throws IOException{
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
            if(from>0) h.setRequestProperty("Range","bytes="+from+"-");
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
    private static void fetch(Context c,Asset a,String address,String route)throws IOException{
        File tmp=a.part(c);
        long offset=tmp.length();
        if(offset>=a.size)offset=0;
        status="正在连接 · "+route;
        try{
            connection=open(address,offset,false);
            if(paused)throw new IOException();
            if(connection.getResponseCode()==200)offset=0;
            else if(!String.valueOf(connection.getHeaderField("Content-Range")).startsWith("bytes "+offset+"-"))
                throw new IOException("线路不支持续传");
            long length=connection.getContentLengthLong();
            if(length>0&&length!=a.size-offset)throw new IOException("线路返回的安装包大小不符");
            if(tmp.getParentFile().getUsableSpace()<a.size-offset+4194304)throw new IOException("可用空间不足");
            try(InputStream in=connection.getInputStream();
                OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp,offset>0))){
                byte[] b=new byte[131072];int n;long done=offset;
                while(!paused&&(n=in.read(b))!=-1){
                    if(done==0&&(n>=1&&b[0]!='P'||n>=2&&b[1]!='K'))throw new IOException("线路未返回安装包");
                    done+=n;if(done>a.size)throw new IOException("文件过大，已停止");
                    out.write(b,0,n);
                    status=route+" · "+done*100/a.size+"%  ·  "+done/1000000+" / "+(a.size+999999)/1000000+" MB";
                }
            }
        }finally{if(connection!=null)connection.disconnect();connection=null;}
        if(paused||tmp.length()<a.size)throw new IOException("连接已断开，可继续下载");
        status="正在校验安装包…";
        try{verify(a,tmp);}catch(IOException e){tmp.delete();throw e;}
        if(!tmp.renameTo(a.file(c)))throw new IOException("文件保存失败");
    }
    static synchronized boolean start(Context context,Asset apk,Runnable done){
        if(active>=0||apk==null)return false;
        active=8;paused=false;status="正在准备…";revision++;
        Context c=context.getApplicationContext();
        IO.execute(()->{
            try{
                if(!apk.exists(c)){
                    int mode=TrackPair.prefs(c).getInt("route",0);
                    int[] order=mode==1?new int[]{1,2}:mode==2?new int[]{0}:new int[]{0,1,2};
                    for(int i:order){
                        if(paused)break;
                        try{
                            fetch(c,apk,i==0?apk.url:PROXIES[i-1]+apk.url,i==0?"GitHub":"备用 "+i);
                            break;
                        }catch(IOException ex){
                            if("可用空间不足".equals(ex.getMessage()))throw ex;
                            if(i==order[order.length-1])throw new IOException("下载中断，请切换线路后继续");
                        }
                    }
                }
                if(paused)throw new IOException();
                Updates.validate(c,apk);
                Updates.installRequested=true;
                Updates.notifyUpdate(c,"更新已下载，点按确认安装");
                status="安装包已校验";
            }catch(Exception e){
                String msg=String.valueOf(e.getMessage());
                status=paused?"已暂停，可继续下载":msg.matches(".*[一-龥].*")?msg:"下载失败，请切换线路重试";
            }finally{active=-1;revision++;if(done!=null)done.run();}
        });
        return true;
    }
}
