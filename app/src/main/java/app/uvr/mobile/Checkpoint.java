package app.uvr.mobile;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.nio.*;
import java.util.*;

/** Only decoded input and primary output prefixes survive an interrupted long job. */
final class Checkpoint {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("restart",0);}
    static File file(Context c,String n){return new File(c.getFilesDir(),"checkpoint-"+n);}
    static boolean exists(Context c){return prefs(c).contains("name")&&file(c,"source").isFile();}
    static void clear(Context c){
        prefs(c).edit().clear().commit();
        for(String n:new String[]{"source","voice","music"})file(c,n).delete();
    }
    static void record(Context c,SeparationService.Session job,Decoder.Info i){
        prefs(c).edit().putString("name",job.name).putString("signature",job.opt.signature())
            .putInt("rate",i.rate).putInt("channels",i.channels).putLong("size",file(c,"source").length()).putLong("at",0).commit();
    }
    static String summary(Context c){
        SharedPreferences p=prefs(c);return p.getString("name","")+" · 已保留约 "+p.getLong("at",0)/44100+" 秒";
    }
    static Decoder.Info load(Context c,SeparationService.Session s)throws IOException{
        SharedPreferences p=prefs(c);
        if(!exists(c)||p.getLong("size",0)!=file(c,"source").length())throw new IOException("临时文件不完整，请重新选择原音频");
        if(!s.opt.signature().equals(p.getString("signature","")))p.edit().putLong("at",0).putString("signature",s.opt.signature()).commit();
        return new Decoder.Info(p.getInt("rate",44100),p.getInt("channels",2));
    }
    static long start(Context c,File a,File b){
        long n=prefs(c).getLong("at",0);
        if(n<0||a!=null&&a.length()<44+n*4||b!=null&&b.length()<44+n*4)return 0;
        return n;
    }
    static void patch(File raw,File section,int start,long duration)throws IOException{
        try(RandomAccessFile dst=new RandomAccessFile(raw,"rw");RandomAccessFile in=new RandomAccessFile(section,"r")){
            long at=start*44100L*4;
            long n=Math.min(dst.length()-at,Math.min(section.length()-44,duration*44100L*4));
            if(n<4)throw new IOException("选区超出原音轨");
            long fade=Math.min(n/2,4410*4);
            in.seek(44);
            byte[] a=new byte[65536],b=new byte[a.length];
            ByteBuffer first=ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN),second=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            for(long off=0;off<n;){
                int count=(int)Math.min(n-off,a.length);
                dst.seek(at+off);dst.readFully(a,0,count);in.readFully(b,0,count);
                for(int i=0;i+1<count;i+=2){
                    float mix=Math.min(1f,Math.min(off+i,n-off-i)/(float)fade);
                    first.putShort(i,(short)Math.round((1-mix)*first.getShort(i)+mix*second.getShort(i)));
                }
                dst.seek(at+off);dst.write(a,0,count);off+=count;
            }
        }
    }
}
