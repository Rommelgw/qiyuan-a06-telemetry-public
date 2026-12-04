package org.qiyuan.community.telemetry;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.nio.file.*;
import java.util.Base64;
public final class JwsInteropCheck {
 public static void main(String[] args)throws Exception{
  KeyPairGenerator g=KeyPairGenerator.getInstance("EC");g.initialize(new ECGenParameterSpec("secp256r1"));KeyPair k=g.generateKeyPair();
  String payload=Files.readString(Path.of(args[0]));Path dir=Path.of(args[1]);Files.createDirectories(dir);
  Files.writeString(dir.resolve("public.der.b64"),Base64.getEncoder().encodeToString(k.getPublic().getEncoded()));
  StringBuilder lines=new StringBuilder();for(int i=0;i<128;i++)lines.append(JwsCodec.sign(k.getPrivate(),"0123456789abcdef0123456789abcdef",payload)).append('\n');Files.writeString(dir.resolve("tokens.txt"),lines.toString());
  for(byte[] invalid:new byte[][]{new byte[0],new byte[]{0x30,0},new byte[]{0x30,6,2,1,(byte)255,2,1,1}}){try{JwsCodec.derToJose(invalid);throw new AssertionError("Bad DER accepted");}catch(IllegalArgumentException expected){}}
  System.out.println("128 Java ES256 signatures produced; malformed DER rejected.");
 }
}
