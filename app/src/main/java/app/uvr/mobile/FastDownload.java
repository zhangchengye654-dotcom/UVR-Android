package app.uvr.mobile;

import android.content.*;
import android.net.ConnectivityManager;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static app.uvr.mobile.Catalog.*;
import static app.uvr.mobile.Downloads.*;

/** Public, digest-pinned data only. Credentials never travel through a mirror. */
final class FastDownload {
    static final long OFFLINE_SIZE=537715905L;
    static final ExecutorService PROBES=Executors.newFixedThreadPool(3);
    static final Set<HttpURLConnection> sockets=ConcurrentHashMap.newKeySet();
    static void cancel(){
        HttpURLConnection[] live=sockets.toArray(new HttpURLConnection[0]);
        if(live.length>0)new Thread(()->{for(HttpURLConnection h:live)h.disconnect();}).start();
    }
    final Asset asset;
    final File tmp;
    final String label;
    final int[] routes;
    final int limit;
    final Set<Integer> whole=ConcurrentHashMap.newKeySet();
    FastDownload(Context c,Asset a,String label){
        asset=a;tmp=a.part(c);this.label=label;
        SharedPreferences p=TrackPair.prefs(c);
        boolean model=a.offset>=0;
        int mode=p.getInt(model?"modelRoute":"route",0);
        routes=model&&mode>0&&mode<=3?new int[]{mode}:!model&&mode==1?new int[]{1,2}:
                !model&&mode==2?new int[]{3}:new int[]{1,2,3};
        int value=p.getInt("workers",0);
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        limit=value>0?value:cm==null||cm.isActiveNetworkMetered()?2:4;
    }
    static String line(int id){return id==3?"GitHub":"备用 "+id;}
    String url(int id){return (id==3?"":PROXIES[id-1])+asset.url;}
    InputStream range(int id,long first,long last,boolean probe)throws IOException{
        long offset=Math.max(0,asset.offset);
        long total=asset.offset<0?asset.size:OFFLINE_SIZE;
        if(paused)throw new InterruptedIOException();
        HttpURLConnection h=open(url(id),offset+first,probe,offset+last);
        if(!probe)sockets.add(h);
        try{
            if(paused)throw new InterruptedIOException();
            String expected="bytes "+(offset+first)+"-"+(offset+last)+"/"+total;
            if(h.getResponseCode()==200&&asset.offset<0&&(h.getContentLengthLong()==asset.size||h.getContentLengthLong()==-1))whole.add(id);
            if(h.getResponseCode()!=206||!expected.equals(h.getHeaderField("Content-Range"))||
                    h.getContentLengthLong()>=0&&h.getContentLengthLong()!=last-first+1)
                throw new IOException("线路不支持指定范围");
            return new FilterInputStream(h.getInputStream()){
                public void close()throws IOException{
                    try{super.close();}finally{sockets.remove(h);h.disconnect();}
                }
            };
        }catch(IOException|RuntimeException e){sockets.remove(h);h.disconnect();throw e;}
    }
    void probe(){
        if(routes.length==1)return;
        status="正在测速 · 选择下载线路";
        CompletionService<Integer> queue=new ExecutorCompletionService<>(PROBES);
        for(int id:routes)queue.submit(()->{
            int len=(int)Math.min(65536,asset.size);
            try(DataInputStream in=new DataInputStream(range(id,0,len-1,true))){
                in.readFully(new byte[len]);return id;
            }
        });
        long end=System.nanoTime()+5500000000L;
        int waiting=routes.length;
        while(waiting>0&&!paused&&System.nanoTime()<end)try{
            Future<Integer> f=queue.poll(150,TimeUnit.MILLISECONDS);
            if(f==null)continue;
            waiting--;int id=f.get();
            for(int i=0;i<routes.length;i++)if(routes[i]==id){routes[i]=routes[0];routes[0]=id;return;}
        }catch(ExecutionException ignored){}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
    }
    void fetch(Context c)throws IOException{
        probe();
        if(paused)throw new InterruptedIOException();
        RangeTransfer transfer=new RangeTransfer(tmp,asset.size,asset.hash,routes,()->paused,
                (id,from,to)->range(id,from,to,false),
                (id,n,done,speed)->status=label+" · "+done*100/asset.size+"% · "+line(id)+" · "+n+" 线程\n"+
                        mb(done)+" / "+mb(asset.size)+"    "+mb(speed)+"/s");
        try{transfer.start(limit);}
        catch(IOException e){
            if(paused||"可用空间不足".equals(e.getMessage()))throw e;
            // Only a complete standalone release file may fall back to a normal HTTP 200.
            if(asset.offset<0&&!whole.isEmpty()&&transfer.count.get()==0){
                for(int id:routes)if(whole.contains(id)&&!paused){
                    if(tmp.exists()&&!tmp.delete())throw new IOException("无法清理未完成的下载");
                    RangeTransfer.map(tmp).delete();
                    try{Downloads.fetch(c,asset,url(id),line(id));return;}catch(IOException ignored){}
                }
            }
            throw new IOException(asset.offset<0?"下载中断，请切换线路续传":"下载中断，可切换线路续传或从 2.1.1 APK 导入",e);
        }
        status="正在校验 · "+label;
        try{verify(asset,tmp);}catch(IOException e){tmp.delete();RangeTransfer.map(tmp).delete();throw e;}
        if(asset.offset>=0&&!tmp.setReadOnly())throw new IOException("无法保护模型文件");
        if(!tmp.renameTo(asset.file(c)))throw new IOException("文件保存失败");
        RangeTransfer.map(tmp).delete();
    }
}
