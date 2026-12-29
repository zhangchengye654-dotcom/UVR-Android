package app.uvr.mobile;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.json.JSONObject;

/** The delegated key signs notices and, in a separate domain, UI and public mirror preferences.
 * It never authenticates code, resource digests, release versions or patch metadata. */
public final class NoticeCodec {
    private static final String PUBLIC="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEnJJWRiZh0UoP02EqMvEwhPoJy+p4gry5KicF77PVcPslmp+x1TQuXuT4ee28Jv79MArxhdg1KP0we7rJI6gC3g==";
    public static byte[] payload(String body){
        return ("uvr-android-notice-v1\n"+body).getBytes(StandardCharsets.UTF_8);
    }
    public static boolean verify(byte[] data,byte[] signed)throws Exception{
        PublicKey key=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC)));
        Signature s=Signature.getInstance("SHA256withECDSA");s.initVerify(key);s.update(data);return s.verify(signed);
    }
    public static JSONObject verified(JSONObject envelope)throws Exception {
        String body=envelope.getString("body64");
        if(body.length()>5000||!verify(payload(body),Base64.getDecoder().decode(envelope.getString("signature"))))
            throw new SecurityException("公告签名不正确");
        JSONObject result=new JSONObject(new String(Base64.getDecoder().decode(body),StandardCharsets.UTF_8));
        long issued=result.getLong("issued"),expires=result.optLong("expires");
        if(issued<=0||issued>System.currentTimeMillis()+86400000L||
                expires!=0&&expires<=issued||result.getString("id").length()>64||result.getString("text").length()>280)
            throw new SecurityException("公告格式无效");
        return result;
    }
    public static String label(int kind){
        return kind==1?"更新":kind==2?"维护":kind==3?"技巧":"公告";
    }
}
