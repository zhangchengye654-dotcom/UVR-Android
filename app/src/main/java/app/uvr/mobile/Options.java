package app.uvr.mobile;

import android.content.*;
import java.util.*;

final class Options {
    static final String[] NAMES={"快速","高质量","极速轻量","Ultra","骁龙 NPU","KARA","Inst HQ 5","Voc FT"};
    static final String[] DETAIL={"关闭","伴奏保真","精细融合"};
    static final int GUIDE=1;
    // The upper bits distinguish preview variants without adding fake model IDs
    // to the download catalog, installed-model list or benchmark.
    static int choice(int id,int level){return id|(level<<4);}
    static int idOf(int code){return code&15;}
    static int levelOf(int code){return code>>4;}
    static boolean canGuide(int id){return id==3||id==4;}
    static String title(int code){
        int level=levelOf(code);
        return NAMES[idOf(code)]+(level>0?" · "+DETAIL[level]:"");
    }
    static int codeOf(String title){
        for(int id=0;id<NAMES.length;id++)if(id!=5){
            for(int level=0;level<=(canGuide(id)?2:1);level++)
                if(title(choice(id,level)).equals(title))return choice(id,level);
        }
        return -1;
    }
    static final String[] OUTPUT={"人声 + 伴奏","仅人声","仅伴奏","主唱 + 和声 + 伴奏"};
    static final String[] EXT={"m4a","wav","flac","mp3"};
    static final String[] MIME={"audio/mp4","audio/wav","audio/flac","audio/mpeg"};
    static final String[] FOLDER={"Music/UVR","Music/UVR/分轨","Music/UVR/练习","Music/UVR/导出"};
    final int model,output,codec,kbps,gpu,threads,segment,overlap,folder,detail;
    final boolean keep,denoise,normalize,stamp,ensemble,dereverb;
    final String path;
    Options(Context c){this(c,-1);}
    Options(Context c,int forced) {
        SharedPreferences p=TrackPair.prefs(c);
        int id=forced>=0?idOf(forced):p.getInt("model",2);
        model=Catalog.ready(c,id)&&id!=5?id:0;
        int o=forced>=0?0:p.getInt("output",0);
        output=o;
        dereverb=forced<0&&o!=2&&p.getBoolean("dereverb",false);
        codec=p.getInt("codec",0);
        kbps=p.getInt("kbps",192);
        gpu=p.getInt("gpu",0);
        int cpu=p.getInt("threads",0);
        threads=cpu==0&&p.getBoolean("charging",false)&&c.getSystemService(android.os.BatteryManager.class).isCharging()?Math.min(4,Runtime.getRuntime().availableProcessors()):cpu;
        segment=p.getInt("segment",0);
        overlap=p.getInt("overlap",0);
        folder=p.getInt("folder",0);
        path=FOLDER[folder];
        keep=lossy() && p.getBoolean("keep",false);
        denoise=p.getBoolean("denoise",false);
        normalize=p.getBoolean("normalize",false);
        int level=forced>=0?levelOf(forced):p.getInt("detail",0);
        detail=o==1||level<1||level>2?0:level==2&&!canGuide(model)?1:level;
        ensemble=forced<0&&level==0&&p.getBoolean("ensemble",false);
        stamp=p.getBoolean("stamp",false);
    }
    String name(){return title(choice(model,detail));}
    String signature(){
        String base=Arrays.asList(model,output,threads,gpu,segment,denoise,overlap,ensemble,dereverb).toString();
        return detail==0?base:base+"-detail"+detail;
    }
    boolean lossy(){return codec==0||codec==3;}
    int count() {return output==0?2:output==3?3:1;}
    String type(){return codec==0?"M4A · "+kbps+" kbps":codec==3?"MP3 · "+kbps+" kbps":codec==1?"WAV":"FLAC";}
    String summary(){return type()+(keep?" + WAV":"");}
    String estimate(long ms,boolean wav) {
        double seconds=(ms<=0?60000:ms)/1000.;
        double bytes=seconds*count()*((lossy()?kbps*125:176400)+(wav && lossy()?176400:0));
        return (codec==2?"上限约 ":"约 ")+String.format(Locale.ROOT,"%.1f MB",bytes/1000000)+(ms<=0?"/分钟":"");
    }
}
