package app.uvr.mobile;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** One writer per block, with a durable prefix for each block. No second copy of the asset. */
final class RangeTransfer {
    interface Source {
        InputStream open(int route,long first,long last)throws IOException;
    }
    interface Progress {
        void report(int route,int connections,long done,long perSecond);
    }
    static File map(File file){return new File(file.getPath()+".ranges");}
    final File file;
    final long size;
    final int block;
    final String identity;
    final int[] saved;
    final AtomicInteger next=new AtomicInteger(),preferred=new AtomicInteger();
    final AtomicLong count=new AtomicLong();
    final AtomicReference<IOException> failure=new AtomicReference<>();
    long initial,started,lastReport;
    int workers;
    final BooleanSupplier pause;
    final Source source;
    final Progress progress;
    final int[] routes;

    RangeTransfer(File file,long size,String hash,int[] routes,BooleanSupplier pause,Source source,Progress progress){
        this.file=file;this.size=size;this.routes=routes.clone();this.pause=pause;
        this.source=source;this.progress=progress;
        block=size>64L*1024*1024?8*1024*1024:size>16L*1024*1024?4*1024*1024:2*1024*1024;
        identity="UVR1 "+hash+" "+size+" "+block;
        saved=new int[(int)((size+block-1)/block)];
    }
    int length(int i){return (int)Math.min(block,size-(long)block*i);}
    // A sparse file can reach its final length long before all blocks have arrived.
    long restore()throws IOException{
        File journal=map(file);
        boolean valid=false;
        if(journal.isFile()){
            try(DataInputStream in=new DataInputStream(new FileInputStream(journal))){
                if(identity.equals(in.readUTF())){
                    valid=true;
                    for(int i=0;i<saved.length;i++){
                        int n=in.readInt();
                        if(n>0&&n<=length(i)&&(long)i*block+n<=file.length())saved[i]=n;
                    }
                }
            }catch(EOFException e){valid=false;}
        }else if(file.length()<=size){
            // Sequential partial downloads from previous releases.
            valid=true;
            for(int i=0;i<saved.length;i++)
                saved[i]=(int)Math.min(length(i),Math.max(0,file.length()-(long)i*block));
        }
        if(!valid||file.length()>size)Arrays.fill(saved,0);
        long n=0;for(int l:saved)n+=l;
        return n;
    }
    void start(int limit)throws IOException{
        initial=restore();count.set(initial);
        if(file.getParentFile().getUsableSpace()<size-initial+4194304)throw new IOException("可用空间不足");
        long header;
        try(RandomAccessFile out=new RandomAccessFile(map(file),"rw")){
            out.writeUTF(identity);header=out.getFilePointer();
            for(int length:saved)out.writeInt(length);
            out.setLength(out.getFilePointer());out.getFD().sync();
        }
        if(initial==size)return;
        started=System.nanoTime();
        int pending=0;for(int i=0;i<saved.length;i++)if(saved[i]!=length(i))pending++;
        workers=Math.max(1,Math.min(pending,Math.min(limit,8)));
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        for(int i=0;i<workers;i++)pool.execute(()->{
            try(RandomAccessFile out=new RandomAccessFile(file,"rw");
                RandomAccessFile journal=new RandomAccessFile(map(file),"rw")){
                while(!stopped()){
                    int k=next.getAndIncrement();
                    if(k>=saved.length)break;
                    if(saved[k]<length(k))copy(k,out,journal,header);
                }
            }catch(IOException e){failure.compareAndSet(null,e);}
            catch(RuntimeException e){failure.compareAndSet(null,new IOException(e));}
        });
        pool.shutdown();
        boolean interrupted=false;
        // Never let the next download or cleanup touch this file until all writers have closed.
        while(!pool.isTerminated())try{pool.awaitTermination(1,TimeUnit.SECONDS);}
        catch(InterruptedException e){interrupted=true;failure.compareAndSet(null,new InterruptedIOException());}
        if(interrupted)Thread.currentThread().interrupt();
        if(pause.getAsBoolean())throw new InterruptedIOException();
        if(failure.get()!=null)throw failure.get();
        if(count.get()!=size)throw new EOFException();
    }
    boolean stopped(){return pause.getAsBoolean()||failure.get()!=null;}
    void copy(int k,RandomAccessFile out,RandomAccessFile journal,long header)throws IOException{
        long first=(long)k*block;
        int n=saved[k],len=length(k),route=preferred.get();
        byte[] buf=new byte[65536];
        out.seek(first+n);
        try{
            for(int attempt=0;!stopped()&&n<len;attempt++){
                int id=routes[route];
                report(id);
                try(InputStream in=source.open(id,first+n,first+len-1)){
                    while(!stopped()&&n<len){
                        int got=in.read(buf,0,Math.min(buf.length,len-n));
                        if(got<=0)throw new EOFException();
                        out.write(buf,0,got);n+=got;
                        count.addAndGet(got);report(id);
                    }
                }catch(IOException e){
                    if(stopped()||n==len)break;
                    if(attempt>=routes.length)throw e;
                    int backup=(route+1)%routes.length;
                    preferred.compareAndSet(route,backup);
                    route=backup;
                }
            }
        }finally{
            if(n>saved[k]){
                out.getFD().sync();
                journal.seek(header+4L*k);journal.writeInt(n);journal.getFD().sync();
            }
        }
    }
    synchronized void report(int route){
        long now=System.nanoTime(),done=count.get();
        if(lastReport!=0&&now-lastReport<120000000&&done<size)return;
        lastReport=now;
        progress.report(route,workers,done,(done-initial)*1000/Math.max(100,(now-started)/1000000));
    }
}
