package app.uvr.mobile;

import android.app.Service;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.*;
import moe.ouom.neriplayer.core.player.karaoke.engine.NpuVocalNativeBridge;

/** A driver abort must not destroy the separation job or its pending exports.
 *  Only the signed APK supplies executable libraries. No network or caller paths. */
public final class HexagonService extends Service {
    static final int OPEN=IBinder.FIRST_CALL_TRANSACTION,RUN=OPEN+1,CLOSE=OPEN+2;
    static final int BYTES=4*1024*768*4;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private long session;
    private SharedMemory memory;
    private ByteBuffer map;
    private FloatBuffer input,output;

    private File dspLibraries()throws IOException {
        File dir=getDir("hexagon-b13758-230",MODE_PRIVATE);
        for(int arch:new int[]{73,75,79,81,85}){
            String name="libggml-htp-v"+arch+".so";
            File dest=new File(dir,name);
            if(dest.isFile()&&!dest.canWrite()&&dest.length()>0)continue;
            File tmp=new File(dir,name+".tmp");
            tmp.delete();
            try(InputStream in=getAssets().open("hexagon/"+name);
                OutputStream out=new FileOutputStream(tmp)){
                if(!tmp.setReadOnly())throw new IOException();
                byte[] buf=new byte[65536];int n;
                while((n=in.read(buf))!=-1)out.write(buf,0,n);
            }
            if(!tmp.renameTo(dest))throw new IOException();
        }
        return dir;
    }
    private void release(){
        if(session!=0)NpuVocalNativeBridge.nativeClose(session);
        session=0;input=output=null;
        if(map!=null)SharedMemory.unmap(map);
        if(memory!=null)memory.close();
        map=null;memory=null;
    }
    private boolean execute(int op,SharedMemory shm)throws Exception {
        if(op==RUN)return session!=0&&NpuVocalNativeBridge.nativeRun(session,input,output);
        release();
        if(op==CLOSE)return true;
        memory=shm;
        if(shm==null||shm.getSize()!=2*BYTES)return false;
        map=shm.mapReadWrite().order(ByteOrder.nativeOrder());
        input=map.asFloatBuffer();input.limit(BYTES/4);
        map.position(BYTES);
        output=map.slice().order(ByteOrder.nativeOrder()).asFloatBuffer();
        System.loadLibrary("nvsnpu");
        session=NpuVocalNativeBridge.nativeOpen(dspLibraries().getPath(),Catalog.NPU.file(this).getPath(),1024,768);
        return session!=0;
    }
    private final Binder endpoint=new Binder(){
        @Override protected boolean onTransact(int op,Parcel data,Parcel reply,int flags)throws RemoteException{
            if(op<OPEN||op>CLOSE)return super.onTransact(op,data,reply,flags);
            if(Binder.getCallingUid()!=android.os.Process.myUid()||reply==null)return false;
            SharedMemory shm=op==OPEN?SharedMemory.CREATOR.createFromParcel(data):null;
            boolean ok=false;
            String why="系统 DSP 初始化失败";
            try{
                ok=worker.submit(()->execute(op,shm)).get(60,TimeUnit.SECONDS);
                if(!ok)why=NpuVocalNativeBridge.lastError();
            }catch(TimeoutException timeout){
                // Only this dedicated driver process is recycled on a stalled RPC.
                android.os.Process.killProcess(android.os.Process.myPid());
            }catch(Exception e){
                if(e.getCause() instanceof LinkageError)why="系统无法加载 Hexagon 运行库";
                android.util.Log.w("UVR","Hexagon unavailable",e);
            }
            reply.writeNoException();reply.writeInt(ok?1:0);if(!ok)reply.writeString(why);
            return true;
        }
    };
    @Override public IBinder onBind(Intent intent){return endpoint;}
    @Override public void onDestroy(){worker.execute(this::release);worker.shutdown();super.onDestroy();}

    // The two spectrograms share a single mapping. Binder only carries the fd once.
    static final class Client implements ServiceConnection,AutoCloseable {
        private final Context app;
        private final CountDownLatch ready=new CountDownLatch(1);
        private volatile IBinder remote;
        private SharedMemory memory;
        private ByteBuffer map;
        private boolean bound;
        Client(Context context)throws IOException{
            app=context.getApplicationContext();
            Catalog.stage(app,Catalog.NPU);
            try{
                memory=SharedMemory.create("uvr-fft",2*BYTES);
                map=memory.mapReadWrite();
                bound=app.bindService(new Intent(app,HexagonService.class),this,Context.BIND_AUTO_CREATE);
                if(!bound||!ready.await(10,TimeUnit.SECONDS))throw new IOException("无法连接骁龙服务");
                call(OPEN);
            }catch(Exception e){close();if(e instanceof IOException)throw (IOException)e;throw new IOException("Hexagon 共享内存初始化失败",e);}
        }
        public void onServiceConnected(ComponentName name,IBinder b){remote=b;ready.countDown();}
        public void onServiceDisconnected(ComponentName name){remote=null;ready.countDown();}
        private void call(int op)throws IOException {
            Parcel request=Parcel.obtain(),reply=Parcel.obtain();
            try{
                IBinder b=remote;
                if(op==OPEN)memory.writeToParcel(request,0);
                if(b==null||!b.transact(op,request,reply,0))throw new IOException("NPU 服务不可用");
                reply.readException();
                if(reply.readInt()!=1)throw new IOException(reply.readString());
            }catch(RemoteException e){throw new IOException("NPU 连接中断",e);}
            finally{request.recycle();reply.recycle();}
        }
        ByteBuffer shared(){return map;}
        void predict(ByteBuffer x,ByteBuffer y)throws IOException{
            if(x.capacity()!=BYTES||y.capacity()!=BYTES)throw new IOException("NPU 输入尺寸异常");
            call(RUN);
        }
        public void close(){
            if(remote!=null)try{call(CLOSE);}catch(Exception ignored){}
            if(bound)app.unbindService(this);
            if(map!=null)SharedMemory.unmap(map);
            if(memory!=null)memory.close();
            map=null;memory=null;bound=false;remote=null;
        }
    }
}
