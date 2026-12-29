package app.uvr.mobile;
import android.content.*;
import java.io.*;
import java.util.*;
import org.json.*;
import static app.uvr.mobile.Catalog.*;
import static app.uvr.mobile.Downloads.*;

/** Model packs are standalone release assets. Immutable legacy offsets remain a last resort. */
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
        String url=model?Routes.ROOT+"v2.3.0/"+a.name:a.url;
        JSONArray parts=null;
        if(model)try(BufferedReader b=new BufferedReader(new InputStreamReader(c.getAssets().open("model-blocks.json"),"UTF-8"))){
            StringBuilder json=new StringBuilder();String line;
            while((line=b.readLine())!=null)json.append(line);
            JSONObject info=new JSONObject(json.toString()).getJSONObject(a.name);
            if(a.hash.equals(info.optString("sha256")))parts=info.getJSONArray("parts");
        }catch(JSONException e){throw new IOException("模型清单格式异常",e);}
        for(int attempt=0;attempt<(model?2:1);attempt++){
            Pipe task=new Pipe(c,attempt==0?url:a.url,tmp,a.size,a.hash,()->paused,s->status=label+" · "+s);
            task.lines=lines;
            if(attempt==1){task.offset=a.offset;task.container=537715905L;status="正在尝试旧版资源库";}
            try{
                task.transfer(parts);
                status="正在校验 · "+label;
                try{verify(a,tmp);}catch(IOException e){tmp.delete();RangeTransfer.map(tmp).delete();throw e;}
                break;
            }catch(IOException e){
                task.guard();
                if(!model||attempt>0||"可用空间不足".equals(e.getMessage()))throw e;
            }
        }
        if(model&&!tmp.setReadOnly())throw new IOException("无法保护模型文件");
        if(!tmp.renameTo(a.file(c)))throw new IOException("文件保存失败");
        RangeTransfer.map(tmp).delete();
    }
}
