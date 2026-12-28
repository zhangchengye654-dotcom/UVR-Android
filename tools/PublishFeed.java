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
        if(args.length!=4)throw new IllegalArgumentException("Expected keystore, version, APK and UTF-8 notes file");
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
        String json="""
                {
                  "version": "%s",
                  "size": %d,
                  "sha256": "%s",
                  "notes64": "%s",
                  "news64": "%s",
                  "signature": "%s"
                }
                """.formatted(args[1],Files.size(apk),sha,notes,news,signature);
        Files.writeString(Path.of("update.json"),json,StandardCharsets.UTF_8);
    }
}
