package app.uvr.mobile;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

final class Personal {
    static final String[] colors={"薄荷绿","海湾蓝","暮光紫","落日橙","玫瑰红"};
    static final int[] accent={0xff006c59,0xff215aa4,0xff664699,0xffa34a22,0xff96375d};
    static final int[] dark={0xff103d3a,0xff102e56,0xff372552,0xff55280f,0xff542138};
    static final int[] mint={0xff90f2cd,0xffadd9ff,0xffdfcaff,0xffffd0a5,0xffffc3d8};
    static int color(Context c){return Math.max(0,Math.min(4,Routes.prefs(c).getInt("accent",Control.get(c).optInt("accent"))));}
    static void background(Activity a,FrameLayout root){
        SharedPreferences p=Routes.prefs(a);String path=p.getString("wall","");
        if(path.isEmpty())return;
        try{
            ImageView img=new ImageView(a);img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.getContentResolver(),Uri.parse(path)),(decoder,info,source)->{
                int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                decoder.setTargetSampleSize(Math.max(1,(Math.max(w,h)+1799)/1800));
            });
            img.setImageBitmap(b);img.setAlpha(p.getInt("opacity",35)/100f);
            if(Build.VERSION.SDK_INT>=31&&p.getBoolean("blur",true))img.setRenderEffect(RenderEffect.createBlurEffect(18,18,Shader.TileMode.CLAMP));
            root.addView(img,new FrameLayout.LayoutParams(-1,-1));
        }catch(Exception|OutOfMemoryError ignored){}
    }
    static void icon(Activity a,int id){
        PackageManager pm=a.getPackageManager();String[] names={"Original","Ocean","Plum"};
        for(int i=-1;i<3;i++){
            int k=i<0?id:i;if(i>=0&&k==id)continue;
            pm.setComponentEnabledSetting(new ComponentName(a,a.getPackageName()+"."+names[k]),
                i<0?PackageManager.COMPONENT_ENABLED_STATE_ENABLED:PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        }
        Routes.prefs(a).edit().putInt("icon",id).apply();
    }
    static final String[] bools={"expert","dense","blur","thermal","vibrate","denoise","ensemble","normalize","dereverb","stamp","keep","minimal","charging","announcements"};
    static final String[] keys={"model","output","codec","folder","kbps","gpu","overlap","segment","threads","detail","workers","theme","accent","wave","opacity","homeOrder"};
    static final int[][] legal={{0,1,2,3,4,6,7},{0,1,2,3},{0,1,2,3},{0,1,2,3},{96,128,160,192,256,320},{0,1,2},{0,10,25,50},{0,64,96,128,192,256},{0,1,2,3,4,6},{0,1,2},{0,1,2,4,6,8},{0,1,2},{0,1,2,3,4},{0,1,2},{20,35,50,70,90},{0,1,2}};
    static JSONObject pack(SharedPreferences p,boolean preset)throws Exception{
        JSONObject data=new JSONObject().put("uvr",1);
        Map<String,?> all=p.getAll();
        for(int i=0;i<(preset?10:keys.length);i++)data.put(keys[i],all.get(keys[i]));
        for(String key:bools)if(!preset||Arrays.asList("denoise","ensemble","normalize","dereverb","keep","stamp").contains(key))data.put(key,all.get(key));
        return data;
    }
    static void apply(SharedPreferences p,JSONObject data,boolean preset)throws Exception{
        if(data.getInt("uvr")!=1)throw new IOException();
        SharedPreferences.Editor e=p.edit().remove("presetName");
        for(int i=0;i<(preset?10:keys.length);i++){
            String key=keys[i];if(!data.has(key)){e.remove(key);continue;}
            int v=data.getInt(key);boolean ok=false;for(int n:legal[i])if(n==v)ok=true;
            if(!ok)throw new IOException();e.putInt(key,v);
        }
        for(String k:bools){
            if(preset&&!Arrays.asList("denoise","ensemble","normalize","dereverb","keep","stamp").contains(k))continue;
            if(data.has(k))e.putBoolean(k,data.getBoolean(k));else e.remove(k);
        }
        e.apply();
    }
    static void file(MainActivity a,int code,Uri uri){
        SharedPreferences p=Routes.prefs(a);
        try{
            if(code==80){
                a.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                p.edit().putString("wall",uri.toString()).apply();a.recreate();return;
            }
            if(code==81){
                try(OutputStream out=a.getContentResolver().openOutputStream(uri,"wt")){out.write(pack(p,false).toString(2).getBytes("UTF-8"));}
                a.toast("已导出设置");return;
            }
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=a.getContentResolver().openInputStream(uri)){
                byte[] b=new byte[2048];int n;while((n=in.read(b))!=-1){out.write(b,0,n);if(out.size()>16384)throw new IOException();}
            }
            JSONObject data=new JSONObject(out.toString("UTF-8"));
            new AlertDialog.Builder(a).setTitle("恢复设置？").setMessage("替换分离参数、外观和导出设置。保留现有音轨和模型。")
              .setNegativeButton("取消",null).setPositiveButton("恢复",(d,i)->{try{apply(p,data,false);a.recreate();}catch(Exception ex){a.toast("设置文件不匹配");}}).show();
        }catch(Exception e){a.toast("文件不可用或格式不受支持");}
    }
    static void pick(MainActivity a,int code){
        Intent i=new Intent(code==81?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(code==80?"image/*":code==81?"application/json":"*/*");
        if(code==81)i.putExtra(Intent.EXTRA_TITLE,"UVR-settings.json");
        try{a.startActivityForResult(i,code);}catch(Exception e){a.toast("无法打开文件选择器");}
    }
}
