package app.uvr.mobile;

import java.io.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Reconstruct an exact signed APK in a new file. No extraction, in-place
 * edits or executable loading. All ranges are relative to a single base APK. */
public final class Delta {
    interface Progress {void update(long n,long total)throws IOException;}
    static void apply(File installed,String version,File patch,File out,long size,String hash,Progress cb)throws Exception {
        boolean ok=false;
        if(out.getParentFile().getUsableSpace()<size+8388608)throw new IOException("合成更新需要更多临时空间");
        try(RandomAccessFile src=new RandomAccessFile(installed,"r");
            ZipFile zip=new ZipFile(patch);
            DataInputStream in=new DataInputStream(new BufferedInputStream(zip.getInputStream(zip.getEntry("uvr1"))));
            OutputStream dest=new BufferedOutputStream(new FileOutputStream(out),131072)){
            if(in.readInt()!=0x55565231||in.readInt()!=size)throw new IOException("补丁版本错误");
            int n=in.readUnsignedByte(),chosen=-1;
            if(n==0||n>12)throw new IOException("补丁无效");
            for(int i=0;i<n;i++)if(version.equals(in.readUTF()))chosen=i;
            if(chosen<0)throw new IOException("版本不匹配，请选择完整包");
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            byte[] b=new byte[196608];
            long done=0;int op;int blocks=0;
            while((op=in.readInt())!=0){
                long count=Math.abs((long)op);
                if(++blocks>8192||count>size-done)throw new IOException("补丁数据异常");
                if(op>0){
                    long offset=-1;
                    for(int i=0;i<n;i++){int at=in.readInt();if(i==chosen)offset=at;}
                    if(offset<0||offset+count>src.length())throw new IOException("本机安装包不匹配");
                    src.seek(offset);
                }
                while(count>0){
                    int read=(int)Math.min(count,b.length);
                    if(op<0)in.readFully(b,0,read);else src.readFully(b,0,read);
                    dest.write(b,0,read);md.update(b,0,read);done+=read;count-=read;cb.update(done,size);
                }
            }
            dest.flush();
            StringBuilder hex=new StringBuilder();
            for(byte v:md.digest())hex.append(String.format(Locale.ROOT,"%02x",v&255));
            if(done!=size||in.read()!=-1||!hash.equals(hex.toString()))throw new IOException("合成校验不通过，请选择完整包");
            ok=true;
        }finally{if(!ok)out.delete();}
    }
}
