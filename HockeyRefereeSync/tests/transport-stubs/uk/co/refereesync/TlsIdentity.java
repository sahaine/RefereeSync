package uk.co.refereesync;
import java.security.*;
import java.security.cert.X509Certificate;
import java.io.*;
import javax.net.ssl.*;
/** Test-only identity: substitutes JVM PKCS12 for Android Keystore. */
final class TlsIdentity {
 final SSLContext context;final String pin;
 TlsIdentity(SSLContext c,String p){context=c;pin=p;}
 static TlsIdentity open()throws Exception{
  KeyStore ks=KeyStore.getInstance("PKCS12");
  try(InputStream in=new FileInputStream(System.getProperty("test.keystore"))){ks.load(in,"testpass".toCharArray());}
  KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,"testpass".toCharArray());
  SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,new SecureRandom());
  return new TlsIdentity(ctx,TlsChannel.hex(TlsChannel.pin((X509Certificate)ks.getCertificate("test"))));
 }
}
