import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Publish only the signed metadata. The release key stays outside the working tree. */
class PublishFeed {
    private static String encode(Path path)throws Exception {
        return Base64.getEncoder().encodeToString(Files.readAllBytes(path));
    }
    public static void main(String[] args)throws Exception {
        if(args.length!=4&&args.length!=5)throw new IllegalArgumentException("Expected keystore, version, APK and UTF-8 notes file");
        Path apk=Path.of(args[2]);
        if(!apk.getFileName().toString().equals("UVR-Android-"+args[1]+"-universal.apk"))throw new IllegalArgumentException();
        var digest=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(apk)){
            byte[] buf=new byte[131072];int n;
            while((n=in.read(buf))!=-1)digest.update(buf,0,n);
        }
        String sha=HexFormat.of().formatHex(digest.digest());
        String notes=encode(Path.of(args[3])),news=encode(Path.of("announcement.json"));
        String data=String.join("\n",args[1],""+Files.size(apk),sha,notes,news);
        char[] pass=System.getenv("UVR_STORE_PASS").toCharArray();
        var store=KeyStore.getInstance(Path.of(args[0]).toFile(),pass);
        Signature sig=Signature.getInstance("SHA256withRSA");
        sig.initSign((PrivateKey)store.getKey("uvr",pass));
        Arrays.fill(pass,'\0');
        sig.update(data.getBytes(StandardCharsets.UTF_8));
        String signature=Base64.getEncoder().encodeToString(sig.sign());
        String extra="";
        if(args.length==5){
            Path patch=Path.of(args[4]);
            String bases=Files.readString(patch.resolveSibling(patch.getFileName().toString().replace(".zip",".bases"))).trim();
            if(!bases.matches("[0-9]{1,6}[.][0-9]{1,6}[.][0-9]{1,6}")||!patch.getFileName().toString().equals("UVR-Android-"+args[1]+"-delta.zip"))throw new IllegalArgumentException();
            String patchHash=HexFormat.of().formatHex(digest.digest(Files.readAllBytes(patch)));
            String message=String.join("\n","uvr-delta-v1",args[1],sha,bases,""+Files.size(patch),patchHash);
            sig.update(message.getBytes(StandardCharsets.UTF_8));
            String proof=Base64.getEncoder().encodeToString(sig.sign());
            extra=",\n  \"delta\": {\"bases\":\""+bases+"\",\"size\":"+Files.size(patch)+",\"sha256\":\""+patchHash+"\",\"signature\":\""+proof+"\"}";
        }
        // Mobile notices have their own signature and lifetime. Keep that envelope
        // intact when only the app version changes. Clients verify it independently.
        Path existing=Path.of("update.json");
        if(Files.exists(existing)){
            String prior=Files.readString(existing).replace("\\/","/");
            for(String field:new String[]{"mobile","timed","control"}){
                var envelope=java.util.regex.Pattern.compile(
                    "\""+field+"\"\\s*:\\s*(null|\\{\\s*\"body64\"\\s*:\\s*\"[a-zA-Z0-9+/=]{1,5200}\"\\s*,\\s*\"signature\"\\s*:\\s*\"[a-zA-Z0-9+/=]{1,200}\"\\s*\\})").matcher(prior);
                if(envelope.find()){
                    if(!"null".equals(envelope.group(1)))extra+=",\n  \""+field+"\": "+envelope.group(1);
                }else if(prior.contains("\""+field+"\""))throw new IllegalArgumentException("Check signed "+field+" before publishing");
            }
        }
        String json="""
                {
                  "version": "%s",
                  "size": %d,
                  "sha256": "%s",
                  "notes64": "%s",
                  "news64": "%s",
                  "signature": "%s"%s
                }
                """.formatted(args[1],Files.size(apk),sha,notes,news,signature,extra);
        Files.writeString(Path.of("update.json"),json,StandardCharsets.UTF_8);
    }
}
