package app.uvr.mobile;
import android.app.*;
import android.content.*;
import android.os.SystemClock;
import java.io.*;
final class MobileTasks implements Depot.BuiltIn {
    public boolean busy(){return Downloads.active>=0;}
    public boolean readyToInstall(){return !busy()&&Updates.installRequested;}
    public void pause(){Downloads.pause();}
    public String status(){return Downloads.status;}
    public void go(Activity a,int tab){
        a.startActivity(new Intent(a,MainActivity.class).setAction(tab==2?"app.uvr.MODELS":"app.uvr.UPDATES")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));a.finish();
    }
    public void run(Context c,int id,boolean use)throws Exception{
        if(id>0&&Control.hidden(c,id)&&!Catalog.ready(c,id))throw new IOException("模型已暂停提供");
        boolean accepted=id>0?Models.start(c,id,null,use):Downloads.start(c,Updates.available(c),null,id==-2);
        if(!accepted)throw new IOException("任务忙或版本已变化，请刷新");
        while(busy()){if(Depot.paused&&!Downloads.paused)pause();SystemClock.sleep(210);}
        if(!Downloads.succeeded)throw new IOException(Downloads.status);
    }
    static void queueModels(Activity a,java.util.List<Integer> ids){
        try{
            for(int id:ids)Depot.add(a,"",Catalog.name(id),"",id,false,false);
            Depot.kick(a);a.startActivity(new Intent(a,TransferCenter.class));
        }catch(Exception e){android.widget.Toast.makeText(a,"请先清理已完成的下载记录",1).show();}
    }
    static void queue(Activity a,int id,boolean use){
        try{
            if(id==0){
                for(int k:new int[]{2,6,7,3,5,8,1,4})if(!Catalog.ready(a,k)&&(k!=4||Catalog.npu())&&!Control.hidden(a,k))
                    Depot.add(a,"",Catalog.name(k),"",k,false,false);
            }else Depot.add(a,"",id>0?Catalog.name(id):id==-2?"完整安装包":"软件更新","",id,use,false);
            Depot.kick(a);a.startActivity(new Intent(a,TransferCenter.class));
        }catch(Exception e){android.widget.Toast.makeText(a,"请先清理已完成的下载记录",1).show();}
    }
}
