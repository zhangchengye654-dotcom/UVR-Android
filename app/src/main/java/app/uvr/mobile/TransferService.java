package app.uvr.mobile;
import android.app.*;
import android.content.*;
import android.os.*;
import org.json.JSONObject;
import java.util.concurrent.*;

public final class TransferService extends Service {
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    volatile boolean working;int last;
    private final Handler handler=new Handler(Looper.getMainLooper());
    NotificationManager nm;
    @Override public IBinder onBind(Intent intent){return null;}
    Notification note(){
        String text=Depot.builtIn!=null&&Depot.builtIn.busy()?Depot.builtIn.status():Depot.info;
        Intent view=new Intent(this,TransferCenter.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open=PendingIntent.getActivity(this,71,view,PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause=PendingIntent.getService(this,72,new Intent(this,getClass()).setAction("pause"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"uvr-transfers").setContentTitle("下载 · "+Meter.title)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentIntent(open).setOnlyAlertOnce(true)
            .setContentText(text.replace('\n',' ')).setOngoing(true)
            .setProgress(100,(int)(Meter.done*100/Math.max(1,Meter.total)),Meter.total<=0)
            .addAction(new Notification.Action.Builder(null,"暂停",pause).build()).build();
    }
    final Runnable tick=new Runnable(){public void run(){
        if(!working)return;
        try{nm.notify(291,note());}catch(Exception ignored){}
        handler.postDelayed(this,1100);
    }};
    public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"pause".equals(intent.getAction())){Depot.pause();if(!working)stopSelf();return START_NOT_STICKY;}
        last=id;if(working)return START_NOT_STICKY;
        nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("uvr-transfers","文件与模型下载",NotificationManager.IMPORTANCE_LOW));
        startForeground(291,note(),android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        working=true;handler.post(tick);drain();
        return START_NOT_STICKY;
    }
    void drain(){
        int generation=last;
        IO.execute(()->{
            try{
                while(true){
                    while(Depot.builtIn!=null&&Depot.builtIn.busy())SystemClock.sleep(180);
                    JSONObject item=Depot.next(this);if(item==null)break;
                    Depot.run(this,item);
                }
            }finally{
                handler.post(()->{
                    if(last!=generation){drain();return;}
                    working=false;handler.removeCallbacks(tick);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
                });
            }
        });
    }
    @Override public void onTimeout(int startId,int type){Depot.pause();stopSelf();}
}
