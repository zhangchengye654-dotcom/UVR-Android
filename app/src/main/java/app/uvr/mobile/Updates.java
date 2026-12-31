package app.uvr.mobile;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.provider.Settings;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import org.json.*;
import static app.uvr.mobile.Catalog.*;

final class Updates {
    static final String VERSION="2.4.1";
    static final long PERIOD=12*3600000L;
    static final int JOB=203;
    static final AtomicBoolean checking=new AtomicBoolean();
    static volatile String message="";
    static volatile boolean installRequested;
    static volatile int revision;
    static final String FEED="https://api.github.com/repos/"+REPO+"/releases/latest";
    static final String RAW="https://raw.githubusercontent.com/"+REPO+"/main/";
    static final String[] SOURCES={FEED,RAW+"update.json","https://cdn.jsdelivr.net/gh/"+REPO+"@main/update.json",
            "https://fastly.jsdelivr.net/gh/"+REPO+"@main/update.json","https://gcore.jsdelivr.net/gh/"+REPO+"@main/update.json",
            Downloads.PROXIES[0]+RAW+"update.json",Downloads.PROXIES[1]+RAW+"update.json"};
    static final ExecutorService NETWORK=Executors.newFixedThreadPool(SOURCES.length+1);

    static void schedule(Context c){
        SharedPreferences p=TrackPair.prefs(c);
        JobScheduler js=c.getSystemService(JobScheduler.class);
        if(!p.getBoolean("auto",true)){js.cancel(JOB);return;}
        try{
            if(js.getPendingJob(JOB)==null)js.schedule(new JobInfo.Builder(JOB,new ComponentName(c,UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(PERIOD).setPersisted(true).build());
        }catch(RuntimeException ignored){}
        if(!VERSION.equals(p.getString("checkedVersion",""))||System.currentTimeMillis()-p.getLong("checked",0)>PERIOD)check(c,false,null);
    }
    static boolean newer(String v,String current){
        if(!v.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))return false;
        String[] a=v.split("\\."),b=current.split("\\.");
        for(int i=0;i<3;i++){
            int delta=Integer.parseInt(a[i])-Integer.parseInt(b[i]);
            if(delta!=0)return delta>0;
        }
        return false;
    }
    static Asset available(Context c){
        SharedPreferences p=TrackPair.prefs(c);
        String v=p.getString("next",""),sha=p.getString("digest","");
        long size=p.getLong("size",0);
        if(!newer(v,VERSION)||!sha.matches("[0-9a-f]{64}")||size<1000000||size>1610612736L)return null;
        return new Asset(RELEASE+"v"+v+"/","UVR-Android-"+v+"-universal.apk",size,sha);
    }
    static boolean visible(SharedPreferences p){
        String target=p.getString("newsTarget","");
        return (target.isEmpty()||target.equals(VERSION))&&p.getLong("newsStart",0)<=System.currentTimeMillis();
    }
    static String bulletin(SharedPreferences p){
        if(!visible(p))return "";
        long expires=p.getLong("newsExpires",0);
        return expires>0&&expires<=System.currentTimeMillis()?"":p.getString("bulletin","");
    }
    static boolean compact(SharedPreferences p){
        long expires=p.getLong("newsExpires",0);
        return visible(p)&&(expires<=0||expires>System.currentTimeMillis())&&p.getBoolean("compact",false);
    }
    static Asset patch(Context c,Asset apk){
        if(apk==null)return null;
        SharedPreferences p=TrackPair.prefs(c);
        String v=p.getString("deltaFor",""),sha=p.getString("deltaHash","");
        long bytes=p.getLong("deltaSize",0);
        if(!VERSION.equals(p.getString("deltaBase",""))||!apk.name.equals("UVR-Android-"+v+"-universal.apk")
                ||bytes<=0||bytes>=apk.size||!sha.matches("[0-9a-f]{64}"))return null;
        return new Asset(RELEASE+"v"+v+"/","UVR-Android-"+v+"-delta.zip",bytes,sha);
    }
    private static class Release {
        String version,hash,notes;
        long size;
        JSONObject news,delta,control;
        long fresh;
        long issued;
        int route;
    }
    private static String decode(String base64){
        return new String(Base64.getDecoder().decode(base64),StandardCharsets.UTF_8);
    }
    private static Release read(Context c,int route)throws Exception{
        JSONObject data=new JSONObject(route<0?PrivateLine.feed(c):Downloads.json(SOURCES[route],route==0?512*1024:64*1024));
        Release r=new Release();r.route=route;
        if(route==0){
            if(data.optBoolean("draft")||data.optBoolean("prerelease"))throw new IOException();
            r.version=data.getString("tag_name").replaceFirst("^v","");
            String file="UVR-Android-"+r.version+"-universal.apk";
            JSONArray list=data.getJSONArray("assets");
            for(int i=0;i<list.length();i++){
                JSONObject a=list.getJSONObject(i);
                if(!file.equals(a.optString("name"))||!(RELEASE+"v"+r.version+"/"+file).equals(a.optString("browser_download_url")))continue;
                if(!a.optString("digest").matches("sha256:[a-f0-9]{64}"))continue;
                r.hash=a.getString("digest").substring(7);r.size=a.getLong("size");
            }
            r.notes=data.optString("body","");
        }else{
            r.version=data.getString("version");r.size=data.getLong("size");r.hash=data.getString("sha256");
            String notes=data.getString("notes64"),news=data.getString("news64");
            String payload=String.join("\n",r.version,Long.toString(r.size),r.hash,notes,news);
            PackageInfo info=c.getPackageManager().getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
            byte[] cert=info.signingInfo.getApkContentsSigners()[0].toByteArray();
            java.security.Signature verifier=java.security.Signature.getInstance("SHA256withRSA");
            java.security.cert.Certificate root=CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
            verifier.initVerify(root);
            verifier.update(payload.getBytes(StandardCharsets.UTF_8));
            if(!verifier.verify(Base64.getDecoder().decode(data.getString("signature"))))throw new IOException();
            r.notes=decode(notes);r.news=new JSONObject(decode(news));
            for(String field:new String[]{"mobile","timed"})if(!data.isNull(field))try{
                JSONObject mobile=NoticeCodec.verified(data.getJSONObject(field));
                if(mobile.getLong("issued")>=r.news.optLong("issued"))r.news=mobile;
            }catch(Exception ignored){}
            r.issued=r.news.optLong("issued");
            if(data.has("control"))try{r.control=Control.verify(data.getJSONObject("control"));}catch(Exception ignored){}
            r.fresh=Math.max(r.issued,r.control==null?0:r.control.optLong("issued"));
            if(data.has("delta"))try{
                JSONObject d=data.getJSONObject("delta");
                String bases=d.getString("bases"),sha=d.getString("sha256");
                long bytes=d.getLong("size");
                String patchData=String.join("\n","uvr-delta-v1",r.version,r.hash,bases,Long.toString(bytes),sha);
                verifier.initVerify(root);verifier.update(patchData.getBytes(StandardCharsets.UTF_8));
                if(bytes>0&&bytes<r.size&&sha.matches("[0-9a-f]{64}")&&VERSION.equals(bases)
                        &&verifier.verify(Base64.getDecoder().decode(d.getString("signature"))))r.delta=d;
            }catch(Exception ignored){}
        }
        if(!r.version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")||r.size<1000000||r.size>1610612736L||
                r.hash==null||!r.hash.matches("[0-9a-f]{64}"))throw new IOException();
        return r;
    }
    // Give a newer response a chance to beat cached mirrors. No single DNS or
    // TLS timeout can keep the settings screen in the checking state indefinitely.
    private static Release query(Context c,int mode)throws Exception {
        int[] routes=mode==2?new int[]{0,1}:mode==1?new int[]{2,3,4,5,6}:new int[]{0,1,2,3,4,5,6};
        if(mode==0&&PrivateLine.get(c)!=null){routes=Arrays.copyOf(routes,routes.length+1);routes[routes.length-1]=-1;}
        CompletionService<Release> q=new ExecutorCompletionService<>(NETWORK);
        List<Future<Release>> tasks=new ArrayList<>();
        for(int i:routes)tasks.add(q.submit(()->read(c,i)));
        long deadline=android.os.SystemClock.elapsedRealtime()+9500;
        Release best=null;
        try{
            for(int i=0;i<routes.length;i++){
                Future<Release> f=q.poll(Math.max(0,deadline-android.os.SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
                if(f==null)break;
                Release r;
                try{r=f.get();}catch(ExecutionException e){continue;}
                if(best==null||newer(r.version,best.version)||r.version.equals(best.version)&&
                        (r.fresh>best.fresh||r.fresh==best.fresh&&(r.route<0||r.route==1&&best.route>=0||best.news==null&&r.news!=null))){
                    best=r;
                    if(!newer(VERSION,r.version))deadline=Math.min(deadline,android.os.SystemClock.elapsedRealtime()+2200);
                }
            }
        }finally{for(Future<Release> f:tasks)f.cancel(true);}
        if(best==null)throw new IOException();
        return best;
    }
    static void check(Context context,boolean manual,Runnable finish){
        if(!checking.compareAndSet(false,true)){if(finish!=null)finish.run();return;}
        Context c=context.getApplicationContext();
        SharedPreferences p=TrackPair.prefs(c);
        message="正在检查更新…";revision++;
        new Thread(()->{
            boolean downloading=false;
            try{
                int mode=p.getInt("route",0);
                Release r=query(c,mode);
                String v=r.version;
                SharedPreferences.Editor edit=p.edit();
                String via=r.route<0?"专线":r.route<2?"GitHub":r.route<5?"jsDelivr":"备用 "+(r.route-4);
                if(newer(VERSION,v)||available(c)!=null&&newer(p.getString("next",""),v)){
                    message="线路数据较旧，请稍后重试";
                    return;
                }
                Control.store(p,edit,r.control);
                if(r.news!=null&&r.issued>=p.getLong("newsIssued",0)){
                    String body=r.news.optString("text","").trim(),id=r.news.optString("id","");
                    if(id.length()<=64&&body.length()<=280)edit.putString("bulletin",body).putString("bulletinId",id)
                        .putBoolean("compact",r.news.optBoolean("compactHome",false))
                        .putLong("newsIssued",r.issued).putLong("newsExpires",r.news.optLong("expires"))
                        .putLong("newsStart",r.news.optLong("start")).putString("newsTarget",r.news.optString("target"))
                        .putBoolean("newsPin",r.news.optBoolean("pin")).putInt("newsKind",r.news.optInt("kind"));
                }
                edit.putLong("checked",System.currentTimeMillis()).putString("checkedVersion",VERSION).putString("checkedVia",via);
                if(newer(v,VERSION)){
                    if(r.delta!=null)edit.putString("deltaFor",v).putString("deltaBase",VERSION)
                        .putString("deltaHash",r.delta.getString("sha256")).putLong("deltaSize",r.delta.getLong("size"));
                    else edit.remove("deltaFor").remove("deltaBase");
                    edit.putString("next",v).putLong("size",r.size).putString("digest",r.hash)
                            .putString("changes",r.notes.substring(0,Math.min(1200,r.notes.length()))).apply();
                    Asset a=available(c);if(a==null)throw new IOException();
                    message="发现新版本 v"+v;
                    Downloads.prune(c,a,false);
                    if(!manual&&!v.equals(p.getString("notified",""))){
                        notifyUpdate(c,message);
                        p.edit().putString("notified",v).apply();
                    }
                    if(!manual&&!a.exists(c)&&p.getBoolean("wifi",false)&&!Control.get(c).optBoolean("hold")){
                        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
                        NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
                        if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!cm.isActiveNetworkMetered())
                            downloading=Downloads.start(c,a,finish);
                    }
                }else{
                    edit.remove("next").remove("deltaFor").remove("changes").remove("digest").remove("size").apply();
                    message="此版本是最新版";
                }
            }catch(Exception ex){message="检查失败，请切换线路重试";}
            finally{
                checking.set(false);revision++;
                if(!downloading&&finish!=null)finish.run();
            }
        },"uvr-update").start();
    }
    static void notifyUpdate(Context c,String msg){
        try{
            NotificationManager nm=c.getSystemService(NotificationManager.class);
            if(!nm.areNotificationsEnabled())return;
            nm.createNotificationChannel(new NotificationChannel("update","软件更新",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open=PendingIntent.getActivity(c,8,new Intent(c,MainActivity.class).setAction("app.uvr.UPDATES")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
            nm.notify(JOB,new Notification.Builder(c,"update").setContentTitle("UVR 分轨")
                    .setContentText(msg).setAutoCancel(true).setSmallIcon(R.drawable.ic_notify).setContentIntent(open).build());
        }catch(RuntimeException ignored){}
    }
    @SuppressWarnings("deprecation")
    static void validate(Context c,Asset a)throws Exception{
        File f=a.file(c);
        Downloads.verify(a,f);
        PackageManager pm=c.getPackageManager();
        // Android 10 PackageManager.getPackageArchiveInfo triggers certificate
        // collection only with GET_SIGNATURES. Always compare SigningInfo.
        int flags=PackageManager.GET_SIGNING_CERTIFICATES;
        if(android.os.Build.VERSION.SDK_INT==29)flags|=PackageManager.GET_SIGNATURES;
        PackageInfo signed=pm.getPackageArchiveInfo(f.getPath(),flags);
        PackageInfo me=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(signed==null||!me.packageName.equals(signed.packageName)||signed.getLongVersionCode()<=me.getLongVersionCode()
                ||!a.name.equals("UVR-Android-"+signed.versionName+"-universal.apk")
                ||signed.signingInfo==null||me.signingInfo==null
                ||!Arrays.equals(me.signingInfo.getApkContentsSigners(),signed.signingInfo.getApkContentsSigners())){
            f.delete();throw new IOException("安装包签名、包名或版本不符，已拦截");
        }
    }
    static void install(MainActivity a){
        Asset pkg=available(a);
        if(pkg==null||!pkg.exists(a))return;
        if(!a.getPackageManager().canRequestPackageInstalls()){
            try {
                a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:"+a.getPackageName())),46);
            }catch(RuntimeException e){a.toast("请在设置中允许 UVR 分轨安装应用");}
            return;
        }
        Downloads.IO.execute(()->{
            try {
                validate(a,pkg);
                a.runOnUiThread(()->{
                    if(!a.visible || a.busy() || !pkg.name.equals(UpgradeProvider.currentName(a)))return;
                    try{
                        a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(UpgradeProvider.URI,UpgradeProvider.MIME)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch(RuntimeException e){a.toast("系统安装器不可用，请通过 GitHub 手动安装");}
                });
            }catch(Exception e){a.runOnUiThread(()->a.toast("安装包校验失败，请重新下载"));}
        });
    }
}
