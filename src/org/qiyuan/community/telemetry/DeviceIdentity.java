package org.qiyuan.community.telemetry;
import android.security.keystore.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import org.json.JSONObject;
final class DeviceIdentity {
    private static final String ALIAS="a06-upload-v1";
    private final PrivateKey privateKey;final String keyId,deviceId,fingerprint;private final byte[] publicDer;
    DeviceIdentity()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias(ALIAS)){
            KeyPairGenerator generator=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).setUserAuthenticationRequired(false).build());generator.generateKeyPair();
        }
        privateKey=(PrivateKey)store.getKey(ALIAS,null);publicDer=store.getCertificate(ALIAS).getPublicKey().getEncoded();
        StringBuilder hex=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(publicDer))hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        fingerprint=hex.toString();keyId=fingerprint.substring(0,32);deviceId="a06-"+keyId.substring(0,16);
    }
    String sign(JSONObject payload)throws Exception{return JwsCodec.sign(privateKey,keyId,payload.toString());}
    String export()throws Exception{return new JSONObject().put("device_id",deviceId).put("key_id",keyId).put("fingerprint",fingerprint).put("public_key_der",java.util.Base64.getEncoder().encodeToString(publicDer)).toString(2);}
}
