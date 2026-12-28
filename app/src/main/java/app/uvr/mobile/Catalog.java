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
        Asset(String base,String name,long size,String hash){
            this.name=name;this.size=size;this.hash=hash;url=base+name;
        }
        File file(Context c){return new File(c.getFilesDir(),name);}
        File part(Context c){return new File(c.getFilesDir(),name+".part");}
        boolean exists(Context c){return file(c).length()==size;}
    }
    static final Asset LIGHT=new Asset("","nvs-m-v1.pte",26636672,"ec4d847ff9dd4ec3f5d56d9dcb8f80bfca0de9ff04e52a5d8a39749a9a28e756");
    static final Asset ULTRA=new Asset("","nvs-p-v5.pte",109215552,"a2237ef7d292945c6da89a76433feba6029e7d1e0f925a2eeb1472e68ae4dfa2");
    static final Asset NPU=new Asset("","nvs-p-v5-f16.gguf",210359392,"e2894285c4dac46c714327d459d4bbaa4bd295bf8c517c4e1ec019ffc67d1091");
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
    static boolean ready(Context c,int id){return id>=0 && id<Options.NAMES.length && (id!=4||npu());}

    // ExecuTorch and GGUF open paths. Materialize a verified, read-only local
    // copy on first use. MDX weights are read from the APK without a copy.
    static synchronized String stage(Context c,Asset a)throws IOException {
        File dest=a.file(c);
        if(dest.exists()){
            if(a.exists(c)&&!dest.canWrite())return dest.getPath();
            if(a.exists(c)){
                try{Downloads.verify(a,dest);if(dest.setReadOnly())return dest.getPath();}
                catch(IOException ignored){}
            }
            if(!dest.delete())throw new IOException("清理旧模型失败，请重试");
        }
        File temp=a.part(c);temp.delete();
        if(c.getFilesDir().getUsableSpace()<a.size+4194304)throw new IOException("可用空间不足，无法展开内置模型");
        try {
            try(InputStream in=c.getAssets().open(a.name);
                OutputStream out=new BufferedOutputStream(new FileOutputStream(temp))){
                byte[] b=new byte[131072];int n;
                while((n=in.read(b))!=-1)out.write(b,0,n);
            }
            Downloads.verify(a,temp);
            if(!temp.setReadOnly()||!temp.renameTo(dest))throw new IOException("无法准备内置模型");
        }finally{temp.delete();}
        return dest.getPath();
    }
}
