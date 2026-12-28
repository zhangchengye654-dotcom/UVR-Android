package app.uvr.mobile;

import android.content.*;
import android.net.Uri;
import org.json.*;
import java.util.*;

final class TrackPair {
    final String name,mode,format,path,backend;
    final String[] labels;
    final Uri[] tracks,backup;
    final long duration,elapsed,date,bytes;
    final int clip;
    TrackPair(String name,String mode,String format,String path,String backend,String[] labels,
            Uri[] tracks,Uri[] backup,long duration,long elapsed,long date,long bytes,int clip) {
        this.name=name;this.mode=mode;this.format=format;this.path=path;this.backend=backend;
        this.labels=labels;this.tracks=tracks;this.backup=backup;this.duration=duration;this.elapsed=elapsed;
        this.date=date;this.bytes=bytes;this.clip=clip;
    }
    static SharedPreferences prefs(Context c) {return c.getSharedPreferences("records",0);}
    private static Uri[] uris(JSONArray a)throws JSONException{
        Uri[] out=new Uri[a.length()];
        for(int i=0;i<out.length;i++)out[i]=Uri.parse(a.getString(i));
        return out;
    }
    static List<TrackPair> recent(Context c) {
        ArrayList<TrackPair> items=new ArrayList<>();
        try {
            JSONArray a=new JSONArray(prefs(c).getString("recent","[]"));
            for(int i=0;i<a.length();++i){
                JSONObject x=a.getJSONObject(i);
                String name=x.getString("name");
                long ms=x.getLong("duration"),elapsed=x.getLong("elapsed"),date=x.getLong("date");
                if(!x.has("tracks")){
                    items.add(new TrackPair(name,x.getBoolean("hq")?"高质量":"快速","WAV","Music/UVR","CPU",
                        new String[]{"人声","伴奏"},new Uri[]{Uri.parse(x.getString("v")),Uri.parse(x.getString("m"))},
                        new Uri[0],ms,elapsed,date,0,-1));continue;
                }
                JSONArray l=x.getJSONArray("labels");String[] names=new String[l.length()];
                for(int k=0;k<names.length;k++)names[k]=l.getString(k);
                items.add(new TrackPair(name,x.getString("mode"),x.getString("format"),x.getString("path"),
                    x.getString("backend"),names,uris(x.getJSONArray("tracks")),uris(x.getJSONArray("backup")),
                    ms,elapsed,date,x.getLong("bytes"),x.optInt("clip",-1)));
            }
        }catch(JSONException ignored){}
        return items;
    }
    private static JSONArray array(Object[] src){
        JSONArray out=new JSONArray();for(Object o:src)out.put(o.toString());return out;
    }
    void save(Context c) {
        try{
            JSONArray list=new JSONArray();
            list.put(new JSONObject().put("name",name).put("mode",mode).put("format",format)
                    .put("path",path).put("backend",backend).put("labels",array(labels))
                    .put("tracks",array(tracks)).put("backup",array(backup)).put("duration",duration)
                    .put("elapsed",elapsed).put("date",date).put("bytes",bytes).put("clip",clip));
            JSONArray old=new JSONArray(prefs(c).getString("recent","[]"));
            for(int i=0;i<Math.min(old.length(),29);i++)list.put(old.get(i));
            prefs(c).edit().putString("recent",list.toString()).apply();
        }catch(JSONException ignored){}
    }
}
