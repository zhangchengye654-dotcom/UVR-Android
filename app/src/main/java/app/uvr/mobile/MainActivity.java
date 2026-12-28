package app.uvr.mobile;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static app.uvr.mobile.Ui.*;

public final class MainActivity extends Activity {
    private static final int PICK=1, NOTIFY=2;
    private final Handler main=new Handler(Looper.getMainLooper());
    private Ui ui;
    private Preview preview;
    private ScrollView scroll;
    private LinearLayout body,modeBar;
    private Uri input;
    private String fileName="", format="";
    private long duration;
    private boolean hq,history,loading,dragging;
    private TrackPair result;
    private SeparationService.Session job;
    private TextView stage,percent,timing,eta,current;
    private ProgressBar progress;
    private SeekBar seek;
    private final Map<Uri,LinearLayout> buttons=new LinkedHashMap<>();

    private static String time(long ms) {
        long s=ms/1000;
        return s<3600?String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)
                :String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60);
    }
    private static String elapsed(long ms) {
        if (ms<60000) return String.format(Locale.ROOT,"%.1f 秒",ms/1000.0);
        return ms/60000+" 分 "+ms/1000%60+" 秒";
    }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show(); }
    private boolean busy() { return job!=null && !job.done; }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui=new Ui(this);
        preview=new Preview(this,this::reflectPlayback);
        if (Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setNavigationBarContrastEnforced(false);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,w)->{
            v.setPadding(w.getSystemWindowInsetLeft(),w.getSystemWindowInsetTop(),
                    w.getSystemWindowInsetRight(),w.getSystemWindowInsetBottom());
            return w;
        });
        scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        int width=getResources().getDisplayMetrics().widthPixels;
        root.addView(scroll,new FrameLayout.LayoutParams(Math.min(width,ui.dp(600)),F,Gravity.CENTER_HORIZONTAL));
        body=ui.column();
        int edge=ui.dp(width/ui.density<370?16:21);
        body.setPadding(edge,ui.dp(10),edge,ui.dp(26));
        scroll.addView(body,new ScrollView.LayoutParams(F,W));
        setContentView(root);
        job=SeparationService.current;
        if (job==null) SeparationService.recover(this);
        if (saved!=null) {
            input=saved.getParcelable("input");
            fileName=saved.getString("name","");
            duration=saved.getLong("duration");
            format=saved.getString("format","");
            hq=saved.getBoolean("hq");
            history=saved.getBoolean("history");
            for (TrackPair item:TrackPair.recent(this)) {
                if (item.date==saved.getLong("date",0)) { result=item; break; }
            }
        }
        if (job!=null) {
            input=job.source; fileName=job.name; hq=job.hq;
            history=false;
            if (job.done) result=job.result;
        }
        render();
        if (saved==null) receive(getIntent());
        else if (input!=null && !busy() && result==null && saved.getBoolean("loading")) inspect(input);
        if (Build.VERSION.SDK_INT>=33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::navigateBack);
        }
    }
    @Override public void onBackPressed() { navigateBack(); }
    private void navigateBack() {
        if (history) { history=false; render(); }
        else if (result!=null) reset();
        else moveTaskToBack(true);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelable("input",input);
        state.putString("name",fileName);
        state.putString("format",format);
        state.putBoolean("loading",loading);
        state.putLong("duration",duration);
        state.putBoolean("hq",hq);
        state.putBoolean("history",history);
        state.putLong("date",result==null?0:result.date);
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_SEND.equals(intent.getAction())) receive(intent);
        else if (busy() || (job!=null && job.done)) { history=false; render(); }
    }
    private void receive(Intent i) {
        if (!Intent.ACTION_SEND.equals(i.getAction())) return;
        if (busy()) { toast("请先等待当前分离结束"); return; }
        Object item=i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (item instanceof Uri && ContentResolver.SCHEME_CONTENT.equals(((Uri)item).getScheme()))
            inspect((Uri)item);
        else toast("请通过文件选择器导入音频");
    }
    @Override protected void onStart() { super.onStart(); main.post(tick); }
    @Override protected void onStop() {
        main.removeCallbacks(tick);
        preview.release(false);
        reflectPlayback();
        super.onStop();
    }
    private final Runnable tick=new Runnable() {
        @Override public void run() {
            if (job!=null && job.done) {
                SeparationService.Session finished=job;
                job=null;
                SeparationService.current=null;
                result=finished.result;
                if (result==null) toast(finished.failure!=null?finished.failure:"已取消，本次未保存音轨");
                render();
            } else if (job!=null) {
                showProgress();
            }
            if (seek!=null && !dragging) showTime(preview.position());
            main.postDelayed(this,300);
        }
    };

    private void pick() {
        preview.release(false);
        reflectPlayback();
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(pick,PICK); }
        catch (ActivityNotFoundException e) { toast("未找到系统文件选择器，请从音乐应用分享音频到这里"); }
    }
    @Override protected void onActivityResult(int code,int status,Intent data) {
        super.onActivityResult(code,status,data);
        if (code==PICK && status==RESULT_OK && data!=null && data.getData()!=null)
            inspect(data.getData());
    }
    private void inspect(Uri uri) {
        if (busy()) return;
        job=null;
        SeparationService.current=null;
        input=uri; fileName="正在读取文件"; format=""; duration=0;
        result=null; history=false; loading=true;
        render();
        new Thread(()->{
            String label="音频";
            try (Cursor cur=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},
                    null,null,null)) {
                if (cur!=null && cur.moveToFirst() && !cur.isNull(0)) label=cur.getString(0);
            } catch (RuntimeException ignored) {}
            final String name=label;
            try {
                Decoder.Info info=Decoder.inspect(this,uri);
                String hz=String.format(Locale.ROOT,"%.1f",info.rate/1000.0).replace(".0","");
                String desc=(info.duration>0?time(info.duration/1000)+"   ·   ":"")+
                        hz+" kHz   ·   "+(info.channels==1?"单声道":info.channels==2?"双声道":info.channels+" 声道");
                main.post(()->{
                    if (input!=uri || isDestroyed()) return;
                    loading=false; fileName=name; duration=info.duration/1000; format=desc;
                    render();
                });
            } catch (Exception ex) {
                main.post(()->{
                    if (input!=uri || isDestroyed()) return;
                    reset();
                    new AlertDialog.Builder(this).setTitle("无法读取音频")
                            .setMessage("请确认文件已下载到手机，且系统支持此音频格式。")
                            .setPositiveButton("重新选择",(d,w)->pick()).setNegativeButton("关闭",null).show();
                });
            }
        },"uvr-open").start();
    }
    private void start() {
        if (busy() || input==null || loading) return;
        preview.release(true);
        if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                !=PackageManager.PERMISSION_GRANTED && !TrackPair.prefs(this).getBoolean("asked",false)) {
            TrackPair.prefs(this).edit().putBoolean("asked",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
        } else launch();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if (code==NOTIFY) launch();
    }
    private void launch() {
        if (input==null || busy()) return;
        result=null;
        job=SeparationService.begin(this,input,fileName,hq);
        render();
    }
    private void reset() {
        if (busy()) return;
        history=false; loading=false; job=null; SeparationService.current=null;
        result=null; input=null; fileName=""; duration=0; format="";
        render();
    }

    private void render() {
        preview.release(true);
        buttons.clear();
        seek=null; dragging=false; progress=null;
        body.removeAllViews();
        LinearLayout top=ui.add(body,ui.row(),0);
        ui.add(top,ui.icon("mark",BRAND),36,36,0);
        ui.gap(top,10);
        ui.flex(top,ui.txt("UVR 分轨",20,INK,true));
        if (history) {
            TextView close=ui.add(top,ui.center(ui.txt("返回",15,GREEN,true)),54,46,0);
            ui.action(close,null,v->{ history=false; render(); });
        } else if (!busy()) {
            LinearLayout list=ui.add(top,ui.row(),W,46,0);
            ui.pad(list,8,0);
            ui.add(list,ui.icon("history",INK),20,20,0);
            ui.gap(list,5); ui.add(list,ui.txt("记录",14,INK,false),W,W,0);
            ui.action(list,"分离记录",v->{history=true;render();});
        }
        ui.add(top,ui.iconButton("info",INK,"关于与使用说明",v->about()),W,W,0);
        if (history) showHistory();
        else if (busy()) running();
        else if (result!=null) completed();
        else home();
        scroll.scrollTo(0,0);
    }

    private void home() {
        LinearLayout card=ui.hero(body);
        if (input==null) {
            int inset=ui.dp(21);
            card.setPadding(inset,ui.dp(22),inset,ui.dp(17));
            LinearLayout heading=ui.add(card,ui.row(),0);
            ui.flex(heading,ui.txt("人声伴奏分离",23,WHITE,true));
            ui.add(heading,ui.icon("shield",MINT),16,16,0);
            ui.gap(heading,4);
            ui.add(heading,ui.txt("本机离线",12,MINT,false),W,W,0);
            ui.add(card,ui.icon("wave",MINT),F,100,10);
            ui.add(card,ui.button("选择音频","plus",MINT,BRAND,v->pick()),10);
            ui.add(card,ui.center(ui.txt("MP3  ·  WAV  ·  FLAC  ·  M4A 等",12,SUBTLE,false)),13);
        } else {
            ui.pad(card,20,17);
            LinearLayout l=ui.add(card,ui.row(),0);
            ui.flex(l,ui.txt("原始音频",14,SUBTLE,false));
            LinearLayout replace=ui.add(l,ui.row(),W,40,0);
            ui.add(replace,ui.icon("change",MINT),18,18,0); ui.gap(replace,5);
            ui.add(replace,ui.txt("更换",14,MINT,true),W,W,0);
            ui.action(replace,"更换音频",v->pick());
            TextView title=ui.add(card,ui.txt(fileName,21,WHITE,true),5);
            title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            if (loading) {
                ui.add(card,ui.txt("读取音轨信息中…",14,SUBTLE,false),15);
            } else {
                ui.add(card,ui.txt(format,13,SUBTLE,false),7);
                LinearLayout play=ui.add(card,ui.row(),15);
                playButton(play,input,"原始音频");
                ui.gap(play,12);
                ui.flex(play,ui.icon("wave",MINT)).getLayoutParams().height=ui.dp(54);
            }
        }
        ui.section(body,"分离模式");
        modeBar=ui.add(body,ui.row(),13);
        modes();
        if (input!=null && !loading) {
            ui.add(body,ui.button("开始分离","split",GREEN,WHITE,v->start()),20);
        }
        ui.section(body,"输出音轨");
        LinearLayout out=ui.white(body,12);
        ui.pad(out,16,15);
        LinearLayout tracks=ui.add(out,ui.row(),0);
        outputLabel(tracks,true);
        View divider=ui.add(tracks,new View(this),1,29,0); divider.setBackgroundColor(LINE);
        ui.gap(tracks,16);
        outputLabel(tracks,false);
        ui.rule(out,15);
        LinearLayout path=ui.add(out,ui.row(),14);
        ui.add(path,ui.icon("folder",MUTE),17,17,0); ui.gap(path,7);
        ui.flex(path,ui.txt("Music/UVR",13,MUTE,false));
        ui.add(path,ui.txt(duration>0?"预计 "+Math.max(1,Math.round(duration*352.8/1048576))+" MB":"自动保存",13,MUTE,false),W,W,0);
    }

    private void outputLabel(LinearLayout row,boolean voice) {
        LinearLayout part=ui.flex(row,ui.row());
        ui.add(part,ui.badge(voice?"mic":"notes",voice?GREEN:0xffAA4D1A,voice?PALE:0xffFFEADB),41,41,0);
        ui.gap(part,10);
        LinearLayout labels=ui.flex(part,ui.column());
        ui.add(labels,ui.txt(voice?"人声":"伴奏",16,INK,true),0);
        ui.add(labels,ui.txt("WAV",12,MUTE,false),3);
    }
    private void modes() {
        modeBar.removeAllViews();
        mode(false);
        ui.gap(modeBar,12);
        mode(true);
    }
    private void mode(boolean high) {
        boolean active=high==hq;
        LinearLayout tile=ui.flex(modeBar,ui.column());
        tile.setBackground(ui.bg(active?0xffE1F6EC:WHITE,18,active?GREEN:LINE));
        ui.pad(tile,15,15);
        LinearLayout r=ui.add(tile,ui.row(),0);
        ui.add(r,ui.icon(high?"layers":"bolt",active?GREEN:MUTE),23,23,0);
        ui.flex(r,new Space(this));
        ui.add(r,ui.icon(active?"ok":"empty",active?GREEN:0xffB7C6C0),20,20,0);
        String label=high?"高质量":"快速";
        ui.add(tile,ui.txt(label,17,active?GREEN:INK,true),12);
        String detail=high?"HQ 3 · 耗时较长":"轻量模型 · 更省时";
        ui.add(tile,ui.txt(detail,12,active?0xff326B5E:MUTE,false),5);
        tile.setSelected(active);
        ui.action(tile,label+"，"+detail,v->{ if (hq!=high) { hq=high; modes(); } });
    }

    private void running() {
        LinearLayout card=ui.hero(body);
        ui.pad(card,22,25);
        LinearLayout line=ui.add(card,ui.row(),0);
        stage=ui.flex(line,ui.txt("正在读取",20,WHITE,true));
        percent=ui.add(line,ui.txt("0%",24,MINT,true),W,W,0);
        ui.add(card,ui.single(ui.txt(job.name,14,SUBTLE,false)),13);
        ui.add(card,ui.icon("wave",MINT),F,95,16);
        progress=ui.add(card,new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal),F,15,12);
        progress.setProgressTintList(ColorStateList.valueOf(MINT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(0xff406F66));
        LinearLayout stats=ui.add(card,ui.row(),12);
        timing=ui.flex(stats,ui.txt("",13,WHITE,false));
        eta=ui.add(stats,ui.txt("",13,SUBTLE,false),W,W,0);
        ui.section(body,hq?"高质量模式":"快速模式");
        ui.add(body,ui.txt("可以切到后台继续处理。完成后，人声和伴奏会自动保存到 Music/UVR。",14,MUTE,false),10);
        ui.add(body,ui.button("取消分离",null,WHITE,INK,v->{
            if (!busy() || job.finishing || job.cancel) return;
            new AlertDialog.Builder(this).setTitle("取消本次分离？")
                    .setMessage("已处理的部分不会保存，原文件会保留。")
                    .setNegativeButton("继续处理",null)
                    .setPositiveButton("确认取消",(d,w)->{ if (busy() && !job.finishing) job.cancel=true; })
                    .show();
        }),22);
        showProgress();
    }
    private void showProgress() {
        if (progress==null || job==null) return;
        stage.setText(job.cancel?"正在取消":job.stage);
        percent.setText(job.percent+"%");
        progress.setProgress(job.percent,true);
        timing.setText("已用 "+time(SystemClock.elapsedRealtime()-job.start));
        eta.setText(job.cancel?"请稍候":job.remainingMs>0?"预计还需 "+time(job.remainingMs+999)
                :job.percent>90?"即将完成":"正在估算时间");
    }

    private void completed() {
        LinearLayout card=ui.hero(body);
        ui.pad(card,21,20);
        LinearLayout title=ui.add(card,ui.row(),0);
        ui.add(title,ui.icon("ok",GREEN),26,26,0);
        ui.gap(title,8); ui.flex(title,ui.txt("分离完成",21,WHITE,true));
        ui.add(title,ui.txt(result.hq?"高质量":"快速",14,MINT,true),W,W,0);
        ui.add(card,ui.single(ui.txt(result.name,14,SUBTLE,false)),12);
        LinearLayout stats=ui.add(card,ui.row(),21);
        stat(stats,"音频时长",time(result.duration));
        stat(stats,"处理用时",elapsed(result.elapsed));
        stat(stats,"处理速度",String.format(Locale.ROOT,"%.1f×",(double)result.duration/Math.max(1,result.elapsed)));
        ui.section(body,"试听音轨");
        LinearLayout panel=ui.white(body,12);
        ui.pad(panel,14,13);
        track(panel,result.vocal,"人声",true);
        ui.rule(panel,8);
        track(panel,result.music,"伴奏",false);
        seek=ui.add(panel,new SeekBar(this),F,38,8);
        seek.setMax((int)Math.max(result.duration,1));
        seek.setProgressTintList(ColorStateList.valueOf(GREEN));
        seek.setThumbTintList(ColorStateList.valueOf(GREEN));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { dragging=true; }
            public void onProgressChanged(SeekBar s,int pos,boolean user) {
                if (user) {
                    current.setText(time(pos));
                    if (!dragging) preview.seek(pos);
                }
            }
            public void onStopTrackingTouch(SeekBar s) { preview.seek(s.getProgress()); dragging=false; }
        });
        LinearLayout times=ui.add(panel,ui.row(),0);
        ui.pad(times,9,0);
        current=ui.flex(times,ui.txt("00:00",12,MUTE,false));
        ui.add(times,ui.txt(time(result.duration),12,MUTE,false),W,W,0);
        LinearLayout path=ui.add(body,ui.row(),14);
        ui.add(path,ui.icon("folder",MUTE),18,18,0);
        ui.gap(path,8);
        ui.flex(path,ui.txt("已保存到 Music/UVR   ·   WAV 44.1 kHz",13,MUTE,false));
        ui.add(body,ui.button("选择下一首","plus",GREEN,WHITE,v->pick()),24);
        if (input!=null) ui.add(body,ui.button("换个模式重新分离",null,WHITE,GREEN,v->{
            hq=!result.hq; result=null;
            if (format.isEmpty()) inspect(input); else render();
        }),11);
        else ui.add(body,ui.button("返回首页",null,WHITE,INK,v->reset()),11);
    }
    private void stat(LinearLayout parent,String key,String value) {
        LinearLayout box=ui.flex(parent,ui.column());
        ui.add(box,ui.txt(key,12,SUBTLE,false),0);
        ui.add(box,ui.txt(value,17,WHITE,true),5);
    }
    private void track(LinearLayout panel,Uri uri,String label,boolean vocal) {
        LinearLayout row=ui.add(panel,ui.row(),vocal?0:8);
        playButton(row,uri,label);
        ui.gap(row,13);
        LinearLayout lines=ui.flex(row,ui.column());
        ui.add(lines,ui.txt(label,17,INK,true),0);
        ui.add(lines,ui.txt("WAV  ·  双声道",12,MUTE,false),4);
        ui.action(lines,"播放"+label,v->preview.toggle(uri));
        ui.add(row,ui.iconButton("share",MUTE,"分享"+label,v->share(uri)),W,48,0);
    }
    private void share(Uri uri) {
        preview.pause();
        Intent send=new Intent(Intent.ACTION_SEND).setType("audio/wav")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("WAV",uri));
        try { startActivity(Intent.createChooser(send,"分享音轨")); }
        catch (RuntimeException e) { toast("无法分享此文件"); }
    }
    private void playButton(LinearLayout parent,Uri uri,String label) {
        LinearLayout b=ui.add(parent,ui.row(),48,48,0);
        b.setTag(label);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ui.bg(label.equals("伴奏")?0xffFFE1CE:MINT,24,0));
        ui.action(b,"播放"+label,v->preview.toggle(uri));
        buttons.put(uri,b);
        reflectPlayback();
    }
    private void reflectPlayback() {
        for (Map.Entry<Uri,LinearLayout> item:buttons.entrySet()) {
            LinearLayout b=item.getValue();
            boolean playing=preview.isActive(item.getKey());
            b.removeAllViews();
            ui.add(b,ui.icon(playing?"pause":"play",BRAND),22,22,0);
            b.setContentDescription((playing?"暂停":"播放")+b.getTag().toString());
        }
    }
    private void showTime(int pos) {
        if (seek.getProgress()!=pos) seek.setProgress(pos);
        String label=time(pos);
        if (!label.contentEquals(current.getText())) current.setText(label);
    }

    private void showHistory() {
        ui.section(body,"分离记录");
        List<TrackPair> records=TrackPair.recent(this);
        if (records.isEmpty()) {
            LinearLayout empty=ui.white(body,14);
            ui.pad(empty,24,30);
            ui.add(empty,ui.icon("history",GREEN),F,38,0);
            ui.add(empty,ui.center(ui.txt("还没有分离记录",17,INK,true)),16);
            ui.add(empty,ui.center(ui.txt("完成分离后，可以在这里试听和分享音轨。",14,MUTE,false)),9);
            ui.add(body,ui.button("选择音频","plus",GREEN,WHITE,v->pick()),16);
            return;
        }
        ui.add(body,ui.txt("最近 30 次分离   ·   文件保存在 Music/UVR",13,MUTE,false),7);
        SimpleDateFormat df=new SimpleDateFormat("MM-dd HH:mm",Locale.ROOT);
        for (TrackPair item:records) {
            LinearLayout panel=ui.white(body,12);
            ui.pad(panel,15,16);
            LinearLayout r=ui.add(panel,ui.row(),0);
            ui.add(r,ui.badge(item.hq?"layers":"bolt",GREEN,PALE),39,39,0);
            ui.gap(r,12);
            LinearLayout labels=ui.flex(r,ui.column());
            ui.add(labels,ui.single(ui.txt(item.name,16,INK,true)),0);
            ui.add(labels,ui.txt(df.format(new Date(item.date))+"  ·  "+time(item.duration)+
                    (item.hq?"  ·  高质量":"  ·  快速"),12,MUTE,false),6);
            ui.add(r,ui.icon("next",MUTE),22,22,0);
            ui.action(panel,null,v->{ input=null; history=false; result=item; render(); });
        }
    }
    private void about() {
        new AlertDialog.Builder(this).setTitle("UVR 分轨  1.0.0")
                .setMessage("在本机将一首音频拆成人声与伴奏。支持系统能解码的单声道、双声道文件。\n\n"
                        +"快速模式使用 UVR MDX-Net 1。高质量模式使用 Inst HQ 3，计算量较大。分离效果受录音、混响和编曲影响。\n\n"
                        +"两条 WAV 共约 21 MB/分钟，处理时还需要临时空间。试听时可拖动进度条，切换音轨会保留播放位置。\n\n"
                        +"独立 Android 版本。感谢 Ultimate Vocal Remover、Anjok07、KUIELab 和项目贡献者。")
                .setNegativeButton("开源许可",(d,w)->credits()).setPositiveButton("知道了",null).show();
    }
    private void credits() {
        try (BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open("credits.txt"),"UTF-8"))) {
            StringBuilder text=new StringBuilder();
            String line;
            while ((line=r.readLine())!=null) text.append(line).append('\n');
            new AlertDialog.Builder(this).setTitle("模型与开源许可").setMessage(text.toString())
                    .setPositiveButton("关闭",null).show();
        } catch (IOException e) { toast("无法打开许可信息"); }
    }
}
