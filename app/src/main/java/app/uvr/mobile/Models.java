package app.uvr.mobile;

import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import static app.uvr.mobile.Catalog.*;
import static app.uvr.mobile.Downloads.*;

/** Downloads use release assets. Offline bundle imports stay on the device. */
final class Models {
    static final String[] ROUTES={"自动测速","备用 1","备用 2","GitHub 直连"};
    static volatile int downloading;
    static final int DETAIL_PACK=9;
    // Two fixed, stored entries. Never use an archive-provided path on disk.
    // Stage separately so a failed import cannot damage a resumable download.
    private static void detailPack(Context c,Uri uri)throws IOException{
        if(uri==null)throw new IOException("请选择伴奏模型包");
        int[] ids={3,Options.GUIDE};
        long required=4194304;
        for(int id:ids)if(!ready(c,id))required+=MODELS[id].size;
        if(c.getFilesDir().getUsableSpace()<required)throw new IOException("空间不足，请预留 "+mb(required));
        byte[] buf=new byte[131072];
        try(InputStream stream=c.getContentResolver().openInputStream(uri)){
            if(stream==null)throw new IOException("无法读取模型包");
            try(ZipInputStream zip=new ZipInputStream(new BufferedInputStream(stream,buf.length))){
                for(int id:ids){
                    if(paused)throw new IOException();
                    Asset a=MODELS[id];
                    ZipEntry entry=zip.getNextEntry();
                    if(entry==null||!a.name.equals(entry.getName())||entry.getMethod()!=ZipEntry.STORED||
                            entry.getSize()!=a.size||entry.getCompressedSize()!=a.size)
                        throw new IOException("请选择完整的 UVR 伴奏模型包 ZIP，无需解压");
                    downloading=id;
                    File tmp=new File(c.getFilesDir(),a.name+".import");
                    try{
                        boolean installed=ready(c,id);
                        try(OutputStream out=installed?null:new FileOutputStream(tmp)){
                            long count=0;
                            while(count<a.size){
                                if(paused)throw new IOException();
                                int n=zip.read(buf,0,(int)Math.min(a.size-count,buf.length));
                                if(n<=0)throw new IOException("模型包不完整");
                                if(out!=null)out.write(buf,0,n);
                                count+=n;
                                status=(installed?"已安装 · 跳过 ":"本地导入 · ")+name(id)+" "+(100*count/a.size)+"%";
                            }
                        }
                        zip.closeEntry();
                        if(installed)continue;
                        status="正在校验 · "+name(id);
                        verify(a,tmp);
                        if(paused)throw new IOException();
                        if(!tmp.setReadOnly()||!tmp.renameTo(a.file(c)))throw new IOException("无法保存模型");
                        a.part(c).delete();RangeTransfer.map(a.part(c)).delete();
                    }finally{tmp.delete();}
                }
            }
        }
    }
    static void save(Context c,int id,InputStream stream,long from,String source)throws IOException{
        Asset a=MODELS[id];
        long now=SystemClock.elapsedRealtime(),begin=now,count=from;
        try(BufferedOutputStream out=new BufferedOutputStream(new FileOutputStream(a.part(c),from>0),131072)){
            byte[] block=new byte[131072];
            while(count<a.size&&!paused){
                int n=stream.read(block,0,(int)Math.min(block.length,a.size-count));
                if(n<0)throw new EOFException();
                out.write(block,0,n);count+=n;
                now=SystemClock.elapsedRealtime();
                status=name(id)+" · "+(100*count/a.size)+"% · "+source+"\n"+mb(count)+" / "+mb(a.size)+
                    "   "+mb((count-from)*1000/Math.max(100,now-begin))+"/s";
            }
        }
        if(paused)throw new IOException();
        finish(c,id);
    }
    static void finish(Context c,int id)throws IOException{
        Asset a=MODELS[id];File tmp=a.part(c);
        status="正在校验 · "+name(id);
        try{verify(a,tmp);}catch(IOException e){tmp.delete();throw e;}
        if(!tmp.setReadOnly()||!tmp.renameTo(a.file(c)))throw new IOException("无法保存模型");
    }
    static void download(Context c,int id,Uri local)throws IOException{
        Asset a=MODELS[id];File part=a.part(c);
        if(a.exists(c))return;
        if(local!=null){
            if(c.getFilesDir().getUsableSpace()<a.size-a.partial(c)+4194304)throw new IOException("可用空间不足");
            status="正在导入 "+name(id);
            try(ParcelFileDescriptor fd=c.getContentResolver().openFileDescriptor(local,"r")){
                if(fd==null)throw new IOException("文件不可用");
                long size=fd.getStatSize();
                if(size!=537715905L&&size!=a.size)throw new IOException("请选择 2.1.1 完整 APK 或对应模型原文件");
                try(FileInputStream in=new FileInputStream(fd.getFileDescriptor())){
                    if(size!=a.size)in.getChannel().position(a.offset);
                    if(part.exists()&&!part.delete())throw new IOException("临时文件无法重置");
                    RangeTransfer.map(part).delete();
                    save(c,id,in,0,"本机");
                }
            }
            return;
        }
        new FastDownload(c,a,name(id)).fetch(c);
    }
    static void select(Context c,int id){
        SharedPreferences.Editor e=TrackPair.prefs(c).edit().remove("presetName");
        if(id==5)e.putInt("output",3);
        else if(id==8)e.putBoolean("dereverb",true);
        else {
            e.putInt("model",id);
            if(!Options.canGuide(id)&&TrackPair.prefs(c).getInt("detail",0)==2)e.putInt("detail",1);
        }
        e.apply();
    }
    static boolean start(Context context,int id,Uri local,boolean use){
        Context c=context.getApplicationContext();
        synchronized(Downloads.class){
            if(active>=0)return false;
            succeeded=false;active=10+id;downloading=id;paused=false;status="准备模型…";revision++;
        }
        IO.execute(()->{
            try{
                if(id==DETAIL_PACK){
                    detailPack(c,local);
                    status="保真模型就绪 · 请在首页选择伴奏保真或精细融合";
                }else if(id==0){
                    for(int k:new int[]{2,6,7,3,5,8,1,4}){
                        if(k==4&&!npu()||Control.hidden(c,k))continue;
                        if(paused)throw new IOException();downloading=k;download(c,k,local);
                    }
                    status="可用模型已全部安装";
                }else{
                    download(c,id,local);
                    if(use)select(c,id);
                    status=name(id)+(use?" 已启用":" 已安装");
                }
                succeeded=true;
            }catch(Exception e){
                String m=String.valueOf(e.getMessage());
                status=paused?(id==DETAIL_PACK?"已取消导入，可重新选择模型包":"已暂停，点模型可继续"):m.matches(".*[一-龥].*")?m:"模型准备失败，请重试";
            }finally{downloading=0;active=-1;revision++;}
        });
        return true;
    }
}
