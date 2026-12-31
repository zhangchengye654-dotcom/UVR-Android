package app.uvr.mobile;
import android.content.*;
import java.io.*;
import java.util.*;
import org.json.*;
import static app.uvr.mobile.Catalog.*;
import static app.uvr.mobile.Downloads.*;

/** Model packs and app updates are independently verified release assets. */
final class FastDownload {
    final Asset a;final String label;
    static void cancel(){Pipe.abort();}
    FastDownload(Context c,Asset a,String label){this.a=a;this.label=label;}
    void fetch(Context c)throws IOException{
        File tmp=a.part(c);
        boolean model=a.offset>=0;
        int mode=TrackPair.prefs(c).getInt(model?"modelRoute":"route",0);
        Meter.reset(c,label,a.size);
        List<String> lines=Routes.all(c,mode,model);
        JSONArray parts=null;
        if(model)try(BufferedReader b=new BufferedReader(new InputStreamReader(c.getAssets().open("model-blocks.json"),"UTF-8"))){
            StringBuilder json=new StringBuilder();String line;
            while((line=b.readLine())!=null)json.append(line);
            JSONObject info=new JSONObject(json.toString()).getJSONObject(a.name);
            if(a.hash.equals(info.optString("sha256")))parts=info.getJSONArray("parts");
        }catch(JSONException e){throw new IOException("模型清单格式异常",e);}
        Pipe task=new Pipe(c,a.url,tmp,a.size,a.hash,()->paused,s->status=label+" · "+s);
        task.lines=lines;
        PrivateLine line=mode==0?PrivateLine.get(c):null;
        boolean delivered=false;
        if(line!=null&&(model||a.url.startsWith(Catalog.RELEASE))){
            String path=model?"models/"+a.name:"github/releases/"+a.url.substring(Catalog.RELEASE.length());
            Pipe direct=new Pipe(c,path,tmp,a.size,a.hash,()->paused,s->status=label+" · 专线 · "+s);
            direct.mirror=line;
            try{direct.transfer(parts);delivered=true;}
            catch(IOException failed){
                direct.guard();
                status=label+" · 专线不可用，切换公开线路";
            }
        }
        if(!delivered)task.transfer(parts);
        task.guard();
        status="正在校验 · "+label;
        try{verify(a,tmp);}catch(IOException e){tmp.delete();RangeTransfer.map(tmp).delete();throw e;}
        if(model&&!tmp.setReadOnly())throw new IOException("无法保护模型文件");
        if(!tmp.renameTo(a.file(c)))throw new IOException("文件保存失败");
        RangeTransfer.map(tmp).delete();
    }
}
