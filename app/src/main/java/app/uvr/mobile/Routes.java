package app.uvr.mobile;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Public release assets only. Never proxy a user's URL or an authenticated request. */
public final class Routes {
    public static final String ROOT="https://github.com/zhangchengye654-dotcom/UVR-Android/releases/download/";
    public static final String A="https://gh-proxy.com/",B="https://ghproxy.net/";
    public static final String TEST=ROOT+"v2.2.0/UVR-Android-2.2.0-universal.apk";
    public static SharedPreferences prefs(Context c){return c.getSharedPreferences("records",0);}
    public static String prefix(String s)throws IOException{
        s=s.trim();
        if(!s.endsWith("/"))s+="/";
        URL u=new URL(s);
        if(!s.matches("https://[a-zA-Z0-9.-]+(/[a-zA-Z0-9._~-]+)*/")||!u.getHost().matches("(?i)[a-z0-9.-]+\\.[a-z]{2,}")||s.length()>180)
            throw new IOException("请输入 HTTPS 代理前缀，以 / 结尾");
        return s;
    }
    static List<String> all(Context c,int mode,boolean models){
        LinkedHashSet<String> list=new LinkedHashSet<>();
        if(models&&mode>=1&&mode<=3)return Arrays.asList(mode==1?A:mode==2?B:"");
        if(!models&&mode==2)return Arrays.asList("");
        String local=prefs(c).getString("extraRoutes","");
        String remote=prefs(c).getString("remoteRoutes","");
        for(String line:(local+"\n"+remote).split("\n")){
            if(!line.isEmpty()&&list.size()<6)try{list.add(prefix(line));}catch(Exception ignored){}
        }
        list.add(A);list.add(B);
        if(!models&&mode==1)return new ArrayList<>(list);
        list.add("");
        return new ArrayList<>(list);
    }
    static List<String> publicLines(Context c){
        List<String> available=all(c,0,true);
        String selected=prefs(c).getString("publicRoute","auto");
        if(available.contains(selected))return Arrays.asList(selected);
        return available;
    }
    static String label(String prefix){
        if(prefix.equals(""))return "GitHub";
        return prefix.equals(A)?"备用 1":prefix.equals(B)?"备用 2":Uri.parse(prefix).getHost();
    }
    static boolean wifi(Context c){
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities cap=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return cap!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
    static void check(URL u)throws IOException{
        if(!"https".equalsIgnoreCase(u.getProtocol())||u.getUserInfo()!=null||u.getHost().isEmpty()
              ||u.getPort()==0||u.getPort()>65535)throw new IOException("只支持 HTTPS 直链");
        for(InetAddress ip:InetAddress.getAllByName(u.getHost())){
            if(ip.isLoopbackAddress()||ip.isAnyLocalAddress()||ip.isLinkLocalAddress()||ip.isSiteLocalAddress()
                    ||ip.isMulticastAddress()||ip instanceof Inet6Address&&(ip.getAddress()[0]&254)==252)
                throw new IOException("请选择公网文件直链");
        }
    }
    static HttpURLConnection open(String url,long first,long last,boolean probe,String validator)throws IOException{
        URL u=new URL(url);
        for(int redirect=0;redirect<7;redirect++){
            check(u);
            HttpURLConnection h=(HttpURLConnection)u.openConnection();
            h.setUseCaches(false);h.setInstanceFollowRedirects(false);
            h.setRequestProperty("Accept-Encoding","identity");
            h.setRequestProperty("User-Agent","UVR-Transfer/2.3");
            h.setConnectTimeout(probe?3200:6700);h.setReadTimeout(probe?4000:12500);
            if(first>=0)h.setRequestProperty("Range","bytes="+first+"-"+last);
            if(validator!=null)h.setRequestProperty("If-Range",validator);
            int code;
            try{code=h.getResponseCode();}catch(IOException e){h.disconnect();throw e;}
            if(code==200||code==206)return h;
            String target=h.getHeaderField("Location");h.disconnect();
            if(code<300||code>=400||target==null)throw new IOException("服务器返回 HTTP "+code);
            u=new URL(u,target);
        }
        throw new IOException("下载跳转次数过多");
    }
    static long probe(String url,long size)throws IOException{
        long begin=SystemClock.elapsedRealtime();
        int len=size<0?1:(int)Math.min(size,98304);
        HttpURLConnection h=open(url,0,len-1,true,null);
        try{
            String range=h.getHeaderField("Content-Range");
            if(h.getResponseCode()!=206||range==null||(size<0?!range.matches("bytes 0-0/[0-9]{1,12}"):
                    !("bytes 0-"+(len-1)+"/"+size).equals(range)))throw new IOException();
            try(DataInputStream in=new DataInputStream(h.getInputStream())){in.readFully(new byte[len]);}
            return Math.max(1,SystemClock.elapsedRealtime()-begin);
        }finally{h.disconnect();}
    }
    static final ExecutorService POOL=Executors.newFixedThreadPool(6);
    static List<String> rank(Context c,List<String> base,String url,long size,boolean test)throws IOException{
        if(!test&&(base.size()==1||size>=0&&size<131072))return base;
        CompletionService<String> queue=new ExecutorCompletionService<>(POOL);
        for(String line:base)queue.submit(()->{
            try{
                long ms=probe(line+url,size);
                if(size>0)prefs(c).edit().putLong("ping:"+line,ms).apply();
                return line;
            }catch(Exception e){if(size>0)prefs(c).edit().putLong("ping:"+line,-1).apply();throw e;}
        });
        LinkedHashSet<String> ordered=new LinkedHashSet<>();
        long until=SystemClock.elapsedRealtime()+(test?8000:4600);
        for(int i=0;i<base.size();i++){
            try{
                Future<String> f=queue.poll(Math.max(0,until-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
                if(f==null)break;
                ordered.add(f.get());
                if(!test)until=Math.min(until,SystemClock.elapsedRealtime()+180);
            }catch(ExecutionException ignored){}catch(InterruptedException ex){throw new InterruptedIOException();}
        }
        ordered.addAll(base);
        return new ArrayList<>(ordered);
    }
}
