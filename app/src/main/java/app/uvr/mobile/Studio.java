package app.uvr.mobile;

import android.app.*;
import android.content.*;
import android.net.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.uvr.mobile.Ui.*;

final class Studio {
    final MainActivity a;
    final Ui ui;
    final LinearLayout root;
    final SharedPreferences p;
    Options o;
    long duration;
    TextView transfer;
    Studio(MainActivity a,Ui u,LinearLayout root){
        this.a=a;this.ui=u;this.root=root;p=TrackPair.prefs(a);
    }
    void title(String text,String detail){
        ui.section(root,text);
        if(detail!=null)ui.add(root,ui.txt(detail,13,MUTE,false),7);
    }
    void row(String text,String value,String detail,Runnable click){
        LinearLayout box=ui.white(root,10);
        ui.pad(box,16,14);
        LinearLayout bar=ui.add(box,ui.row(),0);
        ui.flex(bar,ui.txt(text,16,INK,true));
        if(!value.isEmpty())ui.add(bar,ui.txt(value,14,GREEN,true),W,W,0);
        if(click!=null){ui.gap(bar,5);ui.add(bar,ui.icon("next",MUTE),16,16,0);ui.action(box,null,v->click.run());}
        if(detail!=null)ui.add(box,ui.txt(detail,13,MUTE,false),7);
    }
    SharedPreferences.Editor setting(String key){
        SharedPreferences.Editor e=p.edit();
        if(key.matches("model|output|threads|gpu|overlap|segment|denoise|dereverb|ensemble|detail"))e.remove("presetName");
        if(key.equals("ensemble"))e.remove("detail");
        if(key.equals("detail"))e.remove("ensemble");
        return e;
    }
    void toggle(String text,String key,boolean def,String detail){
        LinearLayout box=ui.white(root,10);ui.pad(box,16,12);
        LinearLayout bar=ui.add(box,ui.row(),0);
        ui.flex(bar,ui.txt(text,16,INK,true));
        Switch sw=ui.add(bar,new Switch(a),W,W,0);
        sw.setChecked(p.getBoolean(key,def));sw.setContentDescription(text);
        sw.setOnCheckedChangeListener((v,enabled)->{
            setting(key).putBoolean(key,enabled).apply();
            if(key.equals("auto"))Updates.schedule(a);
            if(key.equals("blur"))a.recreate();else a.refresh();
        });
        ui.action(box,null,v->sw.toggle());
        ui.add(box,ui.txt(detail,13,MUTE,false),4);
    }
    void choose(String title,String[] labels,int selected,java.util.function.IntConsumer select){
        new AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(labels,selected,(d,id)->{
            d.dismiss();select.accept(id);
        }).setNegativeButton("取消",null).show();
    }
    void option(String text,String key,String[] names,int[] values,int current,String detail){
        int index=current;
        if(values!=null)for(int i=0;i<values.length;i++)if(current==values[i])index=i;
        final int initial=index;
        row(text,names[initial],detail,()->choose(text,names,initial,id->{
            setting(key).putInt(key,values==null?id:values[id]).apply();
            if(key.equals("theme")||key.equals("accent")||key.equals("opacity"))a.recreate();else a.refresh();
        }));
    }
    void detailRow(Options opts){
        boolean expert=p.getBoolean("expert",false);
        String hint=opts.output==1?"当前只导出人声，保真处理已暂停。":
            opts.detail==2?"额外运行 Inst HQ 3，保护高频并减少部分串音。耗时更长。":
            opts.detail==1?"保留乐器尾音和空间感，可能多留少量人声。":
            "想听清鼓镲和尾音，可试伴奏保真。也可以先对比 15 秒。";
        row("伴奏细节",opts.output==1?"仅人声":Options.DETAIL[opts.detail],hint,()->{
            if(opts.output==1){a.toast("请先选择包含伴奏的导出方式");a.page(3);return;}
            String[] items={"关闭 · 保持原分离方式",
                    expert?"伴奏保真 · 单模型，按频段修正中置与侧声道":"伴奏保真 · 当前模型，只分离一次",
                    expert?"精细融合 · Ultra 或 NPU + Inst HQ 3":"精细融合 · "+(opts.model==4?"骁龙 NPU":"Ultra")+" 加 HQ 3，更慢"};
            choose("伴奏细节",items,opts.detail,level->{
                if(level==opts.detail)return;
                int model=level==2&&!Options.canGuide(opts.model)?3:opts.model;
                if(level==2&&!ensureDetail(model,true))return;
                SharedPreferences.Editor e=setting("detail").putInt("detail",level);
                if(level==2)e.putInt("model",model);
                e.apply();a.refresh();
            });
        });
    }
    void importPack(){
        if(Downloads.active>=0||a.busy()){a.toast("请先等待当前任务完成");return;}
        p.edit().putInt("importId",Models.DETAIL_PACK).apply();
        try{a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),71);}
        catch(RuntimeException ex){a.toast("无法打开文件选择器");}
    }
    boolean ensureDetail(int model,boolean dual){
        ArrayList<Integer> need=new ArrayList<>();
        if(!Catalog.ready(a,model))need.add(model);
        if(dual&&!Catalog.ready(a,Options.GUIDE))need.add(Options.GUIDE);
        if(need.isEmpty())return true;
        String msg=dual?"精细融合需要 Ultra 和高质量（Inst HQ 3）。":"伴奏保真预设需要 Ultra。也可以在首页「伴奏细节」使用当前模型。";
        AlertDialog.Builder dialog=new AlertDialog.Builder(a).setTitle("准备伴奏模型")
            .setMessage(msg+"\n\n可直接选择配套 ZIP，无需解压。安装后请重新选择方案。Ultra 仅供非商业使用。")
            .setPositiveButton("导入模型包",(d,i)->{a.page(2);importPack();}).setNegativeButton("取消",null);
        boolean offered=true;for(int id:need)if(Control.hidden(a,id))offered=false;
        if(offered)dialog.setNeutralButton("加入下载",(d,i)->MobileTasks.queueModels(a,need));
        dialog.show();return false;
    }
    final String[] presets={"默认快速","极速分离","高品质人声","高品质伴奏","极致分离","纯净干声","KTV 伴奏","低功耗","伴奏保真","精细融合"};
    final int[] models={0,2,7,6,3,7,6,2,3,3};
    void preset(int n){
        int model=models[n],extra=n==5?8:n==6?5:0;
        if(n>=8&&!ensureDetail(model,n==9))return;
        int need=!Catalog.ready(a,model)?model:!Catalog.ready(a,extra)?extra:0;
        if(need>0){
            if(Control.hidden(a,need)){a.toast("该模型暂不可用");return;}
            new AlertDialog.Builder(a).setTitle("需要 "+Catalog.name(need)).setMessage("安装后重新选择「"+presets[n]+"」即可应用。")
                .setPositiveButton("加入下载",(d,i)->MobileTasks.queue(a,need,false)).setNegativeButton("取消",null).show();return;
        }
        p.edit().putInt("model",model).putInt("output",n==6?3:n==2||n==5?1:n==3?2:0)
         .putInt("threads",n==7?1:0).putInt("overlap",n==4?25:0).putInt("segment",0).putInt("gpu",n==7?0:1)
         .putBoolean("denoise",n==4||n==5).putBoolean("dereverb",n==5).putBoolean("ensemble",n==4)
         .putInt("detail",n==8?1:n==9?2:0).putString("presetName",presets[n]).apply();
        a.refresh();a.toast("已应用"+presets[n]);
    }
    void presets(){
        String[] desc={"双轨 · 内置模型","双轨 · 极速轻量","只保留人声 · Voc FT","只保留伴奏 · Inst HQ 5","双轨 · Ultra 融合快速，耗时较长",
            "人声 · Voc FT 加去混响","主唱、和声、伴奏三轨","单线程 · 极速轻量","双轨 · Ultra，保留尾音","双轨 · Ultra + HQ 3，较慢"};
        int[] order={8,9,0,1,2,3,4,5,6,7};
        String[] options=new String[presets.length+2];
        for(int i=0;i<presets.length;i++)options[i]=presets[order[i]]+"   ·   "+desc[order[i]];
        options[presets.length]="保存当前参数为个人预设";
        options[presets.length+1]="使用我的个人预设";
        new AlertDialog.Builder(a).setTitle("选择处理方式").setItems(options,(d,k)->{
            try{
                if(k<presets.length)preset(order[k]);
                else if(k==presets.length){p.edit().putString("customPreset",Personal.pack(p,true).toString()).apply();a.toast("已保存当前预设");}
                else{
                    Personal.apply(p,new org.json.JSONObject(p.getString("customPreset","")),true);
                    p.edit().putString("presetName","个人预设").apply();a.refresh();
                }
            }catch(Exception e){a.toast("请先保存一组个人预设");}
        }).show();
    }
    void profile(){
        title("个性化","只影响本机。图片和授权信息不会写入设置备份。");
        option("主题色","accent",Personal.colors,null,Personal.color(a),null);
        option("外观","theme",new String[]{"跟随系统","浅色","深色"},null,p.getInt("theme",0),null);
        row("背景图片",p.getString("wall","").isEmpty()?"选择图片":"更换或移除",null,()->{
            new AlertDialog.Builder(a).setItems(new String[]{"从手机选择图片","移除背景"},(d,i)->{
                if(i==0)Personal.pick(a,80);else{p.edit().remove("wall").apply();a.recreate();}
            }).show();
        });
        option("图片可见度","opacity",new String[]{"20%","35%","50%","70%","90%"},new int[]{20,35,50,70,90},p.getInt("opacity",35),null);
        if(android.os.Build.VERSION.SDK_INT>=31)toggle("毛玻璃背景","blur",true,"柔化背景图片，方便阅读。");
        option("波形样式","wave",new String[]{"双轨分流","交错曲线","单色频谱"},null,p.getInt("wave",0),null);
        option("首页顺序","homeOrder",new String[]{"处理方式优先","分离模型优先","导出设置优先"},null,p.getInt("homeOrder",0),null);
        toggle("极简首页","minimal",false,"隐藏首页专业参数和路径快捷方式。");
        toggle("紧凑波形","dense",Updates.compact(p),"缩小首页波形高度。");
        String[] icons={"经典","蓝色","紫色"};
        row("桌面图标",icons[p.getInt("icon",0)],"部分桌面需要稍等或重新添加快捷方式。",()->choose("更换桌面图标",icons,p.getInt("icon",0),i->{
            Personal.icon(a,i);a.refresh();}));
        title("设置备份",null);
        row("导出设置","JSON","保存当前分离参数、外观与导出偏好。",()->Personal.pick(a,81));
        row("从文件恢复","","导入本应用导出的设置文件。",()->Personal.pick(a,82));
    }
    void performance(){
        android.app.ActivityManager.MemoryInfo info=new android.app.ActivityManager.MemoryInfo();
        a.getSystemService(android.app.ActivityManager.class).getMemoryInfo(info);
        title("性能中心",android.os.Build.MANUFACTURER+"  "+android.os.Build.MODEL+" · "+Catalog.soc()+"\n"+
            Runtime.getRuntime().availableProcessors()+" 核 · 可用内存 "+Catalog.mb(info.availMem));
        row("骁龙加速",Catalog.npu()?(Catalog.ready(a,4)?"可自测":"需下载"):"设备未匹配",
            p.getString("npuStatus",Catalog.npu()?"检测到骁龙设备。安装 Ultra FP16 后运行自测，验证驱动能否执行推理。":"需要兼容的骁龙芯片、系统 DSP 驱动与 Android 12 以上版本。"),()->a.page(2));
        String recent=p.getString("mdxReport","");
        if(!recent.isEmpty()){
            title("上次 MDX 分离",recent);
            String vk=p.getString("mdxGpuReport","");
            if(!vk.isEmpty())ui.add(root,ui.txt("最近一次后台准备 · "+vk+"。可与分离同时进行。",13,MUTE,false),5);
        }
        String report=p.getString("benchReport","");
        if(!report.isEmpty()){
            title("本机测试结果",report);
            int best=p.getInt("bestModel",-1);
            if(best>=0&&Catalog.ready(a,best))row("应用最快组合",Options.NAMES[best]+(p.getInt("bestGpu",0)==2?" · GPU":""),
                "按短样本总耗时选择。移除额外融合及去混响。",()->{
                p.edit().putInt("model",best).putInt("gpu",p.getInt("bestGpu",0)).putBoolean("ensemble",false)
                    .putBoolean("dereverb",false).remove("detail").remove("presetName").apply();a.toast("已应用本机测试推荐");a.refresh();});
        }
        ui.add(root,ui.button(report.isEmpty()?"开始性能测试":"重新测试","bolt",FILL,WHITE,v->a.benchmark()),15);
        ui.add(root,ui.txt("使用本机生成的 6 秒测试信号，测量加载与推理总耗时。只测试已安装的模型，不上传音频。结果不能代表长音频或音质。",13,MUTE,false),8);
        row("清除模型预热记录","下次重新测速","释放内存中的 MDX 模型及自动测速选择，保留已下载的模型和音频。",()->{
            SharedPreferences.Editor e=p.edit().remove("mdxReport").remove("mdxGpuReport");
            for(String key:p.getAll().keySet())if(key.startsWith("mdxCpu231:"))e.remove(key);
            e.apply();SeparationService.trimModels();a.refresh();a.toast("已清除预热记录");
        });
        toggle("高温保护","thermal",true,"系统报告严重过热时放慢分段处理，减少持续负载。");
        toggle("充电时提高性能","charging",false,"仅在线程数为自动且手机正在充电时调整 CPU 并行度。");
        row("专业参数","调整","单独设置 Vulkan、CPU 线程、音频重叠和降噪。",()->a.page(4));
        if(Checkpoint.exists(a))a.recovery();
    }
    void feedback(){
        String report="UVR "+Updates.VERSION+" / Android "+android.os.Build.VERSION.RELEASE+" / "+Catalog.soc()+"\n"+p.getString("npuStatus","")+"\n"+p.getString("benchReport","");
        new AlertDialog.Builder(a).setTitle("反馈到 GitHub").setMessage("将前往 GitHub 公开问题页面。可选择填入下方诊断摘要，提交前可自行修改。请勿填写隐私信息。\n\n"+report)
            .setPositiveButton("带摘要前往",(d,i)->issues(report)).setNeutralButton("仅打开",(d,i)->issues("")).setNegativeButton("取消",null).show();
    }
    void issues(String report){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+Catalog.REPO+"/issues/new?body="+Uri.encode(report))));}
        catch(Exception e){a.toast("没有可用的浏览器");}
    }
    void page(int page,long ms) {
        o=new Options(a);duration=ms;transfer=null;
        switch(page){
            case 1:
                title("我的设置",null);
                toggle("专家模式","expert",false,"关闭时按用途说明，开启后显示模型参数和高级选项。");
                row("性能中心","自测","骁龙 NPU、GPU、CPU 本机检测和高温保护",()->a.page(6));
                row("导出设置",o.summary(),"格式、音轨、无损副本和保存位置",()->a.page(3));
                row("模型管理",Options.NAMES[o.model],"极速轻量、Ultra、骁龙、UVR 和三轨分离",()->a.page(2));
                row("专业参数",o.gpu==0?"CPU":o.gpu==1?"自动测速":"GPU","加速方式、重叠、降噪和归一化",()->a.page(4));
                row("软件更新",Updates.available(a)==null?"v"+Updates.VERSION:"有新版本","GitHub 自动检查、公告和下载",()->a.page(5));
                row("个性化与备份","外观","主题色、壁纸、图标、波形和首页排序",()->a.page(7));
                row("问题反馈","GitHub","可选附带设备与性能测试摘要",this::feedback);
                toggle("完成后振动","vibrate",false,"所有任务结束时短振一次。");
                toggle("紧凑首页","dense",Updates.compact(p),"缩小首页波形，把更多空间留给设置。");
                row("关于与许可","","音频只在本机处理",a::about);
                break;
            case 2:models();break;
            case 3:output();break;
            case 4:advanced();break;
            case 5:updates();break;
            case 6:performance();break;
            case 7:profile();break;
        }
    }
    void output(){
        title("导出设置",duration>0?"按当前音频时长估算，用量随编码器略有变化。":"以下按每分钟音频估算。");
        option("保存音轨","output",Options.OUTPUT,null,o.output,"只需伴奏时选单轨，可节省一半输出空间。");
        option("音频格式","codec",new String[]{"M4A · AAC","WAV","FLAC","MP3"},null,o.codec,
                "M4A、MP3 有损压缩，适合日常听。WAV 适合后期制作。FLAC 无损压缩，大小随内容变化。");
        if(o.lossy()){
            option("每轨码率","kbps",new String[]{"96 kbps","128 kbps","160 kbps","192 kbps","256 kbps","320 kbps"},
                    new int[]{96,128,160,192,256,320},o.kbps,"码率越高，细节保留越多，文件也越大。建议 192 kbps。");
            toggle("同时保留无损 WAV","keep",false,"关闭时只保存压缩文件，"+o.estimate(duration,false)+"。打开后每轨再存一份 WAV，合计"+o.estimate(duration,true)+"。");
        }
        row("预计导出",o.estimate(duration,o.keep),"44.1 kHz 双声道 · 分离时需要额外临时空间，结束后自动清理。",null);
        option("保存文件夹","folder",Options.FOLDER,null,o.folder,null);
        toggle("文件名加时间","stamp",false,"在原文件名后加入日期和时间，便于区分不同版本。Android 10 始终启用。");
        ui.add(root,ui.button("完成",null,FILL,ON,v->a.backPage()),16);
    }
    void advanced(){
        title("专业参数","设置自动保存。建议先试听一小段，再处理长音频。");
        option("MDX 加速","gpu",new String[]{"CPU","自动测速","GPU · Vulkan"},null,o.gpu,
                "自动和 GPU 模式可在 CPU 分离时准备 Vulkan，通过输出比对后再切换。自动模式优先用较快的设备，CPU 胜出时记住 24 小时。短音频可能全程使用 CPU。");
        option("CPU 线程","threads",new String[]{"自动","1 · 低功耗","2","3","4","6"},
                new int[]{0,1,2,3,4,6},o.threads,"线程太多容易发热降频。轻量模型默认 2 线程，Ultra 默认 3 线程。");
        option("分段长度","segment",new String[]{"自适应","64 帧","96 帧","128 帧","192 帧","256 帧"},
                new int[]{0,64,96,128,192,256},o.segment,"MDX 每次处理的上下文长度。长分段可能减少断续感，但会占用更多内存。移动模型的窗口固定。");
        option("分段重叠","overlap",new String[]{"模型默认","10%","25%","50%"},
                new int[]{0,10,25,50},o.overlap,"相邻片段重复处理并交叉淡化。较高重叠可改善接缝，耗时也会增加。");
        toggle("MDX 双向降噪","denoise",false,"正反极性各推理一次再平均，可能减少电子杂音，耗时接近翻倍。仅作用于 MDX。");
        detailRow(o);
        toggle("双模型融合","ensemble",false,"传统固定比例 75% + 25%，与伴奏保真和精细融合互斥。快速搭配 HQ 3，其余搭配 MDX-Net 1。");
        toggle("人声去混响","dereverb",false,"使用 Reverb HQ 处理人声拖尾，仅保存伴奏时跳过。");
        toggle("峰值归一化","normalize",false,"各轨单独调整到约 −1 dB，最多放大 4 倍。混音还原时建议关闭。");
        row("恢复专业参数默认值","","保留模型选择和导出文件。",()->{
            p.edit().remove("presetName").remove("gpu").remove("threads").remove("segment").remove("overlap").remove("denoise").remove("ensemble").remove("detail").remove("dereverb").remove("normalize").apply();
            a.refresh();
        });
    }
    void transfer(){
        if(Downloads.active>=0){
            LinearLayout box=ui.white(root,10);ui.pad(box,16,13);
            transfer=ui.add(box,ui.txt(Downloads.status,15,GREEN,true),0);
            ui.add(box,ui.button(Downloads.active==10+Models.DETAIL_PACK?"取消导入":"暂停下载",null,CARD,GREEN,v->Downloads.pause()),10);
        }else if(!Downloads.status.isEmpty())ui.add(root,ui.txt(Downloads.status,14,GREEN,true),12);
    }
    void speed(){
        option("高速多线程下载","workers",new String[]{"自动 · 2～4 条","单线程","2 条","4 条","6 条","8 条"},
                new int[]{0,1,2,4,6,8},p.getInt("workers",0),
                "模型和软件更新共用。自动模式在计费网络用 2 条连接，其他网络用 4 条。线路限速时可试单线程。下次下载生效。");
    }
    void models(){
        title("模型管理","快速模型随应用安装。其他模型可按需下载，升级后保留。已下载 "+Catalog.mb(Catalog.space(a))+"。");
        row("导入伴奏模型包","本地 ZIP","一次装好 Ultra 和高质量（Inst HQ 3），跳过已装模型。Ultra 仅限非商业用途。",this::importPack);
        row("下载中心","队列与测速","粘贴文件链接、查看进度、管理线路与限速。",a::downloads);
        option("下载线路","modelRoute",Models.ROUTES,null,p.getInt("modelRoute",0),
                "自动模式优先使用已启用的个人专线，再比较公开线路。指定线路时只用所选线路。");
        transfer();speed();
        model(2,"极速轻量","Standard · 长音频优先，适合手机 CPU。");
        model(3,"Ultra","RoFormer · 尝试改善串音，限非商业用途。");
        model(4,"骁龙 NPU",Catalog.npu()?
                "Ultra FP16 · "+Catalog.soc()+"。驱动不可用会切换至已安装的 CPU 模型，限非商业用途。"+p.getString("npuStatus",""):
                "需要兼容的骁龙芯片及驱动。");
        title(p.getBoolean("expert",false)?"MDX-Net":"更多分离模型","可在专业参数中开启 Vulkan 自动测速。");
        model(0,"快速","MDX-Net 1 · 内置，断网可用。");
        model(6,"Inst HQ 5","伴奏优先 · 比较乐器细节。");
        model(7,"Voc FT","人声优先 · 减少乐器串入。");
        model(1,"高质量","Inst HQ 3 · 可与 Ultra 精细融合。");
        title("附加处理","启用后将多执行一次推理。");
        model(5,"三轨分离","KARA · 分离主唱、和声、伴奏。");
        model(8,"人声去混响","Reverb HQ · 减少拖尾，也可能削弱气声。");
        title("批量管理","可从手机上保存的 2.1.1 完整 APK 提取模型，无需重新下载。");
        row("安装全部可用模型","","逐个校验并跳过已安装的模型，最多约 491 MB。",()->chooseModel(0));
        row("清理模型","管理","可单独删除模型或清空未完成的下载，保留已导出的音频。",this::manage);
    }
    void manage(){
        ArrayList<Integer> ids=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
        for(int i=1;i<Catalog.MODELS.length;i++){
            Catalog.Asset f=Catalog.MODELS[i];long size=f.file(a).length()+f.partial(a);
            if(size>0){ids.add(i);labels.add(Catalog.name(i)+"   "+Catalog.mb(size)+(f.exists(a)?"":" · 未完成"));}
        }
        if(ids.isEmpty()){a.toast("没有可清理的模型");return;}
        new AlertDialog.Builder(a).setTitle("选择要移除的模型").setItems(labels.toArray(new String[0]),(d,i)->remove(ids.get(i))).show();
    }
    void remove(int id){
        if(Downloads.active>=0||a.busy()){a.toast("请先暂停下载或等待任务完成");return;}
        new AlertDialog.Builder(a).setTitle("移除"+Catalog.name(id)+"？").setMessage("可随时重新下载。移除正在使用的模型会切换到内置快速模型。")
                .setNegativeButton("取消",null).setPositiveButton("移除",(d,k)->{Catalog.remove(a,id);Downloads.status="";a.refresh();}).show();
    }
    void chooseModel(int id){
        if(Downloads.active>=0&&id>0&&Catalog.ready(a,id)){a.toast("请先暂停当前下载");return;}
        boolean ready=id>0&&Catalog.ready(a,id);
        String name=id==0?"全部可用模型":Catalog.name(id);
        boolean extra=id==5||id==8,on=id==5?o.output==3:id==8?p.getBoolean("dereverb",false):o.model==id;
        if(ready){
            new AlertDialog.Builder(a).setTitle(name).setItems(new String[]{extra?(on?"关闭":"启用"):"使用此模型","移除模型"},(d,k)->{
                if(k==1){remove(id);return;}
                if(id==5&&on)setting("output").putInt("output",0).apply();
                else if(id==8&&on)setting("dereverb").putBoolean("dereverb",false).apply();
                else Models.select(a,id);
                if(extra)a.refresh();else a.backPage();
            }).show();return;
        }
        boolean partial=id>0&&Catalog.MODELS[id].part(a).length()>0;
        String[] items={id==0?"全部下载":(partial?"继续下载":"下载并启用")+" · "+Catalog.mb(Math.max(0,Catalog.MODELS[id].size-Catalog.MODELS[id].partial(a))),"从本地文件导入"};
        new AlertDialog.Builder(a).setTitle(name).setItems(items,(d,k)->{
            if(k==0){MobileTasks.queue(a,id,id!=0);}
            else{
                p.edit().putInt("importId",id).apply();
                try{a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),71);}
                catch(RuntimeException ex){a.toast("无法打开文件选择器");}
            }
        }).show();
    }
    void model(int id,String name,String desc){
        if(id>0&&Control.hidden(a,id)&&!Catalog.ready(a,id))return;
        boolean ok=id!=4||Catalog.npu(),ready=Catalog.ready(a,id);
        boolean on=id==5?o.output==3:id==8?p.getBoolean("dereverb",false):id==o.model;
        String state=!ok?"需骁龙设备":ready?(on?"使用中":"已安装"):Models.downloading==id?"下载中":
                (Catalog.MODELS[id].part(a).length()>0?"续传 ":"下载 ")+Catalog.mb(Math.max(0,Catalog.MODELS[id].size-Catalog.MODELS[id].partial(a)));
        if(!p.getBoolean("expert",false)&&ok){
            String[] simple={"内置，无需联网。适合先试听一段。","试着保留更多伴奏细节。","长录音优先，处理更快。","尝试减少人声与伴奏串音。仅限非商业用途。","优先使用骁龙芯片加速，失败自动回到 CPU。限非商业用途。","保留独立的主唱、和声与伴奏。","想做伴奏时优先尝试。","想保留清晰人声时优先尝试。","减少人声的房间回声。"};
            desc=simple[id];
        }
        row(name,state,desc,ok?()->{
            if(id==0){Models.select(a,id);a.backPage();}
            else chooseModel(id);
        }:null);
    }
    void updates(){
        Catalog.Asset pkg=Updates.available(a);
        title("软件更新","UVR 分轨  v"+Updates.VERSION+"   ·   GitHub 正式版");
        String extra=Control.get(a).optString("releaseNote");
        if(!extra.isEmpty())title("版本提示",extra);
        long last=p.getLong("checked",0);
        String detail=last==0?"检查正式版本与公告":("上次成功  "+new java.text.SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(new Date(last))+" · "+p.getString("checkedVia","GitHub"));
        row(Updates.message.isEmpty()?(pkg==null?"检查新版本":"有可用更新"):Updates.message,"立即检查",
                pkg!=null?detail+"\n"+p.getString("changes",""):detail,()->{Updates.check(a,true,null);a.refresh();});
        transfer();
        if(pkg!=null&&Downloads.active<0){
            boolean saved=pkg.exists(a);
            Catalog.Asset patch=Updates.patch(a,pkg),item=patch==null?pkg:patch;
            String label=item.part(a).length()>0?"继续下载":patch==null?"下载更新":"增量更新";
            ui.add(root,ui.button(saved?"安装更新":label+" · "+Catalog.mb(item.size),null,FILL,WHITE,v->{
                if(saved)Updates.install(a);
                else {MobileTasks.queue(a,-1,false);}
            }),14);
            if(!saved&&patch!=null)row("改用完整包",Catalog.mb(pkg.size),"只在增量包无法使用时选择。",()->{
                MobileTasks.queue(a,-2,false);
            });
        }
        boolean direct=PrivateLine.get(a)!=null;
        row("个人专线",direct?"已启用":"输入激活码",direct?
                "自动模式优先使用个人专线。连接失败时自动尝试公开线路。":
                "可选功能。无需激活即可下载模型和安装公开更新。",()->PrivateLine.edit(a,a::refresh,false));
        row("清理更新缓存","","删除安装包和未完成的补丁，不影响模型或音频。",()->{
            if(Downloads.active>=0){a.toast("请先暂停下载");return;}
            new AlertDialog.Builder(a).setTitle("清理更新缓存？").setNegativeButton("取消",null)
                .setPositiveButton("清理",(d,k)->{long size=Downloads.prune(a,null,true);Downloads.status="";a.refresh();a.toast("已释放 "+Catalog.mb(size));}).show();
        });
        option("更新线路","route",new String[]{"自动","备用线路","GitHub 直连"},null,p.getInt("route",0),
                "仅上一正式版使用增量包，跨版本直接下载完整包。自动模式查询可用的专线、GitHub 和备用源。网络受限可选备用线路，经 jsDelivr、gh-proxy.com 或 ghproxy.net 读取公开文件。音频始终留在本机。");
        speed();
        toggle("后台自动检查","auto",true,"连接网络时约每 12 小时检查一次版本和公告。时间由系统调度。");
        toggle("Wi-Fi 自动下载","wifi",false,"发现新版且当前为非计费 Wi-Fi 时开始下载。安装需在系统界面确认。");
        String msg=Updates.bulletin(p);
        title(NoticeCodec.label(p.getInt("newsKind",0)),msg.isEmpty()?"暂无公告":msg);
        toggle("首页显示公告","announcements",true,"关闭后仍可在此处查看公告。");
        row("查看 GitHub 发布页","","网络受限时可在浏览器中下载。",()->{
            try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+Catalog.REPO+"/releases")));}
            catch(RuntimeException ex){a.toast("无法打开浏览器");}
        });
    }
}
