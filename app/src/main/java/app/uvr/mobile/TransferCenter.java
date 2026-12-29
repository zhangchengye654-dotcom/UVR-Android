package app.uvr.mobile;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

public final class TransferCenter extends Activity {
    final int green=0xff006958,ink=0xff153633,paper=0xfff4f8f6,light=0xffddf4ec,white=-1,muted=0xff55716d;
    LinearLayout body;ScrollView scroll;SharedPreferences p;
    TextView title,detail,percent;View graph;
    int revision=-1;
    Handler h=new Handler(Looper.getMainLooper());
    boolean active,resumed;
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;super.onPause();}
    int dp(float n){return Math.round(getResources().getDisplayMetrics().density*n);}
    LinearLayout box(boolean row){LinearLayout b=new LinearLayout(this);b.setOrientation(row?0:1);b.setGravity(Gravity.CENTER_VERTICAL);return b;}
    GradientDrawable bg(int color,int r){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;}
    <T extends View>T add(LinearLayout l,T v,int margin){
        boolean row=l.getOrientation()==0;
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(row?0:-1,-2,row?1:0);
        if(row)lp.leftMargin=dp(margin);else lp.topMargin=dp(margin);
        l.addView(v,lp);return v;
    }
    TextView text(String value,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setLineSpacing(0,1.12f);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);return t;
    }
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    TextView button(LinearLayout parent,String value,int margin,boolean primary,Runnable r){
        TextView t=add(parent,text(value,15,primary?white:green,true),margin);
        t.setGravity(Gravity.CENTER);pad(t,6,12);t.setMinHeight(dp(45));
        t.setBackground(bg(primary?green:light,13));t.setOnClickListener(v->r.run());return t;
    }
    LinearLayout card(int color){LinearLayout v=add(body,box(false),11);v.setBackground(bg(color,19));pad(v,16,15);return v;}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);p=Routes.prefs(this);
        LinearLayout root=box(false);root.setGravity(Gravity.TOP);root.setBackgroundColor(paper);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,i)->{
                android.graphics.Insets x=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(x.left,x.top,x.right,x.bottom);return i;
            });
        }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout head=add(root,box(true),0);pad(head,18,10);
        add(head,text("下载中心",22,ink,true),0);
        TextView back=text("返回",15,green,true);pad(back,9,12);head.addView(back);back.setOnClickListener(v->finish());
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);
        body=box(false);pad(body,17,5);body.setPadding(dp(17),0,dp(17),dp(25));scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0&&!p.getBoolean("notifyAsked",false)){
            p.edit().putBoolean("notifyAsked",true).apply();requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},55);
        }
        render();
        if(getIntent().getBooleanExtra("new",false)&&b==null)create();
    }
    @Override protected void onStart(){super.onStart();h.post(tick);}
    @Override protected void onStop(){h.removeCallbacks(tick);super.onStop();}
    boolean busy(){return !Depot.running.isEmpty()||Depot.builtIn!=null&&Depot.builtIn.busy();}
    final Runnable tick=new Runnable(){public void run(){
        if(resumed&&Depot.builtIn!=null&&Depot.builtIn.readyToInstall()){
            Depot.builtIn.go(TransferCenter.this,5);return;
        }
        if(revision!=Depot.revision||active!=busy())render();
        if(active){
            title.setText(Meter.title.isEmpty()?"分段传输":Meter.title);
            percent.setText(Meter.total>0?Math.min(100,Meter.done*100/Meter.total)+"%":"…");
            detail.setText(Depot.builtIn!=null&&Depot.builtIn.busy()?Depot.builtIn.status():Depot.info);
            graph.invalidate();
        }
        h.postDelayed(this,420);
    }};
    void render(){
        int y=scroll.getScrollY();body.removeAllViews();active=busy();revision=Depot.revision;
        LinearLayout header=card(0xff0e413e),row=add(header,box(true),0);
        title=add(row,text(active?Meter.title:"传输队列",18,white,true),0);title.setMaxLines(2);
        percent=text(active?"…":"空闲",18,0xff99f3cf,true);row.addView(percent);
        graph=add(header,new View(this){
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas canvas){
                long[] s=Meter.samples.clone();long max=1;for(long n:s)max=Math.max(max,n);
                float step=getWidth()/(s.length-1f);paint.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<s.length;i++){
                    paint.setStrokeWidth(step*.51f);paint.setColor(active?0xff91f7d1:0xff548780);
                    float bar=(getHeight()-dp(8))*(active?s[i]/(float)max:(float)(.18+.35*Math.pow(Math.sin(i*.27),2)*(.7+.3*Math.cos(i*3))));
                    canvas.drawLine(step*i,getHeight()-dp(4),step*i,getHeight()-dp(4)-bar,paint);
                }
            }
        },8);graph.getLayoutParams().height=dp(55);
        detail=add(header,text(active?Depot.info:"自动选线 · 断点续传\n普通文件保存到 Download/UVR",13,0xffcef2e5,false),11);
        if(active)button(header,"暂停当前任务",10,false,Depot::pause);
        LinearLayout actions=add(body,box(true),13);
        button(actions,"＋  新建下载",0,true,this::create);
        button(actions,"线路管理",9,false,this::routes);
        if(Depot.builtIn!=null){
            LinearLayout tabs=add(body,box(true),9);
            button(tabs,"模型资源库",0,false,()->Depot.builtIn.go(this,2));
            button(tabs,"软件更新",9,false,()->Depot.builtIn.go(this,5));
        }
        LinearLayout controls=card(white);
        LinearLayout network=add(controls,box(true),0);add(network,text("仅使用 Wi-Fi 下载",15,ink,true),0);
        Switch sw=new Switch(this);sw.setChecked(p.getBoolean("onlyWifi",false));network.addView(sw);sw.setContentDescription("仅使用 Wi-Fi");
        sw.setOnCheckedChangeListener((v,b)->p.edit().putBoolean("onlyWifi",b).apply());
        LinearLayout knobs=add(controls,box(true),10);
        int n=p.getInt("workers",0),limit=p.getInt("limit",0);
        button(knobs,n==0?"线程 · 自动":n+" 线程",0,false,()->choose("并行连接","workers",new String[]{"自动 · 2 或 4","单线程","2 线程","4 线程","6 线程","8 线程"},new int[]{0,1,2,4,6,8}));
        button(knobs,limit==0?"不限速":limit+" KB/s",8,false,()->choose("下载限速","limit",new String[]{"不限速","256 KB/s","512 KB/s","1 MB/s","2 MB/s","5 MB/s","10 MB/s"},new int[]{0,256,512,1024,2048,5120,10240}));
        JSONArray jobs=Depot.read(this);
        LinearLayout label=add(body,box(true),16);add(label,text("任务记录",18,ink,true),0);
        TextView clear=text("清除已完成",14,green,true);pad(clear,4,9);label.addView(clear);
        clear.setOnClickListener(v->{for(int i=0;i<jobs.length();i++){JSONObject it=jobs.optJSONObject(i);if("done".equals(it.optString("state")))Depot.change(this,it.optString("key"),"remove","");}render();});
        if(jobs.length()==0)add(card(white),text("粘贴 HTTPS 文件直链，任务会按顺序下载。",14,muted,false),0);
        for(int pass=0;pass<2;pass++)for(int i=0;i<jobs.length();i++){
            JSONObject it=jobs.optJSONObject(pass==0?i:jobs.length()-1-i);
            String state=it.optString("state"),key=it.optString("key");
            boolean done=state.equals("done"),running=Depot.running.equals(key),waiting=state.equals("waiting");
            if(done!=(pass==1))continue;
            LinearLayout panel=card(white),head=add(panel,box(true),0);
            add(head,text(it.optString("name"),15,ink,true),0);
            head.addView(text(done?"已完成":running?"下载中":waiting?"排队中":"已暂停",13,green,true));
            String desc=it.optString("detail");
            if(!desc.isEmpty())add(panel,text(desc,13,muted,false),7);
            if(!done&&!running){
                LinearLayout knobs2=add(panel,box(true),11);
                button(knobs2,waiting&&busy()?"暂缓":"继续下载",0,true,()->{
                    boolean wait=waiting&&busy();Depot.change(this,key,wait?"paused":"waiting","");
                    if(!wait)Depot.kick(this);render();
                });
                button(knobs2,"移除任务",8,false,()->{Depot.change(this,key,"remove","");render();});
            }
        }
        button(body,"打开系统下载目录",14,false,()->{try{startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));}catch(Exception e){toast("请用文件管理器打开 Download/UVR");}});
        scroll.post(()->scroll.scrollTo(0,y));
    }
    void choose(String title,String key,String[] names,int[] values){
        new AlertDialog.Builder(this).setTitle(title).setItems(names,(d,i)->{p.edit().putInt(key,values[i]).apply();render();}).show();
    }
    EditText field(LinearLayout panel,String hint){
        EditText t=add(panel,new EditText(this),9);t.setTextSize(15);t.setHint(hint);t.setTextColor(ink);t.setHintTextColor(muted);
        t.setBackground(bg(paper,11));t.setSingleLine(true);pad(t,12,13);return t;
    }
    void create(){
        LinearLayout panel=box(false);pad(panel,19,8);
        EditText url=field(panel,"https://… 文件直链");url.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText name=field(panel,"保存文件名（可选）"),sha=field(panel,"SHA-256（可选）");
        CheckBox mirror=add(panel,new CheckBox(this),10);mirror.setTextColor(ink);mirror.setText("公开 GitHub 发布文件允许备用线路");
        String direct=getIntent().getStringExtra("url"),hash=getIntent().getStringExtra("hash");
        if(direct!=null&&direct.startsWith(Routes.ROOT)){
            url.setText(direct);mirror.setChecked(true);
            if(hash!=null&&hash.matches("[0-9a-fA-F]{64}"))sha.setText(hash);
            getIntent().removeExtra("url");getIntent().removeExtra("hash");
        }
        add(panel,text("其他链接仅连接原站和它指向的地址。请使用有权下载的文件直链。需要登录的页面不支持，不自动执行文件。",13,muted,false),7);
        ScrollView form=new ScrollView(this);form.addView(panel);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("新建下载").setView(form).setPositiveButton("加入队列",null).setNegativeButton("取消",null).show();
        d.getButton(-1).setOnClickListener(v->{
            try{Depot.add(this,url.getText().toString().trim(),name.getText().toString(),sha.getText().toString().trim(),0,false,mirror.isChecked());
                d.dismiss();Depot.kick(this);render();}
            catch(Exception e){url.setError(e instanceof java.net.MalformedURLException?"请检查下载链接":e.getMessage());}
        });
    }
    String lines(){
        StringBuilder sb=new StringBuilder();
        for(String line:Routes.all(this,0,true)){
            long ping=p.getLong("ping:"+line,0);
            sb.append(Routes.label(line)).append("    ").append(ping<0?"未连通":ping==0?"未测试":ping+" ms").append("\n");
        }
        return sb.toString().trim();
    }
    void routes(){
        LinearLayout panel=box(false);pad(panel,19,8);
        TextView status=add(panel,text(lines(),15,green,true),1);
        button(panel,"测试线路响应",10,false,()->{
            status.setText("正在请求每条线路的 96 KB 样本…");
            new Thread(()->{try{Routes.rank(this,Routes.all(this,0,true),Routes.TEST,46404296L,true);}catch(Exception ignored){}
                runOnUiThread(()->status.setText(lines()));}).start();
        });
        String selected=p.getString("publicRoute","auto");
        ArrayList<String> list=new ArrayList<>(Routes.all(this,0,true));
        ArrayList<String> labels=new ArrayList<>();labels.add("自动测速与切换");
        for(String line:list)labels.add("只用 "+Routes.label(line));
        add(panel,text("自定义下载 · 仅限勾选备用的 GitHub 文件",13,muted,false),12);
        Spinner route=add(panel,new Spinner(this),4);
        route.setMinimumHeight(dp(44));
        route.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        route.setSelection(1+list.indexOf(selected));
        add(panel,text("增加 GitHub 加速前缀，每行一条，最多 3 条。例 https://gh-proxy.com/。删除自定义内容即可恢复。",13,muted,false),10);
        EditText input=field(panel,"HTTPS 代理前缀");input.setSingleLine(false);input.setMinLines(2);input.setMaxLines(4);input.setText(p.getString("extraRoutes",""));
        ScrollView sc=new ScrollView(this);sc.addView(panel);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("下载线路").setView(sc).setNegativeButton("取消",null).setPositiveButton("保存",null).show();
        d.getButton(-1).setOnClickListener(v->{
            try{
                List<String> custom=new ArrayList<>();
                for(String line:input.getText().toString().split("\n"))if(!line.trim().isEmpty())custom.add(Routes.prefix(line));
                if(custom.size()>3)throw new IOException();
                int pos=route.getSelectedItemPosition();
                p.edit().putString("publicRoute",pos<1?"auto":list.get(pos-1)).putString("extraRoutes",String.join("\n",custom)).apply();
                d.dismiss();toast("已保存，下次下载生效");
            }catch(Exception e){input.setError("请检查前缀格式及数量");}
        });
    }
}
