package org.qiyuan.community.telemetry;
import java.security.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
/** Standard ES256 compact JWS. Cryptography is performed by the platform provider. */
public final class JwsCodec {
    static String b64(byte[] b){return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    public static String sign(PrivateKey key,String kid,String json)throws Exception{
        if(!kid.matches("[a-f0-9]{32}"))throw new IllegalArgumentException("key ID");
        String input=b64(("{\"alg\":\"ES256\",\"typ\":\"JWT\",\"kid\":\""+kid+"\"}").getBytes(StandardCharsets.UTF_8))+"."+b64(json.getBytes(StandardCharsets.UTF_8));
        Signature signer=Signature.getInstance("SHA256withECDSA");signer.initSign(key);signer.update(input.getBytes(StandardCharsets.US_ASCII));
        return input+"."+b64(derToJose(signer.sign()));
    }
    public static byte[] derToJose(byte[] der){
        // P-256 DER sequence is at most 72 bytes, therefore all lengths are short-form.
        if(der.length<8||der.length>72||der[0]!=0x30||(der[1]&255)!=der.length-2)throw new IllegalArgumentException("DER sequence");
        byte[] out=new byte[64];int pos=2;
        for(int part=0;part<2;part++){
            if(pos+2>der.length||der[pos++]!=2)throw new IllegalArgumentException("DER integer");int len=der[pos++]&255;
            if(len<1||len>33||pos+len>der.length||(der[pos]&128)!=0)throw new IllegalArgumentException("DER length");
            if(len>1&&der[pos]==0){if((der[pos+1]&128)==0)throw new IllegalArgumentException("DER padding");pos++;len--;}
            if(len>32)throw new IllegalArgumentException("DER overflow");System.arraycopy(der,pos,out,part*32+32-len,len);pos+=len;
        }
        if(pos!=der.length)throw new IllegalArgumentException("DER trailing data");return out;
    }
}
