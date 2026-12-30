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
    private LinearLayout body;
    private Uri input;
    private String fileName="", format="";
    private long duration;
    private boolean history,loading,dragging;
    private TrackPair result;
    private SeparationService.Session job;
    private TextView stage,percent,timing,eta,current;
    private ProgressBar progress;
    private SeekBar seek;
    private final Map<Uri,LinearLayout> buttons=new LinkedHashMap<>();

    private Studio studio;
    private SharedPreferences prefs;
    private int page,previous,revision,updateRevision;
    private int clipStart,clipDuration;
    private ArrayList<Uri> batch=new ArrayList<>();
    private ArrayList<String> batchNames=new ArrayList<>();
    boolean visible;
    private int pitch;
    void showTransfer(){render();scroll.post(()->scroll.scrollTo(0,0));}
    void refresh(){
        int y=scroll.getScrollY();
        render();scroll.post(()->scroll.scrollTo(0,y));
    }
    void page(int p){
        previous=page==1?1:0;page=p;render();
    }
    void backPage(){page=previous;previous=0;render();}
    private LinearLayout nav;
    private TextView pauseButton;
    void downloads(){startActivity(new Intent(this,TransferCenter.class));}
    void recovery(){
        studio.row("继续上次分离","断点恢复",Checkpoint.summary(this),()->{
            boolean same=new Options(this).signature().equals(Checkpoint.prefs(this).getString("signature",""));
            new AlertDialog.Builder(this).setTitle("恢复长音频任务")
                .setMessage(same?"从保存的窗口继续处理。若之前已进入附加处理，则重新计算主轨。":"参数或模型已变化，将从保留的原始音频重新开始。")
                .setPositiveButton("继续",(d,k)->{
                    if(busy())return;
                    input=null;result=null;batch.clear();batchNames.clear();
                    SeparationService.Session s=new SeparationService.Session(this,new Uri[]{null},new String[]{Checkpoint.prefs(this).getString("name","恢复任务")},0,0,null,null);
                    s.resume=true;page=0;job=SeparationService.begin(this,s);render();
                }).setNeutralButton("丢弃断点",(d,k)->{if(!busy()){Checkpoint.clear(this);refresh();}}).setNegativeButton("取消",null).show();
        });
    }
    void benchmark(){
        if(busy())return;
        SeparationService.Session s=new SeparationService.Session(this,new Uri[]{null},new String[]{"性能测试"},0,0,null,null);
        s.benchmark=true;page=0;job=SeparationService.begin(this,s);render();
    }
    private void navigation(){
        nav.removeAllViews();nav.setVisibility(busy()?View.GONE:View.VISIBLE);
        String[] text={"首页","模型","下载","记录","我的"},icons={"house","layers","download","history","settings"};
        int current=page==2?1:page!=0?4:history?3:0;
        for(int i=0;i<5;i++){
            int index=i;boolean on=i==current;
            LinearLayout tab=ui.flex(nav,ui.column());tab.setGravity(Gravity.CENTER);ui.pad(tab,0,6);
            if(on)tab.setBackground(ui.bg(PALE,16,0));
            ui.add(tab,ui.icon(icons[i],on?GREEN:MUTE),21,21,0);
            ui.add(tab,ui.center(ui.txt(text[i],12,on?GREEN:MUTE,on)),W,W,4);
            ui.action(tab,text[i],v->{
                if(index==2){downloads();return;}
                previous=0;page=index==1?2:index==4?1:0;history=index==3;
                if(index==0&&result!=null){result=null;clipDuration=0;}
                render();
            });
        }
    }
    void compare(boolean repair){
        ArrayList<Integer> ids=new ArrayList<>();ArrayList<String> names=new ArrayList<>();
        Options current=new Options(this);
        int base=current.model;
        ids.add(base);
        ids.add(Options.choice(base,1));
        if(Options.canGuide(base)&&Catalog.ready(this,Options.GUIDE))ids.add(Options.choice(base,2));
        for(int i:new int[]{0,2,3,4,6,7,1})if(i!=base&&Catalog.ready(this,i))ids.add(i);
        if(base!=3&&Catalog.ready(this,3)){
            ids.add(Options.choice(3,1));
            if(Catalog.ready(this,Options.GUIDE))ids.add(Options.choice(3,2));
        }
        for(int code:ids)names.add(Options.title(code)+(code==base?" · 原版":""));
        LinearLayout form=ui.column();ui.pad(form,21,6);
        int max=(int)Math.min(Integer.MAX_VALUE,(repair?result.duration:duration)/1000);
        TextView t=ui.add(form,ui.txt("",15,INK,true),0);
        SeekBar from=ui.add(form,new SeekBar(this),F,40,5);from.setMax(Math.max(0,max-1));
        final int[] length={15};Runnable update=()->t.setText(time(from.getProgress()*1000L)+"  到  "+time(1000L*Math.min(max,from.getProgress()+length[0])));
        from.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean b){update.run();}
            public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
        });
        if(repair)from.setProgress(preview.position()/1000);
        LinearLayout times=ui.add(form,ui.row(),4);
        for(int n:new int[]{10,15,30,60}){
            LinearLayout b=ui.flex(times,ui.button(n+" 秒",null,PALE,GREEN,v->{length[0]=n;update.run();}));ui.gap(times,3);
        }
        update.run();
        ui.add(form,ui.txt(repair?"只重算选区并进行短交叉淡化，生成新的双轨副本。优先使用无损原轨，有损音频会再次编码。":"选择 2～4 个方案，切换音轨会保留进度。可直接对比原模型与伴奏保真。",13,MUTE,false),10);
        boolean[] use=new boolean[ids.size()];use[0]=true;use[current.detail==2&&ids.contains(Options.choice(base,2))?2:1]=true;
        int[] one={0};
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(repair?"局部重新分离":"对比试听").setView(form);
        if(repair)dialog.setSingleChoiceItems(names.toArray(new String[0]),0,(d,k)->one[0]=k);
        else dialog.setMultiChoiceItems(names.toArray(new String[0]),use,(d,k,b)->use[k]=b);
        dialog.setNegativeButton("取消",null).setPositiveButton("开始",(d,k)->{
            if(busy()||input==null)return;
            ArrayList<Integer> selected=new ArrayList<>();
            for(int i=0;i<ids.size();i++)if(repair?i==one[0]:use[i])selected.add(ids.get(i));
            if(!repair&&(selected.size()<2||selected.size()>4)){toast("请选择 2～4 个方案");return;}
            int count=selected.size();
            Uri[] uris=new Uri[count];String[] titles=new String[count];
            Arrays.fill(uris,input);Arrays.fill(titles,fileName);
            clipStart=from.getProgress();clipDuration=Math.max(1,Math.min(length[0],max-clipStart));
            SeparationService.Session s=new SeparationService.Session(this,uris,titles,clipStart,clipDuration,null,null);
            if(repair){s.repair=result;s.opt=new Options(this,selected.get(0));}
            else{s.compare=new int[count];for(int i=0;i<count;i++)s.compare[i]=selected.get(i);}
            job=SeparationService.begin(this,s);render();
        }).show();
    }
    void homeRows(Options o){
        boolean expert=prefs.getBoolean("expert",false);
        String[] expertNames={"MDX-Net 1","Inst HQ 3","Standard · CPU","RoFormer · CPU","Ultra · Hexagon","KARA","Inst HQ 5 · MDX","Voc FT · MDX"};
        String[] simple={"断网可用，适合日常分离","侧重伴奏细节","长音频优先，速度快","尝试减少串音","使用骁龙加速，异常时回退","三轨","优先保留乐器细节","优先保留人声细节"};
        Runnable[] rows={
            ()->studio.row(expert?"参数预设":"智能模式",prefs.getString("presetName","选择方案"),expert?"融合、重叠、线程与模型组合":"伴奏保真、精细融合、人声、低功耗等",studio::presets),
            ()->studio.row("分离模型",Options.NAMES[o.model],(expert?expertNames:simple)[o.model]+(o.ensemble?" + 融合":"")+(o.dereverb?" + 去混响":""),()->page(2)),
            ()->studio.row("导出设置",o.summary(),Options.OUTPUT[o.output]+"   ·   "+o.estimate(batch.size()>1?0:duration,o.keep),()->page(3))
        };
        int start=prefs.getInt("homeOrder",0);for(int i=0;i<3;i++)rows[(start+i)%3].run();
        studio.detailRow(o);
    }
    private void sample(){
        LinearLayout box=ui.column();ui.pad(box,22,12);
        TextView label=ui.add(box,ui.txt("从 "+time(clipStart*1000L)+" 开始",15,INK,true),0);
        SeekBar b=ui.add(box,new SeekBar(this),F,46,7);
        b.setMax((int)Math.max(0,duration/1000-1));b.setProgress(clipStart);
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int v,boolean user){label.setText("从 "+time(1000L*v)+" 开始");}
        });
        ui.add(box,ui.txt("只分离选中片段，另存为试听文件。切换模型后可对比同一位置。",13,MUTE,false),5);
        new AlertDialog.Builder(this).setTitle("选段试听").setView(box)
                .setItems(new String[]{"10 秒","15 秒","30 秒"},(d,id)->{
                    clipStart=b.getProgress();clipDuration=new int[]{10,15,30}[id];start();
                }).setNegativeButton("取消",null).show();
    }
    private void effects(){
        LinearLayout box=ui.column();ui.pad(box,24,12);
        TextView rate=ui.add(box,ui.txt("",15,INK,true),0);
        SeekBar speed=slider(box,15,Math.round(preview.speed*10)-5,i->rate.setText("速度  "+(i+5)/10f+"×"));
        TextView tone=ui.add(box,ui.txt("",15,INK,true),12);
        SeekBar key=slider(box,12,pitch+6,i->tone.setText("音调  "+(i-6)+" 半音"));
        CheckBox loop=ui.add(box,new CheckBox(this),8);loop.setText("循环试听");loop.setChecked(preview.loop);
        new AlertDialog.Builder(this).setTitle("播放设置 · 仅试听").setView(box)
                .setPositiveButton("应用",(d,k)->{pitch=key.getProgress()-6;preview.effects((speed.getProgress()+5)/10f,pitch,loop.isChecked());})
                .setNeutralButton("重置",(d,k)->{pitch=0;preview.effects(1f,0,false);}).setNegativeButton("取消",null).show();
    }
    private SeekBar slider(LinearLayout box,int max,int init,java.util.function.IntConsumer cb){
        SeekBar bar=ui.add(box,new SeekBar(this),F,42,5);
        bar.setMax(max);bar.setProgress(init);cb.accept(init);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int v,boolean user){cb.accept(v);}
        });
        return bar;
    }
    private void remix(boolean mix){
        Options opt=new Options(this);
        LinearLayout box=ui.column();ui.pad(box,22,14);
        int[] gain=mix?new int[result.tracks.length]:null;
        if(mix)for(int i=0;i<gain.length;i++){
            final int n=i;
            TextView t=ui.add(box,ui.txt("",15,INK,true),7);
            slider(box,150,100,v->{gain[n]=v;t.setText(result.labels[n]+"   "+v+"%");});
        }
        ui.add(box,ui.txt("导出为 "+opt.summary()+"，保留原文件。"+(mix?"音量过大可能削波。":"有无损副本时优先使用副本。"),14,MUTE,false),9);
        new AlertDialog.Builder(this).setTitle(mix?"混音导出":"重新转码").setView(box)
                .setNeutralButton("导出设置",(d,i)->page(3)).setNegativeButton("取消",null)
                .setPositiveButton("另存为",(d,i)->{
                    preview.release(true);
                    job=SeparationService.begin(this,new SeparationService.Session(this,
                        new Uri[]{result.tracks[0]},new String[]{result.name},0,0,result,gain));
                    input=null;batch.clear();batchNames.clear();result=null;duration=0;render();
                }).show();
    }

    private static String time(long ms) {
        long s=ms/1000;
        return s<3600?String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)
                :String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60);
    }
    private static String elapsed(long ms) {
        if (ms<60000) return String.format(Locale.ROOT,"%.1f 秒",ms/1000.0);
        return ms/60000+" 分 "+ms/1000%60+" 秒";
    }
    void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show(); }
    boolean busy() { return job!=null && !job.done; }

    @Override protected void onCreate(Bundle saved) {
        prefs=TrackPair.prefs(this);Depot.builtIn=new MobileTasks();
        int theme=prefs.getInt("theme",0);
        boolean night=theme==2||(theme==0&&(getResources().getConfiguration().uiMode&48)==32);
        if(night)setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(saved);
        ui=new Ui(this);
        preview=new Preview(this,this::reflectPlayback);
        if (Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setNavigationBarContrastEnforced(false);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(PAPER);Personal.background(this,root);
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
        LinearLayout frame=ui.column();
        root.addView(frame,new FrameLayout.LayoutParams(Math.min(width,ui.dp(600)),F,Gravity.CENTER_HORIZONTAL));
        frame.addView(scroll,new LinearLayout.LayoutParams(F,0,1));
        nav=ui.add(frame,ui.row(),0);ui.pad(nav,7,6);nav.setBackgroundColor(CARD);
        body=ui.column();
        studio=new Studio(this,ui,body);
        if(night) getWindow().getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility()&
                ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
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
            page=saved.getInt("page");previous=saved.getInt("previous");
            clipStart=saved.getInt("clipStart");clipDuration=saved.getInt("clipDuration");
            batch=saved.getParcelableArrayList("batch");batchNames=saved.getStringArrayList("names");
            if(batch==null)batch=new ArrayList<>();
            if(batchNames==null)batchNames=new ArrayList<>();
            history=saved.getBoolean("history");
            for (TrackPair item:TrackPair.recent(this)) {
                if (item.date==saved.getLong("date",0)) { result=item; break; }
            }
        }
        if (job!=null) {
            input=job.old==null?job.source:null; fileName=job.name;page=0;
            history=false;
            if (job.done) result=job.result;
        }
        if(saved==null&&!busy()&&"app.uvr.UPDATES".equals(getIntent().getAction()))page=5;
        if(saved==null&&!busy()&&"app.uvr.MODELS".equals(getIntent().getAction()))page=2;
        Updates.schedule(this);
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
        if(page!=0)backPage();
        else if (history) { history=false; render(); }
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
        state.putInt("page",page);state.putInt("previous",previous);
        state.putInt("clipStart",clipStart);state.putInt("clipDuration",clipDuration);
        state.putParcelableArrayList("batch",batch);state.putStringArrayList("names",batchNames);
        state.putBoolean("history",history);
        state.putLong("date",result==null?0:result.date);
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if(!busy()&&"app.uvr.UPDATES".equals(intent.getAction()))page(5);
        else if(!busy()&&"app.uvr.MODELS".equals(intent.getAction()))page(2);
        else if (Intent.ACTION_SEND.equals(intent.getAction())) receive(intent);
        else if (busy() || (job!=null && job.done)) { history=false; render(); }
    }
    private void receive(Intent i) {
        if (!Intent.ACTION_SEND.equals(i.getAction())) return;
        if (busy()) { toast("请先等待当前分离结束"); return; }
        Object item=i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (item instanceof Uri && ContentResolver.SCHEME_CONTENT.equals(((Uri)item).getScheme()))
            {batch.clear();batchNames.clear();page=0;inspect((Uri)item);}
        else toast("请通过文件选择器导入音频");
    }
    @Override protected void onResume(){super.onResume();visible=true;}
    @Override protected void onPause(){visible=false;super.onPause();}
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=TRIM_MEMORY_RUNNING_LOW&&level!=TRIM_MEMORY_UI_HIDDEN)SeparationService.trimModels();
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
                if(finished.sources.length>1&&finished.compare==null){input=null;batch.clear();batchNames.clear();}
                if(finished.benchmark){page=6;previous=1;if(finished.failure!=null)toast(finished.failure);}
                else if(finished.failure!=null||finished.cancel||result==null)
                    toast(finished.failure!=null?finished.failure:"已取消，已完成的文件会保留");
                else if(finished.compare!=null)toast("试听片段已生成，点按音轨即可切换");
                else if(finished.sources.length>1)toast("批量分离完成，可在记录中查看全部音轨");
                render();
            } else if (job!=null) {
                showProgress();
            }
            if(visible&&!busy()&&Downloads.active<0&&Updates.installRequested){
                Updates.installRequested=false;Updates.install(MainActivity.this);
            }
            if(studio.transfer!=null)studio.transfer.setText(Downloads.status);
            if(revision!=Downloads.revision||updateRevision!=Updates.revision){
                boolean changed=revision!=Downloads.revision;
                revision=Downloads.revision;updateRevision=Updates.revision;
                if(changed)toast(Downloads.status);
                if(!busy()&&(page==2||page==5||page==0&&!history&&result==null&&(input==null||changed)))refresh();
            }
            if (seek!=null && !dragging) showTime(preview.position());
            main.postDelayed(this,300);
        }
    };

    private void pick() {
        preview.release(false);
        reflectPlayback();
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(pick,PICK); }
        catch (ActivityNotFoundException e) { toast("未找到系统文件选择器，请从音乐应用分享音频到这里"); }
    }
    @Override protected void onActivityResult(int code,int status,Intent data) {
        super.onActivityResult(code,status,data);
        if(code==46){
            if(getPackageManager().canRequestPackageInstalls())Updates.installRequested=true;
            else toast("尚未授权安装，可在软件更新中重试");return;
        }
        if(status!=RESULT_OK||data==null)return;
        if(code>=80&&code<=82&&data.getData()!=null){Personal.file(this,code,data.getData());return;}
        if(code==71&&data.getData()!=null){
            int id=prefs.getInt("importId",0);
            if(!Models.start(this,id,data.getData(),id!=0&&id!=Models.DETAIL_PACK))toast("请先等待当前下载完成");
            showTransfer();return;
        }
        if(code!=PICK)return;
        ArrayList<Uri> items=new ArrayList<>();ClipData clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++){
            Uri u=clip.getItemAt(i).getUri();if(u!=null&&"content".equals(u.getScheme()))items.add(u);
        }
        else if(data.getData()!=null&&"content".equals(data.getData().getScheme()))items.add(data.getData());
        if(items.isEmpty())return;
        batch=items;batchNames.clear();inspect(items.get(0));
    }
    private void inspect(Uri uri) {
        if (busy()) return;
        job=null;
        SeparationService.current=null;
        page=0;clipStart=clipDuration=0;input=uri; fileName="正在读取文件"; format=""; duration=0;
        result=null; history=false; loading=true;
        render();
        ArrayList<Uri> selected=new ArrayList<>(batch);
        new Thread(()->{
            ArrayList<String> names=new ArrayList<>();
            for(Uri u:selected){
                String n="音频 "+(names.size()+1);
                try(Cursor cur=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(cur!=null&&cur.moveToFirst()&&!cur.isNull(0))n=cur.getString(0);
                }catch(RuntimeException ignored){}
                names.add(n);
            }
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
                    batchNames=names;loading=false; fileName=name; duration=info.duration/1000; format=desc;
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
        int missing=Catalog.missing(this,new Options(this));
        if(missing>0){
            new AlertDialog.Builder(this).setTitle("需要"+Catalog.name(missing)+"模型")
                .setMessage("当前设置需要额外模型，安装后即可离线使用。")
                .setPositiveButton("模型管理",(d,k)->page(2)).setNegativeButton("取消",null).show();return;
        }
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
        if(clipDuration==0&&batch.size()<=1&&Checkpoint.exists(this)){
            new AlertDialog.Builder(this).setTitle("替换未完成的断点？").setMessage("新任务会覆盖上一次保留的临时音轨。")
                .setNegativeButton("取消",null).setPositiveButton("替换并开始",(d,i)->{Checkpoint.clear(this);launch();}).show();return;}
        result=null;
        Uri[] src=batch.size()>1?batch.toArray(new Uri[0]):new Uri[]{input};
        String[] names=batch.size()>1?batchNames.toArray(new String[0]):new String[]{fileName};
        job=SeparationService.begin(this,new SeparationService.Session(this,src,names,clipDuration>0?clipStart:0,clipDuration,null,null));
        render();
    }
    private void reset() {
        if (busy()) return;
        history=false; loading=false; job=null; SeparationService.current=null;
        batch.clear();batchNames.clear();clipStart=clipDuration=0;result=null; input=null; fileName=""; duration=0; format="";
        render();
    }

    private void render() {
        preview.release(true);
        buttons.clear();
        seek=null; dragging=false; progress=null;
        body.removeAllViews();navigation();
        LinearLayout top=ui.add(body,ui.row(),0);
        ui.add(top,ui.icon("mark",BRAND),36,36,0);
        ui.gap(top,10);
        ui.flex(top,ui.txt("UVR 分轨",20,INK,true));
        if(page!=0){
            TextView back=ui.add(top,ui.center(ui.txt("返回",15,GREEN,true)),56,46,0);
            ui.action(back,null,v->backPage());
        }else if (history) {
            TextView close=ui.add(top,ui.center(ui.txt("返回",15,GREEN,true)),54,46,0);
            ui.action(close,null,v->{ history=false; render(); });
        } else if (!busy()) {
            boolean expert=prefs.getBoolean("expert",false);
            TextView switcher=ui.add(top,ui.center(ui.txt(expert?"专家模式 ⇄":"简易模式 ⇄",13,GREEN,true)),W,36,0);
            ui.pad(switcher,14,0);switcher.setBackground(ui.bg(PALE,18,0));
            ui.action(switcher,"切换简易或专家模式",v->{prefs.edit().putBoolean("expert",!expert).apply();render();});
        }
        if(page!=0)studio.page(page,result!=null?result.duration:batch.size()>1?0:duration);
        else if (history) showHistory();
        else if (busy()) running();
        else if (result!=null) completed();
        else home();
        scroll.scrollTo(0,0);
    }

    private void home() {
        if(input!=null&&!loading)SeparationService.warm(this);
        org.json.JSONObject config=Control.get(this);
        String banner=config.optString("banner").trim();
        if(!banner.isEmpty()){TextView tip=ui.add(body,ui.txt(banner,14,GREEN,true),7);ui.pad(tip,14,10);tip.setBackground(ui.bg(PALE,13,0));}
        if(prefs.getBoolean("newsPin",false))newsCard();
        if(Checkpoint.exists(this))recovery();
        LinearLayout card=ui.hero(body);
        if (input==null) {
            int inset=ui.dp(21);
            card.setPadding(inset,ui.dp(22),inset,ui.dp(17));
            LinearLayout heading=ui.add(card,ui.row(),0);
            ui.flex(heading,ui.txt("人声伴奏分离",23,WHITE,true));
            ui.add(heading,ui.icon("shield",MINT),16,16,0);
            ui.gap(heading,4);
            ui.add(heading,ui.txt("本机离线",12,MINT,false),W,W,0);
            ui.add(card,ui.icon("wave",MINT),F,prefs.getBoolean("dense",Updates.compact(prefs))?42:86,10);
            ui.add(card,ui.button("选择音频","plus",MINT,BRAND,v->pick()),10);
            ui.add(card,ui.center(ui.txt("MP3  ·  WAV  ·  FLAC  ·  M4A   /   支持多选",12,SUBTLE,false)),13);
        } else {
            ui.pad(card,20,17);
            LinearLayout l=ui.add(card,ui.row(),0);
            ui.flex(l,ui.txt(batch.size()>1?"已选 "+batch.size()+" 首 · 预览第一首":"原始音频",14,SUBTLE,false));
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
        Options o=new Options(this);
        if(input!=null&&!loading){
            ui.add(body,ui.button(batch.size()>1?"开始分离 · "+batch.size()+" 首":"开始分离","split",FILL,WHITE,v->{
                clipDuration=0;start();
            }),16);
            if(batch.size()<2&&duration>0){
                TextView sample=ui.add(body,ui.center(ui.txt("选一段试听   ·   10 / 15 / 30 秒",14,GREEN,true)),F,42,3);
                ui.action(sample,null,v->sample());
            }
        }
        if(input!=null&&!loading&&batch.size()<2&&duration>1000)
            ui.add(body,ui.button("对比试听 · 原版与保真","layers",PALE,GREEN,v->compare(false)),8);
        int recommended=config.optInt("model");
        if(recommended>0&&recommended<Catalog.MODELS.length&&!Control.hidden(this,recommended)&&(recommended!=4||Catalog.npu()))
            studio.row("推荐模型",Catalog.name(recommended),"查看模型说明与下载选项",()->page(2));
        homeRows(o);
        if(!prefs.getBoolean("minimal",false)){
        LinearLayout r=ui.add(body,ui.row(),9);
        TextView pro=ui.flex(r,ui.txt("专业参数",14,GREEN,true));pro.setMinimumHeight(ui.dp(44));
        ui.action(pro,null,v->page(4));
        TextView path=ui.add(r,ui.txt(o.path,13,MUTE,false),W,W,0);ui.action(path,null,v->page(3));
        }
        if(Updates.available(this)!=null)studio.row("新版可用","查看","已发现 GitHub 正式版",()->page(5));
        if(!prefs.getBoolean("newsPin",false))newsCard();
    }
    void newsCard(){
        String msg=Updates.bulletin(prefs),id=prefs.getString("bulletinId","");
        if(!msg.isEmpty()&&prefs.getBoolean("announcements",true)&&!id.equals(prefs.getString("dismiss",""))){
            LinearLayout note=ui.add(body,ui.row(),8);note.setBackground(ui.bg(PALE,15,0));ui.pad(note,14,11);
            TextView b=ui.flex(note,ui.txt(NoticeCodec.label(prefs.getInt("newsKind",0))+"   "+msg,13,INK,false));ui.action(b,null,v->page(5));ui.gap(note,8);
            TextView hide=ui.add(note,ui.txt("知道了",13,GREEN,true),W,40,0);
            ui.action(hide,null,v->{prefs.edit().putString("dismiss",id).apply();refresh();});
        }
    }

    private void running() {
        LinearLayout card=ui.hero(body);
        ui.pad(card,22,25);
        LinearLayout line=ui.add(card,ui.row(),0);
        stage=ui.flex(line,ui.txt("正在读取",20,WHITE,true));
        percent=ui.add(line,ui.txt("0%",24,MINT,true),W,W,0);
        current=ui.add(card,ui.single(ui.txt(job.name,14,SUBTLE,false)),13);
        ui.add(card,ui.icon("wave",MINT),F,95,16);
        progress=ui.add(card,new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal),F,15,12);
        progress.setProgressTintList(ColorStateList.valueOf(MINT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(0xff406F66));
        LinearLayout stats=ui.add(card,ui.row(),12);
        timing=ui.flex(stats,ui.txt("",13,WHITE,false));
        eta=ui.add(stats,ui.txt("",13,SUBTLE,false),W,W,0);
        ui.section(body,job.benchmark?"本机性能测试":job.compare!=null?"对比试听  ·  "+job.opt.summary():
                job.old==null?job.opt.name()+"  ·  "+job.opt.summary():"处理音轨  ·  "+job.opt.summary());
        ui.add(body,ui.txt(job.benchmark?"使用 6 秒本机测试信号，完成后显示每种方案的耗时。":"可以切到后台继续处理。完成后自动保存到 "+job.opt.path+"。",14,MUTE,false),10);
        if(job.old==null&&!job.benchmark){
            LinearLayout pause=ui.add(body,ui.button(job.paused?"继续分离":"暂停分离",null,PALE,GREEN,v->{
                if(!busy()||job.finishing)return;job.paused=!job.paused;
                ((TextView)((LinearLayout)v).getChildAt(0)).setText(job.paused?"继续分离":"暂停分离");
            }),12);
        }
        ui.add(body,ui.button(job.benchmark?"停止测试":"取消分离",null,CARD,INK,v->{
            if (!busy() || job.finishing || job.cancel) return;
            new AlertDialog.Builder(this).setTitle(job.benchmark?"停止性能测试？":"取消本次分离？")
                    .setMessage(job.benchmark?"上次完成的测试结果将保留。":"已处理的部分不会保存，原文件会保留。")
                    .setNegativeButton("继续处理",null)
                    .setPositiveButton("确认取消",(d,w)->{ if (busy() && !job.finishing) job.cancel=true; })
                    .show();
        }),22);
        showProgress();
    }
    private void showProgress() {
        if (progress==null || job==null) return;
        current.setText((job.sources.length>1?(job.index+1)+"/"+job.sources.length+"   ":"")+job.name);
        stage.setText(job.cancel?"正在取消":job.paused?"已暂停":job.stage);
        percent.setText(job.percent+"%");
        progress.setProgress(job.percent,true);
        timing.setText("已用 "+time(SystemClock.elapsedRealtime()-job.start));
        eta.setText(job.cancel?"请稍候":job.remainingMs>0?"本阶段约余 "+time(job.remainingMs+999)
                :job.percent>=99?"即将完成":"正在估算时间");
    }

    private void completed() {
        LinearLayout card=ui.hero(body);
        ui.pad(card,21,20);
        LinearLayout title=ui.add(card,ui.row(),0);
        ui.add(title,ui.icon("ok",GREEN),26,26,0);
        ui.gap(title,8); ui.flex(title,ui.txt(result.clip>=0?"试听片段":result.mode.equals("混音")||result.mode.equals("转码")?"导出完成":"分离完成",21,WHITE,true));
        ui.add(title,ui.txt(result.mode,14,MINT,true),W,W,0);
        ui.add(card,ui.single(ui.txt(result.name,14,SUBTLE,false)),12);
        LinearLayout stats=ui.add(card,ui.row(),21);
        stat(stats,"音频时长",time(result.duration));
        stat(stats,"处理用时",elapsed(result.elapsed));
        stat(stats,"处理速度",String.format(Locale.ROOT,"%.1f×",(double)result.duration/Math.max(1,result.elapsed)));
        ui.section(body,"试听音轨");
        LinearLayout panel=ui.white(body,12);
        ui.pad(panel,14,13);
        for(int i=0;i<result.tracks.length;i++){
            if(i>0)ui.rule(panel,8);
            track(panel,result.tracks[i],result.labels[i],result.format);
        }
        if(result.backup.length>0){
            ui.rule(panel,10);ui.add(panel,ui.txt("无损副本",14,GREEN,true),12);
            for(int i=0;i<result.backup.length;i++)track(panel,result.backup[i],result.labels[i],"WAV");
        }
        if(result.clip>=0){
            HashSet<String> compared=new HashSet<>();compared.add(result.mode);
            for(TrackPair old:TrackPair.recent(this)){
                if(old.date<result.date&&old.name.equals(result.name)&&old.clip==result.clip&&old.duration==result.duration&&
                   Arrays.equals(old.labels,result.labels)&&compared.add(old.mode)){
                    ui.rule(panel,10);ui.add(panel,ui.txt("同段试听 · "+old.mode,14,GREEN,true),12);
                    for(int k=0;k<old.tracks.length;k++)track(panel,old.tracks[k],old.labels[k],old.format);
                    if(compared.size()>=4)break;
                }
            }
        }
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
        ui.flex(path,ui.txt(result.path+"  ·  "+result.backend+(result.bytes>0?
                String.format(Locale.ROOT,"  ·  共 %.1f MB",result.bytes/1000000.):""),13,MUTE,false));
        LinearLayout tools=ui.add(body,ui.row(),14);
        ui.flex(tools,ui.button("变速变调",null,CARD,GREEN,v->effects()));ui.gap(tools,8);
        ui.flex(tools,ui.button("转码",null,CARD,GREEN,v->remix(false)));
        if(result.tracks.length>1){ui.gap(tools,8);ui.flex(tools,ui.button("混音",null,CARD,GREEN,v->remix(true)));}
        if(input!=null&&result.clip<0&&result.tracks.length==2&&result.duration>1000)
            ui.add(body,ui.button("局部重新分离",null,PALE,GREEN,v->compare(true)),10);
        if(input!=null&&result.clip>=0)ui.add(body,ui.button("选用试听方案处理全曲",null,PALE,GREEN,v->{
            ArrayList<String> choices=new ArrayList<>();
            for(TrackPair old:TrackPair.recent(this))if(old.clip==result.clip&&old.duration==result.duration&&old.name.equals(result.name)&&Options.codeOf(old.mode)>=0&&!choices.contains(old.mode))choices.add(old.mode);
            if(choices.isEmpty()){toast("请在模型页选择模型");return;}
            new AlertDialog.Builder(this).setTitle("选择试听方案").setItems(choices.toArray(new String[0]),(d,i)->{
                int code=Options.codeOf(choices.get(i)),model=Options.idOf(code),level=Options.levelOf(code);
                if(!Catalog.ready(this,model)||level==2&&!Catalog.ready(this,Options.GUIDE)){page(2);return;}
                Models.select(this,model);prefs.edit().putInt("detail",level).putInt("output",0).putBoolean("dereverb",false).putBoolean("ensemble",false).remove("presetName").apply();
                clipDuration=0;start();
            }).show();
        }),10);
        if(input!=null)ui.add(body,ui.button(result.clip>=0?"返回原曲 · 换模型或分离全曲":"换个模型重新分离",null,FILL,WHITE,v->{
            result=null;clipDuration=0;
            if(format.isEmpty())inspect(input);else render();
        }),14);
        ui.add(body,ui.button("选择下一首","plus",input==null?FILL:CARD,input==null?WHITE:GREEN,v->pick()),11);
    }
    private void stat(LinearLayout parent,String key,String value) {
        LinearLayout box=ui.flex(parent,ui.column());
        ui.add(box,ui.txt(key,12,SUBTLE,false),0);
        ui.add(box,ui.txt(value,17,WHITE,true),5);
    }
    private void track(LinearLayout panel,Uri uri,String label,String fmt) {
        LinearLayout row=ui.add(panel,ui.row(),8);
        playButton(row,uri,label);
        ui.gap(row,13);
        LinearLayout lines=ui.flex(row,ui.column());
        ui.add(lines,ui.txt(label,17,INK,true),0);
        ui.add(lines,ui.txt(fmt+"  ·  双声道",12,MUTE,false),4);
        ui.action(lines,"播放"+label,v->preview.toggle(uri));
        ui.add(row,ui.iconButton("share",MUTE,"分享"+label,v->share(uri)),W,48,0);
    }
    private void share(Uri uri) {
        preview.pause();
        String type=null;try{type=getContentResolver().getType(uri);}catch(Exception ignored){}
        Intent send=new Intent(Intent.ACTION_SEND).setType(type!=null?type:"audio/*")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("音频",uri));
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
            ui.add(body,ui.button("选择音频","plus",FILL,WHITE,v->pick()),16);
            return;
        }
        ui.add(body,ui.txt("最近 30 次导出   ·   轻点即可试听、转码或分享",13,MUTE,false),7);
        SimpleDateFormat df=new SimpleDateFormat("MM-dd HH:mm",Locale.ROOT);
        for (TrackPair item:records) {
            LinearLayout panel=ui.white(body,12);
            ui.pad(panel,15,16);
            LinearLayout r=ui.add(panel,ui.row(),0);
            ui.add(r,ui.badge(item.tracks.length>1?"layers":"bolt",GREEN,PALE),39,39,0);
            ui.gap(r,12);
            LinearLayout labels=ui.flex(r,ui.column());
            ui.add(labels,ui.single(ui.txt(item.name,16,INK,true)),0);
            ui.add(labels,ui.txt(df.format(new Date(item.date))+"  ·  "+time(item.duration)+
                    "  ·  "+item.mode+(item.clip>=0?" · 试听":""),12,MUTE,false),6);
            ui.add(r,ui.icon("next",MUTE),22,22,0);
            ui.action(panel,null,v->{ input=null;batch.clear();batchNames.clear();duration=item.duration; history=false; result=item; render(); });
        }
    }
    void about() {
        new AlertDialog.Builder(this).setTitle("UVR 分轨  "+Updates.VERSION)
                .setMessage("在本机将一首音频拆成人声与伴奏。支持系统能解码的单声道、双声道文件。\n\n"
                        +"快速模式使用 UVR MDX-Net 1。高质量模式使用 Inst HQ 3，计算量较大。分离效果受录音、混响和编曲影响。\n\n"
                        +"默认 M4A 192 kbps，两轨约 2.9 MB/分钟。处理时还需要临时空间。模型下载和更新会访问 GitHub 和第三方备用线路，可在软件更新中更改或关闭。试听时可拖动进度条，切换音轨会保留播放位置。\n\n"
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
