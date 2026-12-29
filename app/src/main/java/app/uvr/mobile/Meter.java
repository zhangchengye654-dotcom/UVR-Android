package app.uvr.mobile;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
final class Meter {
    static final long[] samples=new long[48];
    static volatile String title="",line="",message="";
    static volatile long rate,total,done;
    static volatile int threads;
    static long sampled,slot;
    static int limit;
    static boolean wifi;
    static Context app;
    static long checked;
    static synchronized void reset(Context c,String name,long size){
        app=c.getApplicationContext();
        title=name;total=size;rate=done=slot=checked=sampled=0;threads=0;line="";message="准备连接";
        Arrays.fill(samples,0);reload();
    }
    static void reload(){
        limit=Routes.prefs(app).getInt("limit",0);wifi=Routes.prefs(app).getBoolean("onlyWifi",false);
    }
    static synchronized void report(String route,int n,long count,long speed){
        done=count;line=route;rate=speed;threads=n;
        long now=SystemClock.elapsedRealtime();
        if(now-sampled>420){System.arraycopy(samples,1,samples,0,samples.length-1);sampled=now;}
        samples[samples.length-1]=rate;
        message=route+" · "+n+" 线程 · "+mb(speed)+"/s\n"+mb(count)+(total>0?" / "+mb(total)+" · "+count*100/total+"%":"")
                +(speed>0&&total>count?" · 约 "+Math.max(1,(total-count)/speed)+" 秒":"");
    }
    static String mb(long b){if(b<1000)return b+" B";return String.format(Locale.ROOT,b>=1000000?"%.1f MB":"%.0f KB",b>=1000000?b/1e6:b/1e3);}
    static synchronized long reserve(int count)throws IOException{
        long now=SystemClock.elapsedRealtime();
        if(now-checked>450||checked==0){
            checked=now;reload();if(wifi&&!Routes.wifi(app))throw new IOException("等待 Wi-Fi，请连接后继续");
        }
        if(limit<=0)return 0;
        long wait=Math.max(0,slot-now);slot=Math.max(slot,now)+count*1000L/(limit*1024);
        return wait;
    }
    static void throttle(int n,BooleanSupplier pause)throws IOException{
        long ms=reserve(n);
        while(ms>0&&!pause.getAsBoolean()){SystemClock.sleep(Math.min(ms,120));ms-=120;}
        if(pause.getAsBoolean())throw new InterruptedIOException();
    }
}
