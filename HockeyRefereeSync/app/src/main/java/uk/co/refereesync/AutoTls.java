package uk.co.refereesync;

import java.io.*;
import java.net.Socket;
import java.security.*;
import java.security.cert.*;
import javax.net.ssl.*;

/** TLS plus a short authentication string compared by both operators. */
final class AutoTls {
    private static byte[] nonce(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return b;}
    private static void approve(DataInputStream in,DataOutputStream out,byte[] pin,
            boolean host,PairingGate gate,Runnable changed)throws IOException{
        byte[] a=new byte[32],b=new byte[32];
        try{
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            if(host){
                b=nonce();out.write(hash.digest(b));out.flush(); // commit before seeing client nonce
                in.readFully(a);out.write(b);out.flush();
            }else{
                byte[] commitment=new byte[32];in.readFully(commitment);
                a=nonce();out.write(a);out.flush();in.readFully(b);
                if(!MessageDigest.isEqual(commitment,hash.digest(b)))throw new IOException("Invalid nonce commitment");
            }
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
        boolean yes=gate.await(PairingCode.derive(pin,a,b),changed);
        if(host){
            int peer=in.readUnsignedByte();
            out.writeByte(yes&&peer==1?1:0);out.flush();
            if(!yes||peer!=1)throw new IOException("Pairing declined");
        }else{
            out.writeByte(yes?1:0);out.flush();
            if(!yes||in.readUnsignedByte()!=1)throw new IOException("Pairing declined");
        }
    }
    static TlsChannel server(Socket raw,SSLContext context,String pin,PairingGate gate,Runnable changed)throws IOException{
        SSLSocket s=(SSLSocket)context.getSocketFactory().createSocket(raw,null,raw.getPort(),true);
        try{
            TlsChannel.configure(s,false);s.startHandshake();
            approve(new DataInputStream(s.getInputStream()),new DataOutputStream(s.getOutputStream()),
                TlsChannel.unhex(pin),true,gate,changed);
            return new TlsChannel(s);
        }catch(IOException|RuntimeException e){try{s.close();}catch(IOException ignored){}throw e;}
    }
    static TlsChannel client(Socket raw,String pin,PairingGate gate,Runnable changed)throws IOException{
        byte[] expected=TlsChannel.unhex(pin);
        try{
            X509TrustManager trust=new X509TrustManager(){
                public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
                public void checkClientTrusted(X509Certificate[] c,String a)throws CertificateException{throw new CertificateException("Unsupported");}
                public void checkServerTrusted(X509Certificate[] c,String a)throws CertificateException{
                    try{
                        if(c==null||c.length==0||!MessageDigest.isEqual(TlsChannel.pin(c[0]),expected))
                            throw new CertificateException("Pin mismatch");
                        c[0].checkValidity();
                    }catch(GeneralSecurityException e){throw new CertificateException(e);}
                }
            };
            SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(null,new TrustManager[]{trust},new SecureRandom());
            SSLSocket s=(SSLSocket)ctx.getSocketFactory().createSocket(raw,null,raw.getPort(),true);
            try{
                TlsChannel.configure(s,true);s.startHandshake();
                approve(new DataInputStream(s.getInputStream()),new DataOutputStream(s.getOutputStream()),
                    expected,false,gate,changed);
                return new TlsChannel(s);
            }catch(IOException|RuntimeException e){try{s.close();}catch(IOException ignored){}throw e;}
        }catch(GeneralSecurityException e){throw new IOException(e);}
    }
}
