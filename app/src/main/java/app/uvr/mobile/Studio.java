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
    void toggle(String text,String key,boolean def,String detail){
        LinearLayout box=ui.white(root,10);ui.pad(box,16,12);
        LinearLayout bar=ui.add(box,ui.row(),0);
        ui.flex(bar,ui.txt(text,16,INK,true));
        Switch sw=ui.add(bar,new Switch(a),W,W,0);
        sw.setChecked(p.getBoolean(key,def));sw.setContentDescription(text);
        sw.setOnCheckedChangeListener((v,enabled)->{
            p.edit().putBoolean(key,enabled).apply();
            if(key.equals("auto"))Updates.schedule(a);
            a.refresh();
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
            p.edit().putInt(key,values==null?id:values[id]).apply();
            if(key.equals("theme")||key.equals("accent"))a.recreate();else a.refresh();
        }));
    }
    void page(int page,long ms) {
        o=new Options(a);duration=ms;transfer=null;
        switch(page){
            case 1:
                title("设置",null);
                row("导出设置",o.summary(),"格式、音轨、无损副本和保存位置",()->a.page(3));
                row("内置模型",Options.NAMES[o.model],"极速轻量、Ultra、骁龙、UVR 和三轨分离",()->a.page(2));
                row("专业参数",o.gpu==0?"CPU":o.gpu==1?"自动测速":"GPU","加速方式、重叠、降噪和归一化",()->a.page(4));
                row("软件更新",Updates.available(a)==null?"v"+Updates.VERSION:"有新版本","GitHub 自动检查、公告和下载",()->a.page(5));
                title("个性化",null);
                option("外观","theme",new String[]{"跟随系统","浅色","深色"},null,p.getInt("theme",0),null);
                option("强调色","accent",new String[]{"薄荷绿","海湾蓝"},null,p.getInt("accent",0),null);
                toggle("完成后振动","vibrate",false,"所有任务结束时短振一次。");
                toggle("紧凑首页","dense",p.getBoolean("compact",false),"缩小首页波形，把更多空间留给设置。");
                row("关于与许可","","音频只在本机处理",a::about);
                break;
            case 2:models();break;
            case 3:output();break;
            case 4:advanced();break;
            case 5:updates();break;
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
                "仅用于 MDX-Net、去混响与三轨第二步。自动测速在第一段对比 CPU 和 GPU，首次加载稍慢。数值异常或内存紧张时使用 CPU。");
        option("CPU 线程","threads",new String[]{"自动","1 · 低功耗","2","3","4","6"},
                new int[]{0,1,2,3,4,6},o.threads,"线程太多容易发热降频。轻量模型默认 2 线程，Ultra 默认 3 线程。");
        option("分段长度","segment",new String[]{"自适应","64 帧","96 帧","128 帧","192 帧","256 帧"},
                new int[]{0,64,96,128,192,256},o.segment,"MDX 每次处理的上下文长度。长分段可能减少断续感，但会占用更多内存。移动模型的窗口固定。");
        option("分段重叠","overlap",new String[]{"模型默认","10%","25%","50%"},
                new int[]{0,10,25,50},o.overlap,"相邻片段重复处理并交叉淡化。较高重叠可改善接缝，耗时也会增加。");
        toggle("MDX 双向降噪","denoise",false,"正反极性各推理一次再平均，可能减少电子杂音，耗时接近翻倍。仅作用于 MDX。");
        toggle("双模型融合","ensemble",false,"主模型占 75%，辅助模型占 25%。快速模式搭配 HQ 3，其余搭配 MDX-Net 1。可对比残留和音色，需多跑一次分离。");
        toggle("人声去混响","dereverb",false,"使用 Reverb HQ 处理人声拖尾，仅保存伴奏时跳过。");
        toggle("峰值归一化","normalize",false,"各轨单独调整到约 −1 dB，最多放大 4 倍。混音还原时建议关闭。");
        row("恢复专业参数默认值","","保留模型选择和导出文件。",()->{
            p.edit().remove("gpu").remove("threads").remove("segment").remove("overlap").remove("denoise").remove("ensemble").remove("dereverb").remove("normalize").apply();
            a.refresh();
        });
    }
    void transfer(){
        if(Downloads.active>=0){
            LinearLayout box=ui.white(root,10);ui.pad(box,16,13);
            transfer=ui.add(box,ui.txt(Downloads.status,15,GREEN,true),0);
            ui.add(box,ui.button("暂停下载",null,CARD,GREEN,v->Downloads.pause()),10);
        }else if(!Downloads.status.isEmpty())ui.add(root,ui.txt(Downloads.status,14,GREEN,true),12);
    }
    void models(){
        title("内置模型","所有模型随安装包提供。点击切换，离线可用。");
        model(2,"极速轻量","Standard · 手机 CPU，优先速度和续航，适合长音频。");
        model(3,"Ultra","RoFormer · 手机 CPU，适合对比人声残留和细节，限非商业用途。");
        model(4,"骁龙 NPU",Catalog.npu()?
                "Ultra FP16 · "+Catalog.soc()+"，试验性加速，驱动不可用时转 CPU。限非商业用途。"+p.getString("npuStatus",""):
                "Ultra FP16 · 当前设备未匹配骁龙运行条件，可选上方的 Ultra。");
        title("MDX-Net","可在专业参数中开启 Vulkan 自动测速。");
        model(6,"Inst HQ 5","伴奏优先 · 适合去人声，对比 HQ 3 的乐器细节。");
        model(7,"Voc FT","人声优先 · 尝试提取主唱、减少乐器串入。");
        model(0,"快速","MDX-Net 1 · 适合短片段和低内存设备。");
        model(1,"高质量","Inst HQ 3 · 保留旧版伴奏模型。");
        title("额外处理","开启后会增加一次推理，建议先试听。");
        row("三轨分离 · KARA",o.output==3?"已启用":"启用","先提取人声，再拆分主唱与和声。和声轨可能含有残留。",()->{
            p.edit().putInt("output",o.output==3?0:3).apply();a.refresh();
        });
        toggle("人声去混响","dereverb",false,"Reverb HQ · 减少人声拖尾，可能同时削弱气声。仅保存伴奏时跳过。");
    }
    void model(int id,String name,String desc){
        boolean ok=Catalog.ready(a,id);
        row(name,!ok?"需骁龙设备":id==o.model?"使用中":"内置",desc,ok?()->{
            p.edit().putInt("model",id).apply();a.backPage();
        }:null);
    }
    void updates(){
        Catalog.Asset pkg=Updates.available(a);
        title("软件更新","UVR 分轨  v"+Updates.VERSION+"   ·   GitHub 正式版");
        long last=p.getLong("checked",0);
        String detail=last==0?"检查正式版本与公告":("上次成功  "+new java.text.SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(new Date(last))+" · "+p.getString("checkedVia","GitHub"));
        row(Updates.message.isEmpty()?(pkg==null?"检查新版本":"有可用更新"):Updates.message,"立即检查",
                pkg!=null?detail+"\n"+p.getString("changes",""):detail,()->{Updates.check(a,true,null);a.refresh();});
        transfer();
        if(pkg!=null&&Downloads.active<0){
            boolean saved=pkg.exists(a);
            ui.add(root,ui.button(saved?"安装更新":(pkg.part(a).length()>0?"继续下载 · ":"下载更新 · ")+((pkg.size+999999)/1000000)+" MB",null,FILL,WHITE,v->{
                if(saved)Updates.install(a);
                else {Downloads.start(a,pkg,null);a.refresh();}
            }),14);
        }
        option("更新线路","route",new String[]{"自动","备用线路","GitHub 直连"},null,p.getInt("route",0),
                "自动模式同时查询 GitHub 与备用源。网络受限可选备用线路，经 jsDelivr、gh-proxy.com 或 ghproxy.net 读取公开文件。音频始终留在本机。");
        toggle("后台自动检查","auto",true,"连接网络时约每 12 小时检查一次版本和公告。时间由系统调度。");
        toggle("Wi-Fi 自动下载","wifi",false,"发现新版且当前为非计费 Wi-Fi 时开始下载。安装需在系统界面确认。");
        String msg=p.getString("bulletin","");
        title("公告",msg.isEmpty()?"暂无公告":msg);
        toggle("首页显示公告","announcements",true,"关闭后仍可在此处查看公告。");
        row("查看 GitHub 发布页","","网络受限时可在浏览器中下载。",()->{
            try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+Catalog.REPO+"/releases")));}
            catch(RuntimeException ex){a.toast("无法打开浏览器");}
        });
    }
}
