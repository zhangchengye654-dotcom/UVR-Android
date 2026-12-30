package app.uvr.mobile;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;


public final class SeparationService extends Service {
    private static final String CHANNEL="split";
    private static final int ID=77;
    // Keep the OpenMP caller alive across jobs. Re-registering a new root thread
    // after the previous one exits can reinitialise libomp affinity on Android.
    private static final ScheduledExecutorService WORKER=Executors.newSingleThreadScheduledExecutor(
            r->new Thread(r,"uvr-worker"));
    static volatile Session current;
    private static final ExecutorService GPU_LOADER=Executors.newSingleThreadExecutor(
            r->new Thread(r,"uvr-vulkan"));
    private static volatile Future<Boolean> preparing;
    private static int compilingId=-1,compilingThreads;
    private static boolean checkedCrash,loaded;
    private static ScheduledFuture<?> eviction;
    private static final long KEEP_SECONDS=180;
    private static native boolean prepareMdx(AssetManager mgr,int model,String path,int threads,boolean gpu,String codeCache);
    private static native void releaseMdx();
    private static native boolean hasVulkan(int model,int threads,String path);
    private static void initLibrary(){
        if(!loaded){System.loadLibrary("uvr");loaded=true;}
    }
    private static boolean constrained(Context c){
        ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        return m.lowMemory||m.availMem<1100L*1048576||m.totalMem<3000L*1048576;
    }
    private static void clearIdle(){
        if(eviction!=null)eviction.cancel(false);
        if(loaded)releaseMdx();
    }
    private static void scheduleEviction(){
        if(eviction!=null)eviction.cancel(false);
        eviction=WORKER.schedule(SeparationService::clearIdle,KEEP_SECONDS,TimeUnit.SECONDS);
    }
    static void trimModels(){WORKER.execute(SeparationService::clearIdle);}
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=TRIM_MEMORY_RUNNING_LOW&&level!=TRIM_MEMORY_UI_HIDDEN)trimModels();
    }
    // Warm CPU weights only after the user has chosen a file. All CPU net
    // construction and extraction use the same long-lived OpenMP root.
    static void warm(Context source){
        Context app=source.getApplicationContext();
        WORKER.execute(()->{
            if(current!=null&&!current.done)return;
            if(constrained(app)){clearIdle();return;}
            Options o=new Options(app);
            int first=o.detail==2?Options.GUIDE:o.model;
            if(first>=2&&first<=4){clearIdle();return;}
            try{
                initLibrary();
                String path=first==0?null:Catalog.stage(app,Catalog.MODELS[first]);
                if(o.gpu==0||!hasVulkan(first,o.threads,path))
                    prepareMdx(app.getAssets(),first,path,o.threads,false,null);
            }catch(Exception|LinkageError|OutOfMemoryError ignored){
                // The foreground load will report any actual model problem.
            }finally{scheduleEviction();}
        });
    }
    private static void recoverGpu(Context app){
        if(checkedCrash)return;
        checkedCrash=true;
        SharedPreferences p=TrackPair.prefs(app);
        if(!p.getBoolean("gpuCrash",false)&&!p.getBoolean("mdxBuilding",false))return;
        p.edit().putInt("gpu",0).remove("gpuCrash").remove("mdxBuilding").remove("presetName")
                .putString("mdxReport","上次 Vulkan 意外中断，已切回 CPU。").commit();
        for(int id:new int[]{0,1,5,6,7,8})new File(app.getCodeCacheDir(),"mdx-231-"+id+".vk").delete();
    }
    private static String cpuKey(int id,Options o){
        return "mdxCpu231:"+Build.FINGERPRINT.hashCode()+":"+id+":"+o.segment+":"+o.threads+":"+o.denoise;
    }
    private static boolean startGpu(Context c,int id,String path,int threads,boolean wait){
        Context app=c.getApplicationContext();
        try{
            Future<Boolean> task=preparing;
            if(task!=null&&!task.isDone()){
                if(!wait)return compilingId==id&&compilingThreads==threads;
                task.get();
            }
            if(hasVulkan(id,threads,path))return true;
            compilingId=id;compilingThreads=threads;
            preparing=GPU_LOADER.submit(()->{
                SharedPreferences p=TrackPair.prefs(app);
                boolean ok=false;
                long begin=SystemClock.elapsedRealtime();
                p.edit().putBoolean("mdxBuilding",true).commit();
                try{
                    ok=prepareMdx(app.getAssets(),id,path,threads,true,app.getCodeCacheDir().getAbsolutePath());
                    return ok;
                }catch(LinkageError|OutOfMemoryError ex){return false;}
                finally{
                    long elapsed=SystemClock.elapsedRealtime()-begin;
                    p.edit().remove("mdxBuilding").putString("mdxGpuReport",Catalog.name(id)+" · Vulkan "+
                        (ok?"准备就绪":"未启用")+" · "+elapsed+" ms").commit();
                }
            });
            return !wait||preparing.get();
        }catch(Exception ignored){return false;}
    }


    // Serialised with processing. Only recover unpublished rows we created, never
    // the source, completed exports, or other files in the destination folder.
    static void recover(Context context) {
        Context app=context.getApplicationContext();
        WORKER.execute(()->{
            SharedPreferences prefs=TrackPair.prefs(app);
            recoverGpu(app);
            ContentResolver resolver=app.getContentResolver();
            for (String key:new String[]{"pending-v","pending-m","pending-0","pending-1","pending-2","pending-3","pending-4","pending-5"}) {
                String saved=prefs.getString(key,null);
                if (saved==null) continue;
                Uri u=Uri.parse(saved);
                if (!MediaStore.AUTHORITY.equals(u.getAuthority())) continue;
                try (Cursor rows=resolver.query(u,new String[]{MediaStore.Audio.Media.IS_PENDING,
                        MediaStore.Audio.Media.OWNER_PACKAGE_NAME},null,null,null)) {
                    if (rows!=null && rows.moveToFirst() && rows.getInt(0)==1 &&
                            app.getPackageName().equals(rows.getString(1))) resolver.delete(u,null,null);
                } catch (RuntimeException ignored) {}
                prefs.edit().remove(key).apply();
            }
            clean(app);
            if(prefs.getBoolean("npuCrash",false))prefs.edit().putInt("model",Catalog.ready(app,3)?3:0).putString("npuStatus","上次加速意外中断，已切回 CPU").remove("npuCrash").apply();
            Catalog.Asset next=Updates.available(app);
            Downloads.prune(app,next,false);
            Catalog.prune(app);
        });
    }

    static final class Session {
        volatile Uri source;
        volatile String name;
        final Uri[] sources;
        final String[] names;
        Options opt;
        volatile boolean paused,benchmark,resume;
        int[] compare;
        TrackPair repair;
        boolean checkpoint(){return old==null&&!benchmark&&seconds==0&&sources.length==1;}
        final int startSec,seconds;
        final TrackPair old;
        final int[] gain;
        volatile int index;
        long bytes;
        final long start=SystemClock.elapsedRealtime();
        volatile String stage="正在读取音频";
        volatile int percent;
        volatile long remainingMs;
        volatile boolean cancel,finishing,done;
        volatile String failure;
        volatile TrackPair result;
        Session(Context c,Uri[] src,String[] n,int start,int length,TrackPair previous,int[] gains){
            sources=src;names=n;source=src[0];name=n[0];opt=new Options(c);
            startSec=start;seconds=length;old=previous;gain=gains;
        }
        void check() throws IOException {
            while(paused&&!cancel)SystemClock.sleep(140);
            if (cancel) throw new IOException("已取消分离");
        }
    }

    static Session begin(Context ctx,Session s){
        if(current!=null&&!current.done)return current;
        Uri input=s.source;
        current=s;
        try {
            ctx.startForegroundService(new Intent(ctx,SeparationService.class).setData(input)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException e) {
            s.failure="后台任务启动失败，请在应用前台重试";
            s.done=true;
        }
        return s;
    }

    private Session job;
    private NotificationManager manager;
    private long lastNotification, modelStart;
    private final Handler ui=new Handler(Looper.getMainLooper());

    private native long runNative(AssetManager mgr, int input, int rate, int channels, int vocal,
                                  int music,int id,String modelPath,boolean small,MobileModel mobile,boolean ultra,
                                  int gpu,int overlap,int segment,int threads,boolean denoise,int start,int duration,long resume,
                                  boolean detail,int guideFd)throws IOException;
    private long prior,recorded,lastStamp;
    private boolean tracking;
    private int benchGpu;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if (intent!=null && "cancel".equals(intent.getAction())) {
            if (job!=null && !job.finishing) job.cancel=true;
            else if (job==null) stopSelf();
            return START_NOT_STICKY;
        }
        if (job!=null && !job.done) return START_NOT_STICKY;
        job=current;
        if (job==null || job.done) { stopSelf(); return START_NOT_STICKY; }
        manager=getSystemService(NotificationManager.class);
        try {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"音轨分离",
                    NotificationManager.IMPORTANCE_LOW));
            int type=Build.VERSION.SDK_INT>=35 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                    :ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            startForeground(ID,notification(false),type);
            WORKER.execute(this::process);
        } catch (RuntimeException ex) {
            job.failure="无法启动分离服务，请检查系统后台运行设置";
            job.done=true;
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification notification(boolean complete) {
        int pendingFlags=PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),pendingFlags);
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_notify).setContentIntent(open)
                .setColor(0xff006B59).setOnlyAlertOnce(true)
                .setContentTitle(complete ? (job.failure==null?(job.benchmark?"性能测试完成":"音轨已保存"):"处理未完成")
                        : job.stage+"  "+job.percent+"%")
                .setContentText(complete && job.failure!=null ? job.failure:job.name)
                .setAutoCancel(complete).setOngoing(!complete);
        if (!complete) {
            b.setProgress(100,job.percent,job.percent==0);
            PendingIntent stop=PendingIntent.getService(this,1,
                    new Intent(this,SeparationService.class).setAction("cancel"),pendingFlags);
            b.addAction(new Notification.Action.Builder(null,"取消",stop).build());
            if (Build.VERSION.SDK_INT>=31)
                b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    private void progress(String label,int percent) {
        job.stage=label;
        job.percent=percent;
        long now=SystemClock.elapsedRealtime();
        if (!job.cancel && now-lastNotification>800) {
            lastNotification=now;
            try { manager.notify(ID,notification(false)); } catch (RuntimeException ignored) {}
        }
    }

    private int lo,hi;
    private String action,backend;
    private boolean onFrames(long done,long total) {
        long now=SystemClock.elapsedRealtime();
        if(done==0) modelStart=now;
        if(tracking&&done>prior){
            if(now-lastStamp>2800||job.paused||done>=total){
                Checkpoint.prefs(this).edit().putLong("at",prior).commit();lastStamp=now;
            }
            prior=done;
        }
        if(job.paused&&!job.cancel){
            progress("已暂停",job.percent);
            while(job.paused&&!job.cancel)SystemClock.sleep(160);
            modelStart+=SystemClock.elapsedRealtime()-now;
        }
        if(!job.benchmark&&TrackPair.prefs(this).getBoolean("thermal",true)){
            int level=getSystemService(PowerManager.class).getCurrentThermalStatus();
            if(level>=PowerManager.THERMAL_STATUS_SEVERE&&!job.cancel){
                progress("高温降载中",job.percent);
                for(int n=0;n<(level>=4?25:5)&&!job.cancel;n++)SystemClock.sleep(150);
            }
        }
        if(done>0)job.remainingMs=(long)((now-modelStart)*((double)(total-done)/done));
        boolean preparingGpu=mdxPending&&preparing!=null&&!preparing.isDone();
        progress(done==0?"正在加载模型":preparingGpu?"分离中 · GPU 准备中":action,lo+(int)((hi-lo)*done/total));
        return !job.cancel;
    }
    private long decodeMs,acquireMs,firstMs,probeMs;
    private boolean reused,mdxPending;
    private int activeId,mdxMode;
    private String decisionKey;
    private boolean onMdxEvent(int event,long ms){
        if(event==0||event==1){
            reused=event==1;acquireMs=ms;
            progress(mdxPending?"首段推理 · CPU":"正在处理首段",job.percent);
        }else if(event==2)firstMs=ms;
        else if(event==3)progress("校验 GPU 输出",job.percent);
        else if(event==4)probeMs=ms;
        while(job.paused&&!job.cancel)SystemClock.sleep(120);
        return !job.cancel;
    }
    private void reportMdx(){
        if(job.benchmark||firstMs<0||activeId!=job.opt.model&&job.opt.model!=4)return;
        String msg=Catalog.name(activeId)+" · "+backend+"\n音频解码 "+decodeMs+" ms · "+
                (reused?"复用模型 ":"模型加载 ")+(acquireMs==0?"<1":acquireMs)+" ms\n首段推理 "+firstMs+" ms"+
                (probeMs<0?"":" · GPU 比对 "+probeMs+" ms");
        TrackPair.prefs(this).edit().putString("mdxReport",msg).apply();
    }
    private void onGpu(boolean enabled){
        mdxPending=false;
        if(mdxMode==1&&!job.benchmark&&!enabled&&decisionKey!=null)
            TrackPair.prefs(this).edit().putLong(decisionKey,System.currentTimeMillis()).apply();
        String value=enabled?"GPU · Vulkan":"CPU";
        if((action.equals("正在拆分和声")||action.equals("正在去混响"))&&!backend.equals(value))backend+=" + "+value;
        else backend=value;
        TrackPair.prefs(this).edit().putBoolean("gpuActive",enabled).apply();
    }
    private Uri createAudio(String name,int codec,List<Uri> pending)throws IOException {
        ContentValues v=new ContentValues();
        v.put(MediaStore.Audio.Media.DISPLAY_NAME,name+"."+Options.EXT[codec]);
        v.put(MediaStore.Audio.Media.MIME_TYPE,Build.VERSION.SDK_INT==29&&codec==1?"audio/x-wav":Options.MIME[codec]);
        v.put(MediaStore.Audio.Media.RELATIVE_PATH,job.opt.path+"/");
        v.put(MediaStore.Audio.Media.IS_PENDING,1);
        Uri u=getContentResolver().insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),v);
        if(u==null)throw new IOException("无法创建文件，请检查存储空间");
        TrackPair.prefs(this).edit().putString("pending-"+pending.size(),u.toString()).commit();
        pending.add(u);
        return u;
    }
    private File cache(String name){
        if(job.checkpoint()&&(name.equals("source")||name.equals("voice")||name.equals("music")))return Checkpoint.file(this,name);
        return new File(getCacheDir(),"uvr-"+name);
    }
    private static ParcelFileDescriptor writer(File f,long at)throws IOException {
        return f==null?null:ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_CREATE|
                ParcelFileDescriptor.MODE_READ_WRITE|(at>0?0:ParcelFileDescriptor.MODE_TRUNCATE));
    }
    private long split(File src,int rate,int channels,File voice,File music,int id,boolean small)throws IOException{
        return split(src,rate,channels,voice,music,id,small,false,null);
    }
    private long split(File src,int rate,int channels,File voice,File music,int id,boolean small,
                       boolean detail,File guide)throws IOException{
        Options opt=job.opt;
        boolean kara=id==5,mobile=id>=2&&id<=4;
        int gpu=mobile||small?0:job.benchmark?benchGpu:opt.gpu;
        tracking=job.checkpoint()&&id==opt.model&&!kara&&id!=8&&
                (voice!=null&&voice.equals(Checkpoint.file(this,"voice"))||music!=null&&music.equals(Checkpoint.file(this,"music")));
        long at=tracking&&job.resume?Checkpoint.start(this,voice,music):0;
        prior=at;lastStamp=0;
        SharedPreferences prefs=TrackPair.prefs(this);
        String path=id==0||mobile?null:Catalog.stage(this,Catalog.MODELS[id]);
        if(small||mobile||job.benchmark)clearIdle();
        recoverGpu(this);
        activeId=id;firstMs=probeMs=-1;acquireMs=0;reused=false;
        decisionKey=cpuKey(id,opt);
        long age=System.currentTimeMillis()-prefs.getLong(decisionKey,0);
        if(gpu==1&&!job.benchmark&&age>=0&&age<86400000L)gpu=0;
        if(gpu!=0){
            if(job.benchmark)progress("准备 Vulkan 测试",lo);
            if(!startGpu(this,id,path,opt.threads,job.benchmark))gpu=0;
        }
        mdxMode=gpu;mdxPending=gpu!=0;
        if(!kara&&id!=8)backend=id==4?"NPU · Hexagon":"CPU";
        action=job.benchmark?"正在测试推理":kara?"正在拆分和声":id==8?"正在去混响":"正在分离音轨";
        if(guide!=null)action="精细融合 · 2/2";
        else if(detail)action="保留伴奏细节";
        else if(opt.detail==2&&id==Options.GUIDE)action="分析参考伴奏 · 1/2";
        if(gpu!=0)prefs.edit().putBoolean("gpuCrash",true).commit();
        if(id==4)prefs.edit().putBoolean("npuCrash",true).commit();
        try(ParcelFileDescriptor in=ParcelFileDescriptor.open(src,ParcelFileDescriptor.MODE_READ_ONLY);
            ParcelFileDescriptor v=writer(voice,at); ParcelFileDescriptor m=writer(music,at);
            ParcelFileDescriptor ref=guide==null?null:ParcelFileDescriptor.open(guide,ParcelFileDescriptor.MODE_READ_ONLY);
            MobileModel engine=mobile?new MobileModel(this,id,opt.threads):null){
            long result=runNative(getAssets(),in.getFd(),rate,channels,v==null?-1:v.getFd(),m==null?-1:m.getFd(),
                    id,path,small,engine,id==3||id==4,gpu,opt.overlap,
                    opt.segment,opt.threads,opt.denoise,0,0,at,detail,ref==null?-1:ref.getFd());
            if(!mobile&&result>0)reportMdx();
            return result;
        } finally {
            if(gpu!=0||id==4)prefs.edit().remove("gpuCrash").remove("npuCrash").commit();
        }
    }
    private static void clean(Context c){
        File[] files=c.getCacheDir().listFiles();
        if(files!=null)for(File f:files)if(f.getName().startsWith("uvr-")||f.getName().equals("decode.pcm"))f.delete();
    }
    // Independent encoders can run on two cores while one worker owns the model.
    // If a device has only one codec instance retry its second stream sequentially.
    private static final ExecutorService ENCODERS=Executors.newFixedThreadPool(2);
    private long exportStart;
    private final class ExportTask implements Callable<Long>{
        final File src; final Uri uri; final int codec,index;
        final int[] completed;
        ExportTask(File src,Uri uri,int codec,int index,int[] completed){
            this.src=src;this.uri=uri;this.codec=codec;this.index=index;this.completed=completed;
        }
        @Override public Long call()throws IOException{
            String title=codec==1?"正在保存 WAV":"正在转码 "+Options.EXT[codec].toUpperCase(Locale.ROOT);
            Exporter.Progress cb=(done,total)->{
                job.check();
                int pct=(int)(100*done/Math.max(1,total));
                synchronized(completed){
                    if(pct<=completed[index])return;
                    completed[index]=pct;
                    int sum=0;for(int v:completed)sum+=v;
                    if(sum>1) job.remainingMs=(SystemClock.elapsedRealtime()-exportStart)*(100*completed.length-sum)/sum;
                    progress(title,hi+(99-hi)*sum/(100*completed.length));
                }
            };
            try(ParcelFileDescriptor dest=getContentResolver().openFileDescriptor(uri,"rwt")){
                if(dest==null)throw new IOException("无法打开输出文件");
                if(codec==1)Exporter.copy(src,dest.getFileDescriptor(),cb);
                else Exporter.encode(src,dest.getFileDescriptor(),job.opt,cb);
                long size=dest.getStatSize();
                if(size<=0)throw new IOException("输出为空，请检查可用空间");
                return size;
            }
        }
    }
    private void one()throws Exception{
        List<Uri> pending=new ArrayList<>();
        Options o=job.opt;
        long begin=SystemClock.elapsedRealtime();
        job.bytes=0;job.remainingMs=0;job.percent=0;
        try{
            String name=job.name.replaceFirst("\\.[^.]{1,10}$","").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim();
            if(name.isEmpty())name="音频";
            if(name.codePointCount(0,name.length())>50)name=name.substring(0,name.offsetByCodePoints(0,50));
            if(Build.VERSION.SDK_INT==29||o.stamp)name+=new java.text.SimpleDateFormat(" yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
            if(job.repair!=null)name+=" (局部修复)";
            else if(job.seconds>0)name+=" (试听 "+job.startSec+"s)";
            if(job.compare!=null)name+=" "+o.name();
            File[] files;String[] labels;String mode=Options.NAMES[o.model];
            long frames;
            if(job.old!=null){
                TrackPair old=job.old;
                Uri[] list=old.backup.length>0?old.backup:old.tracks;
                boolean mix=job.gain!=null;
                mode=mix?"混音":"转码";
                backend="本机";
                File[] raw=new File[list.length];files=new File[mix?1:list.length];
                labels=mix?new String[]{"混音"}:old.labels;
                for(int i=0;i<raw.length;i++){
                    raw[i]=cache("raw"+i);
                    int index=i;
                    Decoder.Info info=Decoder.decode(this,list[i],raw[i],(pos,total)->{
                        job.check();progress("正在读取音轨",(index*50+(int)Math.min(50,pos*50/Math.max(1,total)))/list.length);
                    });
                    if(info.channels!=2||info.rate!=44100)throw new IOException("仅支持本应用导出的双声道音轨");
                }
                for(int i=0;i<files.length;i++){
                    files[i]=cache("mix"+i);
                    Exporter.mix(mix?raw:new File[]{raw[i]},mix?job.gain:new int[]{100},files[i],(p,t)->{
                        job.check();progress("正在处理音量",50+(int)(p*15/t));
                    });
                }
                for(File f:raw)f.delete();
                frames=(files[0].length()-44)/4;
                hi=65;
            }else{
                File pcm=cache("source");
                Decoder.Info info=job.resume?Checkpoint.load(this,job):Decoder.decode(this,job.source,pcm,(pos,total)->{
                    job.check();progress("正在解码",total>0?(int)Math.min(7,1+6*pos/total):1);
                },job.startSec,job.seconds);
                decodeMs=SystemClock.elapsedRealtime()-begin;
                if(job.checkpoint()&&!job.resume)Checkpoint.record(this,job,info);
                job.check();
                long samples=(long)(pcm.length()/(2.*info.channels)*44100/info.rate);
                if(job.seconds>0)samples=Math.min(samples,44100L*job.seconds);
                long bytes=samples*4*(o.count()+(o.output==3?1:0)+(o.ensemble?3:1)+(o.detail==2?1:0)+(o.dereverb?1:0)+(o.keep?o.count():0));
                if(getCacheDir().getUsableSpace()<bytes+16777216)
                    throw new IOException("处理和保存还需约 "+(bytes/1000000+17)+" MB 临时空间");
                boolean small=constrained(this);
                File v=o.output==2?null:cache("voice"),m=o.output==1?null:cache("music");
                int end=o.codec==1?93:79;
                int passes=1+(o.output==3?1:0)+(o.ensemble?1:0)+(o.dereverb?1:0);
                lo=8;
                File guide=null;
                String guideBackend=null;
                if(o.detail==2){
                    // One temporary stereo track. Rebuild it on resume; only
                    // the primary, corrected output is checkpointed.
                    guide=cache("reference");
                    hi=lo+(end-lo)/(passes+1);
                    long n=split(pcm,info.rate,info.channels,null,guide,Options.GUIDE,small);
                    job.check();
                    if(n<=0||guide.length()!=44+n*4)throw new IOException("参考伴奏不完整");
                    guideBackend=backend;
                    lo=hi;
                }
                hi=lo+(end-lo)/passes;
                try {
                    int selected=o.model;
                    if((selected==2||selected==3)&&!MobileModel.compatible()){
                        selected=0;mode="快速（兼容模式）";
                    }
                    frames=split(pcm,info.rate,info.channels,v,m,selected,small,o.detail>0,guide);
                    if(selected==4)TrackPair.prefs(this).edit().putString("npuStatus","上次已启用 Hexagon NPU").apply();
                }catch(Exception | LinkageError ex){
                    job.check();
                    if(o.model!=4)throw ex;
                    Log.w("UVR","NPU failed, retrying on CPU",ex);
                    TrackPair.prefs(this).edit().putString("npuStatus","已回退 CPU · "+(ex instanceof IOException?ex.getMessage():"运行库异常")).apply();
                    int alt=MobileModel.compatible()&&Catalog.ready(this,3)?3:0;
                    mode=Options.NAMES[alt]+"（回退）";
                    frames=split(pcm,info.rate,info.channels,v,m,alt,small,o.detail>0,guide);
                }
                job.check();
                if(guide!=null){
                    guide.delete();
                    if(!backend.equals(guideBackend))backend+=" + "+guideBackend;
                }
                if(o.detail>0)mode+=" · "+Options.DETAIL[o.detail];
                if(job.checkpoint()&&(o.ensemble||o.dereverb||o.output==3))
                    Checkpoint.prefs(this).edit().putLong("at",0).commit();
                if(o.ensemble&&mode.startsWith(Options.NAMES[0])&&!Catalog.ready(this,1)){
                    mode+=" · 缺少 HQ 3，已跳过融合";
                }else if(o.ensemble){
                    lo=hi;hi=lo+(end-lo)/(1+(o.output==3?1:0)+(o.dereverb?1:0));
                    String mainBackend=backend;
                    File av=v==null?null:cache("aux-v"),am=m==null?null:cache("aux-m");
                    int aux=mode.startsWith(Options.NAMES[0])?1:0;
                    long check=split(pcm,info.rate,info.channels,av,am,aux,small);
                    if(frames!=check)throw new IOException("辅助模型长度不匹配");
                    if(!mainBackend.equals(backend))backend=mainBackend+" + "+backend;
                    for(File[] pair:new File[][]{{v,av},{m,am}}){
                        if(pair[0]==null)continue;
                        File blend=cache("blend");
                        Exporter.mix(pair,new int[]{75,25},blend,(p,t)->{job.check();progress("正在融合音轨",hi);},true);
                        if(!blend.renameTo(pair[0]))throw new IOException("无法写入融合音轨");
                        pair[1].delete();
                    }
                    mode+=" · 融合";
                }
                job.check();pcm.delete();
                if(o.dereverb){
                    lo=hi;hi=o.output==3?lo+(end-lo)/2:end;
                    File dry=cache("dry");
                    long clean=split(v,44100,2,dry,null,8,small);
                    job.check();
                    if(clean!=frames)throw new IOException("去混响音轨长度不匹配");
                    v.delete();v=dry;mode+=" · 去混响";
                }
                if(o.output==3){
                    File lead=cache("lead"),back=cache("back");
                    lo=hi;hi=end;
                    long extra=split(v,44100,2,lead,back,5,small);
                    job.check();v.delete();
                    if(extra!=frames)throw new IOException("三轨长度不匹配");
                    labels=new String[]{"主唱","和声","伴奏"};files=new File[]{lead,back,m};
                }else if(o.output==0){
                    labels=new String[]{"人声","伴奏"};files=new File[]{v,m};
                }else{
                    labels=new String[]{o.output==1?"人声":"伴奏"};files=new File[]{o.output==1?v:m};
                }
            }
            if(job.repair!=null){
                TrackPair old=job.repair;
                if(files.length!=2||old.tracks.length!=2)throw new IOException("局部修复需要双轨");
                for(int k=0;k<2;k++){
                    File raw=cache("original"+k);
                    Decoder.Info orig=Decoder.decode(this,old.backup.length==2?old.backup[k]:old.tracks[k],raw,(pos,total)->job.check());
                    if(orig.rate!=44100||orig.channels!=2)throw new IOException("音轨采样率不匹配");
                    Checkpoint.patch(raw,files[k],job.startSec,job.seconds);
                    File out=cache("patched"+k);
                    Exporter.mix(new File[]{raw},new int[]{100},out,(pos,total)->job.check());
                    raw.delete();files[k]=out;
                }
                frames=(files[0].length()-44)/4;mode+=" · 局部修复";
            }
            if(frames<=0)throw new IOException("未生成有效音轨");
            job.remainingMs=0;
            Uri[] tracks=new Uri[files.length],backup=new Uri[o.keep?files.length:0];
            List<ExportTask> tasks=new ArrayList<>();
            int[] completed=new int[tracks.length+backup.length];
            for(int i=0;i<files.length;i++){
                job.check();
                String file=name+" ("+labels[i]+")";
                if(o.normalize)Exporter.normalize(files[i],(p,t)->{job.check();progress("正在平衡音量",hi);});
                tracks[i]=createAudio(file,o.codec,pending);
                tasks.add(new ExportTask(files[i],tracks[i],o.codec,i,completed));
            }
            if(o.keep)for(int i=0;i<files.length;i++){
                backup[i]=createAudio(name+" ("+labels[i]+")",1,pending);
                tasks.add(new ExportTask(files[i],backup[i],1,i+files.length,completed));
            }
            exportStart=SystemClock.elapsedRealtime();
            List<Future<Long>> results=ENCODERS.invokeAll(tasks);
            for(int i=0;i<results.size();i++){
                job.check();
                try{job.bytes+=results.get(i).get();}
                catch(ExecutionException e){
                    if(e.getCause() instanceof OutOfMemoryError)throw (OutOfMemoryError)e.getCause();
                    job.bytes+=tasks.get(i).call();
                }
            }
            job.finishing=true;job.check();
            ContentValues published=new ContentValues();published.put(MediaStore.Audio.Media.IS_PENDING,0);
            for(Uri u:pending)if(getContentResolver().update(u,published,null,null)!=1)throw new IOException("音频保存失败");
            TrackPair result=new TrackPair(job.name,mode,o.type(),o.path,backend,labels,tracks,backup,frames*1000/44100,
                    SystemClock.elapsedRealtime()-begin,System.currentTimeMillis(),job.bytes,job.seconds==0||job.repair!=null?-1:job.startSec);
            if(job.checkpoint())Checkpoint.clear(this);
            result.save(this);job.result=result;pending.clear();job.percent=100;
            Log.i("UVR","Complete "+mode+" "+backend+" audio="+result.duration+" ms total="+result.elapsed+" ms bytes="+result.bytes);
        }finally{
            for(Uri u:pending)try{getContentResolver().delete(u,null,null);}catch(RuntimeException ignored){}
            SharedPreferences.Editor edit=TrackPair.prefs(this).edit();
            for(int i=0;i<6;i++)edit.remove("pending-"+i);
            edit.apply();clean(this);
        }
    }
    private void benchmark()throws Exception{
        File src=cache("bench"),out=cache("test-v");
        try(java.io.BufferedOutputStream os=new java.io.BufferedOutputStream(new java.io.FileOutputStream(src))){
            java.util.Random rng=new java.util.Random(42);
            for(int i=0;i<44100*6;i++){
                int sample=(int)(3000*Math.sin(i*.04+i*i*1e-7)+rng.nextInt(2400)-1200);
                for(int k=0;k<2;k++){os.write(sample);os.write(sample>>8);}
            }
        }
        SharedPreferences prefs=TrackPair.prefs(this);
        StringBuilder report=new StringBuilder();
        int best=0;long fastest=Long.MAX_VALUE;
        int[] ids={0,0,2,3,4};
        try{
            for(int i=0;i<ids.length;i++){
                int id=ids[i];benchGpu=i==1?2:0;
                String name=i==0?"MDX CPU":i==1?"Vulkan":Options.NAMES[id];
                if(!Catalog.ready(this,id)){report.append(name+" · "+(id==4&&!Catalog.npu()?"设备未匹配":"未安装")+"\n");continue;}
                job.check();job.name="测试 "+name;lo=i*20;hi=lo+19;
                job.opt=new Options(this,id);
                try{
                    long start=SystemClock.elapsedRealtime();
                    long frames=split(src,44100,2,out,null,id,false);
                    long ms=Math.max(1,SystemClock.elapsedRealtime()-start);
                    if(frames<=0||out.length()!=44+frames*4)throw new IOException("输出异常");
                    if(i==1&&!backend.contains("GPU")){report.append("Vulkan · 未通过输出比对或驱动不可用\n");continue;}
                    if(id==4)prefs.edit().putString("npuStatus","自测通过 · Hexagon "+ms+" ms").apply();
                    report.append(name+" · "+ms+" ms · "+String.format(Locale.ROOT,"%.1f×",6000./ms)+"\n");
                    if(ms<fastest){fastest=ms;best=i;}
                }catch(Exception|LinkageError ex){
                    String msg=ex instanceof IOException?String.valueOf(ex.getMessage()):"硬件不可用";
                    report.append(name+" · "+msg+"\n");
                    if(id==4)prefs.edit().putString("npuStatus",msg).apply();
                }
            }
            job.check();
            prefs.edit().putString("benchReport",report.toString().trim()).putInt("bestModel",fastest==Long.MAX_VALUE?-1:ids[best])
                .putInt("bestGpu",best==1?2:0).putLong("benchTime",System.currentTimeMillis()).apply();
            job.name="本机推理性能测试";job.percent=100;
        }finally{src.delete();out.delete();}
    }
    private void process(){
        PowerManager.WakeLock lock=null;
        try{
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"uvr:separate");
            lock.acquire(6L*3600*1000);
            initLibrary();
            if(job.benchmark){benchmark();return;}
            if(job.checkpoint()&&!job.resume)Checkpoint.clear(this);
            for(int i=0;i<job.sources.length;i++){
                if(job.compare!=null)job.opt=new Options(this,job.compare[i]);
                job.finishing=false;job.check();job.index=i;
                job.source=job.sources[i];job.name=job.names[i];
                one();
            }
            if(TrackPair.prefs(this).getBoolean("vibrate",false)){
                try {getSystemService(Vibrator.class).vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE));}
                catch(RuntimeException ignored){}
            }
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            if (!job.cancel) {
                Log.e("UVR","Separation failed",e);
                if (e instanceof OutOfMemoryError) job.failure="内存不足，请关闭其他应用后重试";
                else if (e instanceof SecurityException) job.failure="读取权限失效，请重新选择文件";
                else if (e instanceof IOException && e.getMessage()!=null &&
                        e.getMessage().matches(".*[\\u4e00-\\u9fff].*")) job.failure=e.getMessage();
                else if (String.valueOf(e.getMessage()).contains("ENOSPC")) job.failure="存储空间不足";
                else job.failure="无法处理此文件，请检查音频格式和可用空间";
            }
        } finally {
            if(job.checkpoint()&&(job.cancel||!Checkpoint.exists(this)))Checkpoint.clear(this);
            if(job.benchmark||job.failure!=null||job.cancel||constrained(this))clearIdle();
            else scheduleEviction();
            if (lock!=null && lock.isHeld()) lock.release();
            ui.post(()->{
                stopForeground(STOP_FOREGROUND_REMOVE);
                if (!job.cancel && manager.areNotificationsEnabled()) {
                    try { manager.notify(ID+1,notification(true)); } catch (RuntimeException ignored) {}
                }
                job.done=true;
                stopSelf();
            });
        }
    }

    @Override public void onTimeout(int startId,int fgsType) {
        if (job!=null) { job.cancel=true; job.failure="已达到系统后台处理时限"; }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
}
