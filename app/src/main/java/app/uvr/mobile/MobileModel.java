package app.uvr.mobile;

import android.content.Context;
import java.io.*;
import java.nio.*;
import com.facebook.soloader.nativeloader.*;
import org.pytorch.executorch.EValue;
import org.pytorch.executorch.Module;
import org.pytorch.executorch.Tensor;

final class MobileModel implements AutoCloseable {
    static native boolean compatible();
    private Module module;
    private HexagonService.Client accelerator;
    private final long[] shape;

    MobileModel(Context c,int id,int threads)throws IOException {
        shape=id==2?new long[]{1,4,2048,256}:new long[]{1,4,1024,768};
        if(id==4) {
            accelerator=new HexagonService.Client(c);
        } else {
            if(!compatible())throw new IOException("此处理器缺少 LSE 指令，请选用内置模型");
            NativeLoader.initIfUninitialized(new SystemDelegate());
            String file=Catalog.stage(c,id==2?Catalog.LIGHT:Catalog.ULTRA);
            module=Module.load(file,Module.LOAD_MODE_MMAP,threads==0?(id==2?2:3):threads);
            try { module.loadMethod("forward"); }
            catch(RuntimeException | LinkageError e){ close(); throw e; }
        }
    }
    ByteBuffer shared(){return accelerator==null?null:accelerator.shared();}
    void predict(ByteBuffer in,ByteBuffer out)throws IOException {
        if(accelerator!=null){accelerator.predict(in,out);return;}
        FloatBuffer x=in.order(ByteOrder.nativeOrder()).asFloatBuffer();
        FloatBuffer y=out.order(ByteOrder.nativeOrder()).asFloatBuffer();
        {
            Tensor result=module.forward(EValue.from(Tensor.fromBlob(x,shape)))[0].toTensor();
            if(result.numel()!=y.capacity()) throw new IOException("模型尺寸不匹配");
            result.copyDataInto(y);
        }
    }
    public void close(){
        if(module!=null) module.close();
        if(accelerator!=null)accelerator.close();
        accelerator=null; module=null;
    }
}
