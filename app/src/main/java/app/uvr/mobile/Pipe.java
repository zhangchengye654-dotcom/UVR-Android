package app.uvr.mobile;

import android.content.*;
import android.net.ConnectivityManager;
import android.os.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.json.*;

/** Independently verified ranges. The fallback offset is only used for pinned legacy assets. */
final class Pipe {
    static final Set<HttpURLConnection> live=ConcurrentHashMap.newKeySet();
    static void abort(){
        HttpURLConnection[] list=live.toArray(new HttpURLConnection[0]);
        new Thread(()->{for(HttpURLConnection h:list)h.disconnect();}).start();
    }
    final Context c;final String url,hash;final File tmp;
    final BooleanSupplier stopped;final Consumer<String> update;
    long size;String validator;
    long offset,container;
    int concurrency;
    // Discard redirect targets with this transfer. An expired target is resolved afresh.
    final ConcurrentHashMap<String,String> redirects=new ConcurrentHashMap<>();
    boolean ranked;
    List<String> lines;
    Pipe(Context c,String url,File tmp,long size,String hash,BooleanSupplier stopped,Consumer<String> update){
        this.c=c;this.url=url;this.tmp=tmp;this.size=size;this.hash=hash;this.stopped=stopped;this.update=update;
        int n=Routes.prefs(c).getInt("workers",0);
        concurrency=n>0?n:c.getSystemService(ConnectivityManager.class).isActiveNetworkMetered()?2:4;
        lines=Arrays.asList("");
    }
    static String hex(byte[] d){
        StringBuilder s=new StringBuilder();
        for(byte x:d)s.append(String.format(Locale.ROOT,"%02x",x&255));
        return s.toString();
    }
    static String checksum(File f)throws IOException{
        try(InputStream in=new FileInputStream(f)){
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            byte[] block=new byte[131072];int n;while((n=in.read(block))!=-1)md.update(block,0,n);
            return hex(md.digest());
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    void guard()throws IOException{
        if(stopped.getAsBoolean())throw new InterruptedIOException();
        if(Routes.prefs(c).getBoolean("onlyWifi",false)&&!Routes.wifi(c))throw new IOException("仅 Wi-Fi 已开启，请连接后继续");
    }
    String fingerprint()throws IOException{
        if(!hash.isEmpty())return hash;
        try{return hex(MessageDigest.getInstance("SHA-256").digest((url+"\n"+validator).getBytes("UTF-8")));}
        catch(Exception e){throw new IOException(e);}
    }
    void custom(String name,boolean publicAsset)throws IOException{
        Meter.reset(c,name,0);guard();
        if(publicAsset){
            update.accept("连接可用线路…");
            lines=Routes.rank(c,Routes.publicLines(c),url,-1,false);ranked=true;
        }
        IOException error=null;
        for(String line:lines){
            guard();
            HttpURLConnection h=null;
            try{
                h=Routes.open(line+url,0,0,false,null);
                String range=h.getHeaderField("Content-Range");
                if(h.getResponseCode()==206&&range!=null&&range.matches("bytes 0-0/[0-9]{1,12}"))size=Long.parseLong(range.substring(10));
                else if(h.getResponseCode()==200)size=h.getContentLengthLong();
                else throw new IOException("服务器未返回有效文件长度");
                String etag=h.getHeaderField("ETag");
                validator=etag!=null&&etag.startsWith("\"")?etag:h.getHeaderField("Last-Modified");
                if(!hash.isEmpty())validator=null;
                Meter.total=size;
                if(h.getResponseCode()==200||size<=0||(validator==null&&hash.isEmpty())){
                    h.disconnect();h=null;
                    sequential(line);return;
                }
                error=null;break;
            }catch(IOException e){error=e;}
            finally{if(h!=null)h.disconnect();}
        }
        if(error!=null)throw error;
        transfer(null);
    }
    InputStream open(int index,long first,long last)throws IOException{
        guard();
        String original=lines.get(index)+url,target=redirects.get(original);
        HttpURLConnection connection;
        try{connection=Routes.open(target==null?original:target,offset+first,offset+last,false,validator);}
        catch(IOException expired){
            if(target==null)throw expired;
            redirects.remove(original,target);guard();
            connection=Routes.open(original,offset+first,offset+last,false,validator);
        }
        final HttpURLConnection h=connection;
        live.add(h);
        try{
            String exact="bytes "+(first+offset)+"-"+(last+offset)+"/"+(container==0?size:container);
            if(h.getResponseCode()!=206||!exact.equals(h.getHeaderField("Content-Range"))||
                    h.getContentLengthLong()>=0&&h.getContentLengthLong()!=last-first+1)
                throw new IOException("线路不支持精确分段");
            if(!hash.isEmpty()&&!original.equals(h.getURL().toExternalForm()))redirects.put(original,h.getURL().toExternalForm());
            return new FilterInputStream(h.getInputStream()){
                public int read(byte[] b,int off,int n)throws IOException{
                    int r=super.read(b,off,n);if(r>0)Meter.throttle(r,stopped);return r;
                }
                public void close()throws IOException{try{super.close();}finally{live.remove(h);h.disconnect();}}
            };
        }catch(IOException e){redirects.remove(original);live.remove(h);h.disconnect();throw e;}
    }
    void progress(int i,int n,long done,long speed){
        Meter.report(lines.size()==1&&lines.get(i).isEmpty()&&!url.startsWith(Routes.ROOT)?"直连":Routes.label(lines.get(i)),n,done,speed);
        update.accept(Meter.message);
    }
    void transfer(JSONArray blocks)throws IOException{
        guard();
        if(container==0&&lines.size()>1&&!ranked){
            update.accept("比较候选线路…");lines=Routes.rank(c,lines,url,size,false);
        }
        int[] ids=new int[lines.size()];for(int i=0;i<ids.length;i++)ids[i]=i;
        for(int pass=0;pass<3;pass++){
            guard();
            RangeTransfer t=new RangeTransfer(tmp,size,fingerprint(),ids,stopped,this::open,this::progress);
            try{t.start(concurrency);}
            catch(IOException e){
                guard();
                if(container>0||"可用空间不足".equals(e.getMessage())||t.count.get()>0&&validator==null)throw e;
                for(String line:lines){
                    try{sequential(line);return;}catch(IOException ignored){guard();}
                }
                throw e;
            }
            if(blocks==null||repair(t,blocks))return;
            Collections.rotate(lines,-1);update.accept("检测到损坏分块，仅重新下载受影响的部分");
        }
        throw new IOException("分块校验未通过，请更换下载线路");
    }
    boolean repair(RangeTransfer transfer,JSONArray digests)throws IOException{
        if(transfer.saved.length!=digests.length())return true;
        File map=RangeTransfer.map(tmp);
        if(!map.isFile())return true;
        try(RandomAccessFile meta=new RandomAccessFile(map,"rw");FileInputStream in=new FileInputStream(tmp)){
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            meta.readUTF();long at=meta.getFilePointer();boolean ok=true;byte[] buf=new byte[65536];
            for(int i=0;i<digests.length();i++){
                guard();
                int left=transfer.length(i);
                while(left>0){int n=in.read(buf,0,Math.min(left,buf.length));if(n<0)throw new EOFException();md.update(buf,0,n);left-=n;}
                if(!hex(md.digest()).equals(digests.optString(i))){meta.seek(at+4L*i);meta.writeInt(0);ok=false;}
            }
            return ok;
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    void sequential(String line)throws IOException{
        guard();
        if(container!=0)throw new IOException("旧模型库只允许分段读取");
        HttpURLConnection h=Routes.open(line+url,-1,-1,false,null);
        live.add(h);
        try{
            if(h.getResponseCode()!=200||size>0&&h.getContentLengthLong()>0&&size!=h.getContentLengthLong())throw new IOException("文件长度不匹配");
            if(size>tmp.getParentFile().getUsableSpace()+tmp.length()-4194304)throw new IOException("可用空间不足");
            RangeTransfer.map(tmp).delete();
            long now=SystemClock.elapsedRealtime(),done=0;
            try(InputStream in=h.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                byte[] buf=new byte[65536];int n;long tick=0;
                while((n=in.read(buf))!=-1){
                    Meter.throttle(n,stopped);done+=n;
                    if(size>0&&done>size)throw new IOException("响应超出预期");
                    if(done-tick>=262144||tick==0){
                        if(tmp.getParentFile().getUsableSpace()<4194304)throw new IOException("可用空间不足");
                        tick=done;progress(lines.indexOf(line),1,done,done*1000/Math.max(100,SystemClock.elapsedRealtime()-now));
                    }
                    out.write(buf,0,n);
                }
                if(size>0&&size!=done||done==0)throw new IOException("文件接收不完整");
            }
        }finally{live.remove(h);h.disconnect();}
    }
}
