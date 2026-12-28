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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SeparationService extends Service {
    private static final String CHANNEL="split";
    private static final int ID=77;
    // Keep the OpenMP caller alive across jobs. Re-registering a new root thread
    // after the previous one exits can reinitialise libomp affinity on Android.
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(
            r->new Thread(r,"uvr-worker"));
    static volatile Session current;

    // Serialised with processing. Only recover unpublished rows we created, never
    // the source, completed exports, or other files in the destination folder.
    static void recover(Context context) {
        Context app=context.getApplicationContext();
        WORKER.execute(()->{
            SharedPreferences prefs=TrackPair.prefs(app);
            ContentResolver resolver=app.getContentResolver();
            for (String key:new String[]{"pending-v","pending-m"}) {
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
            new File(app.getCacheDir(),"decode.pcm").delete();
        });
    }

    static final class Session {
        final Uri source;
        final String name;
        final boolean hq;
        final long start=SystemClock.elapsedRealtime();
        volatile String stage="正在读取音频";
        volatile int percent;
        volatile long remainingMs;
        volatile boolean cancel,finishing,done;
        volatile String failure;
        volatile TrackPair result;
        Session(Uri uri,String name,boolean hq) {
            this.source=uri; this.name=name; this.hq=hq;
        }
        void check() throws IOException {
            if (cancel) throw new IOException("已取消分离");
        }
    }

    static Session begin(Context ctx, Uri input, String name, boolean hq) {
        if (current!=null && !current.done) return current;
        Session s=new Session(input,name,hq);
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
                                  int music, boolean hq, boolean small) throws IOException;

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
                .setContentTitle(complete ? (job.result!=null?"两条音轨已保存":"分离未完成")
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

    // Called by engine.cpp between windows. No Java arrays cross the JNI boundary.
    private boolean onFrames(long done,long total) {
        long now=SystemClock.elapsedRealtime();
        if (done==0) modelStart=now;
        if (done>0) job.remainingMs=(long)((now-modelStart)*((double)(total-done)/done));
        progress(done==0?"正在加载模型":"正在分离音轨",9+(int)(89*done/total));
        return !job.cancel;
    }

    private Uri createAudio(String fileName) throws IOException {
        ContentValues v=new ContentValues();
        v.put(MediaStore.Audio.Media.DISPLAY_NAME,fileName);
        v.put(MediaStore.Audio.Media.MIME_TYPE,Build.VERSION.SDK_INT==29?"audio/x-wav":"audio/wav");
        v.put(MediaStore.Audio.Media.RELATIVE_PATH,Environment.DIRECTORY_MUSIC+"/UVR/");
        v.put(MediaStore.Audio.Media.IS_PENDING,1);
        Uri u=getContentResolver().insert(MediaStore.Audio.Media.getContentUri(
                MediaStore.VOLUME_EXTERNAL_PRIMARY),v);
        if (u==null) throw new IOException("无法在 Music/UVR 中创建文件");
        return u;
    }

    private void publish(Uri u) throws IOException {
        ContentValues values=new ContentValues();
        values.put(MediaStore.Audio.Media.IS_PENDING,0);
        if (getContentResolver().update(u,values,null,null)!=1)
            throw new IOException("无法完成音频保存");
    }
    private void discard(Uri u) {
        if (u!=null) try { getContentResolver().delete(u,null,null); }
        catch (RuntimeException ignored) {}
    }

    private void process() {
        Uri vocal=null, music=null;
        File pcm=new File(getCacheDir(),"decode.pcm");
        PowerManager.WakeLock lock=null;
        try {
            lock=getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,"uvr:separate");
            lock.acquire(6L * 3600 * 1000);
            System.loadLibrary("uvr");
            job.check();
            Decoder.Info info=Decoder.decode(this,job.source,pcm,(pos,duration)->{
                job.check();
                progress("正在解码",duration>0?(int)Math.min(8,1+7*pos/duration):1);
            });
            job.check();
            long needed=(long)(pcm.length()/(2.0*info.channels)*44100/info.rate)*8;
            if (Environment.getExternalStorageDirectory().getUsableSpace()<needed+8*1048576)
                throw new IOException("保存两条音轨需要约 "+(needed/1048576+9)+" MB 可用空间");
            String name=job.name.replaceFirst("\\.[^.]{1,10}$","")
                    .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim();
            if (name.isEmpty()) name="音频";
            if (name.codePointCount(0,name.length())>54)
                name=name.substring(0,name.offsetByCodePoints(0,54));
            // Android 10 may disambiguate duplicates as "file.wav (1)", making
            // them unrecognisable to audio players. Give the pair a shared ID.
            if (Build.VERSION.SDK_INT==29)
                name+=new java.text.SimpleDateFormat(" yyyyMMdd-HHmmss-SSS",Locale.US)
                        .format(new java.util.Date());
            vocal=createAudio(name+" (人声).wav");
            TrackPair.prefs(this).edit().putString("pending-v",vocal.toString()).commit();
            music=createAudio(name+" (伴奏).wav");
            TrackPair.prefs(this).edit().putString("pending-m",music.toString()).commit();
            long frames;
            ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
            getSystemService(ActivityManager.class).getMemoryInfo(mem);
            boolean small=mem.lowMemory || mem.availMem<1100L*1048576 || mem.totalMem<3000L*1048576;
            try (ParcelFileDescriptor in=ParcelFileDescriptor.open(pcm,ParcelFileDescriptor.MODE_READ_ONLY);
                 ParcelFileDescriptor v=getContentResolver().openFileDescriptor(vocal,"w");
                 ParcelFileDescriptor m=getContentResolver().openFileDescriptor(music,"w")) {
                if (v==null || m==null) throw new IOException("无法打开输出文件");
                frames=runNative(getAssets(),in.getFd(),info.rate,info.channels,v.getFd(),m.getFd(),job.hq,small);
            }
            job.finishing=true;
            job.check();
            if (frames<=0) throw new IOException("未能生成有效音轨");
            progress("正在保存",99);
            publish(vocal);
            publish(music);
            job.result=new TrackPair(job.name,vocal,music,job.hq,frames*1000/44100,
                    SystemClock.elapsedRealtime()-job.start,System.currentTimeMillis());
            job.result.save(this);
            job.percent=100;
            Log.i("UVR",String.format(Locale.US,"Complete %s audio=%d ms total=%d ms",
                    job.hq?"hq":"quick",job.result.duration,job.result.elapsed));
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
            if (job.result==null) { discard(vocal); discard(music); }
            TrackPair.prefs(this).edit().remove("pending-v").remove("pending-m").apply();
            if (pcm.exists() && !pcm.delete()) Log.w("UVR","Couldn't remove temporary PCM");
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
