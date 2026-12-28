package app.uvr.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

final class TrackPair {
    final String name;
    final Uri vocal,music;
    final boolean hq;
    final long duration,elapsed,date;

    TrackPair(String name, Uri v, Uri m, boolean hq, long duration, long elapsed, long date) {
        this.name=name; vocal=v; music=m; this.hq=hq;
        this.duration=duration; this.elapsed=elapsed; this.date=date;
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("records",0); }

    static List<TrackPair> recent(Context c) {
        ArrayList<TrackPair> items=new ArrayList<>();
        try {
            JSONArray a=new JSONArray(prefs(c).getString("recent","[]"));
            for (int i=0;i<a.length();++i) {
                JSONObject x=a.getJSONObject(i);
                items.add(new TrackPair(x.getString("name"),Uri.parse(x.getString("v")),
                        Uri.parse(x.getString("m")),x.getBoolean("hq"),x.getLong("duration"),
                        x.getLong("elapsed"),x.getLong("date")));
            }
        } catch (Exception ignored) {}
        return items;
    }

    void save(Context c) {
        try {
            JSONArray list=new JSONArray();
            list.put(new JSONObject().put("name",name).put("v",vocal.toString()).put("m",music.toString())
                    .put("hq",hq).put("duration",duration).put("elapsed",elapsed).put("date",date));
            JSONArray old=new JSONArray(prefs(c).getString("recent","[]"));
            for(int i=0;i<Math.min(old.length(),29);i++) list.put(old.get(i));
            prefs(c).edit().putString("recent",list.toString()).apply();
        } catch (Exception ignored) {}
    }
}
