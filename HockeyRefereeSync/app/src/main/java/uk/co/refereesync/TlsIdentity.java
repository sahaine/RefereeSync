package uk.co.refereesync;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Calendar;
import java.util.Date;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;
import java.math.BigInteger;

final class TlsIdentity {
    final SSLContext context;final String pin;
    private TlsIdentity(SSLContext c,String p){context=c;pin=p;}
    static synchronized TlsIdentity open()throws Exception{
        String alias="refereesync-tls-v2";
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        X509Certificate existing=(X509Certificate)ks.getCertificate(alias);
        if(existing!=null)try{existing.checkValidity();}catch(java.security.cert.CertificateException ex){
            ks.deleteEntry(alias);existing=null;
        }
        if(existing==null){
            Calendar end=Calendar.getInstance();end.add(Calendar.YEAR,5);
            KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256).setCertificateSubject(new X500Principal("CN=RefereeSync"))
                .setCertificateSerialNumber(new BigInteger(128,new SecureRandom()).abs().add(BigInteger.ONE))
                .setCertificateNotBefore(new Date(System.currentTimeMillis()-86400000L))
                .setCertificateNotAfter(end.getTime()).build());
            gen.generateKeyPair();ks.load(null);
        }
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks,null);SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,new SecureRandom());
        return new TlsIdentity(ctx,TlsChannel.hex(TlsChannel.pin((X509Certificate)ks.getCertificate(alias))));
    }
}
