package app.uvr.mobile;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Exercises the same concurrent writers and journal as the Android build. */
public class CheckTransfer {
    static void require(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        byte[] source=new byte[29*1024*1024+2237];new Random(42).nextBytes(source);
        File tmp=File.createTempFile("range-",".part"),journal=RangeTransfer.map(tmp);
        try{
            AtomicBoolean paused=new AtomicBoolean();
            AtomicLong received=new AtomicLong();
            AtomicInteger failures=new AtomicInteger(),other=new AtomicInteger();
            RangeTransfer.Source failover=(id,from,last)->{
                if(id==1){failures.incrementAndGet();throw new IOException("timeout");}
                other.incrementAndGet();
                return new ByteArrayInputStream(source,(int)from,(int)(last-from+1)){
                    public synchronized int read(byte[] out,int off,int n){
                        int k=super.read(out,off,n);
                        if(k>0&&received.addAndGet(k)>6834221)paused.set(true);
                        return k;
                    }
                };
            };
            try{
                new RangeTransfer(tmp,source.length,"A",new int[]{1,2},paused::get,failover,(r,w,n,s)->require(w==4)).start(4);
                throw new AssertionError("did not pause");
            }catch(InterruptedIOException expected){}
            require(failures.get()>0&&other.get()>0&&paused.get());
            long partial=received.get();
            require(partial>0&&partial<source.length);
            RangeTransfer.Source resume=(id,from,last)->{
                require(id==3);received.addAndGet(last-from+1);
                return new ByteArrayInputStream(source,(int)from,(int)(last-from+1));
            };
            RangeTransfer second=new RangeTransfer(tmp,source.length,"A",new int[]{3},()->false,resume,(r,w,n,s)->require(w<=2));
            require(second.restore()==partial);
            second.start(2);
            require(Arrays.equals(Files.readAllBytes(tmp.toPath()),source)&&received.get()==source.length);
            System.out.println("Automatic failover, 4 to 2 connections, saved "+partial+" bytes, exact resume OK");
            RangeTransfer fresh=new RangeTransfer(tmp,source.length,"B",new int[]{3},()->false,resume,(r,w,n,s)->require(w==1));
            require(fresh.restore()==0);
            try(RandomAccessFile f=new RandomAccessFile(journal,"rw")){f.setLength(12);}
            fresh.start(1);
            require(Arrays.equals(Files.readAllBytes(tmp.toPath()),source));
            require(received.get()==source.length*2L);
            System.out.println("Changed identity, damaged journal, single connection OK");
        }finally{tmp.delete();journal.delete();}
    }
}
