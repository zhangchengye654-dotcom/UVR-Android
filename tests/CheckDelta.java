package app.uvr.mobile;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.security.*;
/** Runs the exact patch reader used by the app, with genuine or incompatible bases. */
public class CheckDelta {
    public static void main(String[] args)throws Exception{
        File target=new File(args[0]),zip=new File(args[1]);
        String expected=Files.readString(Path.of(args[0]+".sha256")).split(" ")[0];
        for(int i=2;i<args.length;i++){
            File src=new File(args[i]),tmp=File.createTempFile("merge-test",".apk",target.getParentFile());
            String version=src.getName().split("-")[2];
            try {
                Delta.apply(src,version,zip,tmp,target.length(),expected,(done,total)->{});
                if(Files.mismatch(target.toPath(),tmp.toPath())!=-1)throw new AssertionError();
                System.out.println(version+" matches byte for byte");
                try{
                    Delta.apply(src,version,zip,tmp,target.length(),"0".repeat(64),(done,total)->{});
                    throw new AssertionError("unverified output");
                }catch(IOException ex){if(tmp.exists())throw new AssertionError("bad file left on disk");}
                try{
                    Delta.apply(src,"0.1.0",zip,tmp,target.length(),expected,(done,total)->{});
                    throw new AssertionError("wrong base accepted");
                }catch(IOException ex){if(tmp.exists())throw new AssertionError();}
            }finally{tmp.delete();}
        }
    }
}
