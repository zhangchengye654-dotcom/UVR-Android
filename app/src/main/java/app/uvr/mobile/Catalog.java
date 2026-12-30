package app.uvr.mobile;

import android.content.*;
import android.os.Build;
import java.io.*;
import java.util.*;

final class Catalog {
    static final String REPO="zhangchengye654-dotcom/UVR-Android";
    static final String RELEASE="https://github.com/"+REPO+"/releases/download/";
    static final class Asset {
        final String url,name,hash;
        final long size;
        // v2.1.1 ZIP_STORED offset for local imports only. Downloads use individual files.
        final long offset;
        Asset(long start,String name,long size,String hash){
            offset=start;this.name=name;this.size=size;this.hash=hash;
            url=RELEASE+"v2.3.0/"+name;
        }
        Asset(String base,String name,long size,String hash){
            this.name=name;this.size=size;this.hash=hash;url=base+name;offset=-1;
        }
        File file(Context c){return new File(c.getFilesDir(),name);}
        File part(Context c){return new File(c.getFilesDir(),name+".part");}
        long partial(Context c){
            File f=part(c);
            if(!RangeTransfer.map(f).exists())return f.length();
            try{return new RangeTransfer(f,size,hash,new int[0],null,null,null).restore();}
            catch(IOException e){return 0;}
        }
        boolean exists(Context c){return file(c).length()==size;}
    }
    static final Asset LIGHT=new Asset(49171700L,"nvs-m-v1.pte",26636672,"ec4d847ff9dd4ec3f5d56d9dcb8f80bfca0de9ff04e52a5d8a39749a9a28e756");
    static final Asset ULTRA=new Asset(75808428L,"nvs-p-v5.pte",109215552,"a2237ef7d292945c6da89a76433feba6029e7d1e0f925a2eeb1472e68ae4dfa2");
    static final Asset NPU=new Asset(185024040L,"nvs-p-v5-f16.gguf",210359392,"e2894285c4dac46c714327d459d4bbaa4bd295bf8c517c4e1ec019ffc67d1091");
    static final Asset[] MODELS={null,
        new Asset(43132L,"hq.bin",33404444,"b734883007c2fa1537a6f0072353637b7fae4e2060839933b50b27097b24370a"),
        LIGHT,ULTRA,NPU,
        new Asset(395998968L,"kara.bin",14865180,"7747b1e51a8ea58b4f95e0cdd49795266859d88b5fdc1188d6fd1a0e2a0ede8b"),
        new Asset(410864200L,"hq5.bin",29562012,"0b74f43fc15f27f5b90c33cf46306c6af399603636ebf4fa861f7658de2a3448"),
        new Asset(440426264L,"vocft.bin",33404444,"f289ae6d85b7026e7e77d28946ce2dda4e0b96de019effdac857389fa2a91ed9"),
        new Asset(473830764L,"reverb.bin",33404444,"c6827553538d1b4726d66337c6371424a92977167df3b359bfb5891508f95832")};
    static String name(int id){return id==8?"人声去混响":id==5?"三轨分离":Options.NAMES[id];}
    static String mb(long bytes){return String.format(Locale.ROOT,"%.1f MB",bytes/1000000.);}
    static String soc(){return Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:"未知芯片";}
    static boolean npu(){
        if(Build.VERSION.SDK_INT<31||!"arm64-v8a".equals(Build.SUPPORTED_ABIS[0]))return false;
        String chip=soc().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");
        String model=Build.MODEL.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");
        return chip.matches(".*SM(8550|8650|8750|8850|8950|8975).*")||
                chip.contains("8EE6")||chip.contains("8ELITEGEN6")||
                model.contains("V2606A")||model.contains("I2607")||model.contains("IQOO16")||
                Build.SOC_MANUFACTURER.toLowerCase(Locale.ROOT).contains("qualcomm");
    }
    static boolean ready(Context c,int id){
        return id==0||id>0&&id<MODELS.length&&(id!=4||npu())&&MODELS[id].exists(c);
    }
    static int missing(Context c,Options o){
        if(o.output==3&&!ready(c,5))return 5;
        if(o.dereverb&&!ready(c,8))return 8;
        if((o.detail==2||o.ensemble&&o.model==0)&&!ready(c,Options.GUIDE))return Options.GUIDE;
        return 0;
    }
    static String stage(Context c,Asset a)throws IOException{
        if(!a.exists(c))throw new IOException("请先在模型管理中下载所需模型");
        File f=a.file(c);
        if(f.canWrite()){Downloads.verify(a,f);if(!f.setReadOnly())throw new IOException("无法设置模型权限");}
        return f.getPath();
    }
    static long space(Context c){
        long total=0;
        for(Asset a:MODELS)if(a!=null)total+=a.file(c).length()+a.partial(c);
        return total;
    }
    static void remove(Context c,int id){
        if(id<=0||id>=MODELS.length||Downloads.active>=0)return;
        SeparationService.trimModels();
        Asset a=MODELS[id];a.file(c).delete();a.part(c).delete();RangeTransfer.map(a.part(c)).delete();
        SharedPreferences p=TrackPair.prefs(c);
        SharedPreferences.Editor ed=p.edit().remove("presetName");
        if(p.getInt("model",2)==id)ed.putInt("model",0);
        if(p.getInt("detail",0)==2&&(id==Options.GUIDE||p.getInt("model",2)==id))ed.putInt("detail",1);
        if(id==5&&p.getInt("output",0)==3)ed.putInt("output",0);
        if(id==8)ed.putBoolean("dereverb",false);
        if(id==1&&p.getInt("model",2)==0)ed.putBoolean("ensemble",false);
        ed.apply();
    }
    static void prune(Context c){
        File[] files=c.getFilesDir().listFiles();if(files==null)return;
        Set<String> keep=new HashSet<>();
        for(Asset a:MODELS)if(a!=null){keep.add(a.name);keep.add(a.name+".part");keep.add(a.name+".part.ranges");}
        for(File f:files){
            String n=f.getName();
            if(n.matches("nvs-[pm]-v[0-9]+(-f16)?\\.(pte|gguf)(\\.part(\\.ranges)?)?")&&!keep.contains(n))f.delete();
        }
    }
}
