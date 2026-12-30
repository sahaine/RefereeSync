package uk.co.refereesync;

import java.io.*;
import java.net.Socket;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import javax.net.ssl.*;

/** Platform TLS with an explicitly pinned server certificate and an independent
 * random client pairing secret. No trust-all fallback or cleartext mode. */
public final class TlsChannel implements Closeable {
    private final SSLSocket socket;
    private final CompactFrames frames=new CompactFrames();
    private final DataInputStream in;
    private final DataOutputStream out;
    private TlsChannel(SSLSocket s)throws IOException{
        socket=s;in=new DataInputStream(s.getInputStream());out=new DataOutputStream(s.getOutputStream());
    }
    private static byte[] hash(byte[] b)throws GeneralSecurityException{
        return MessageDigest.getInstance("SHA-256").digest(b);
    }
    public static String newCode(SecureRandom random){
        byte[] b=new byte[16];random.nextBytes(b);return hex(b);
    }
    public static byte[] pin(X509Certificate cert)throws GeneralSecurityException{
        return Arrays.copyOf(hash(cert.getEncoded()),16);
    }
    public static String hex(byte[] b){
        StringBuilder s=new StringBuilder();for(byte v:b)s.append(String.format(java.util.Locale.US,"%02X",v&255));return s.toString();
    }
    static byte[] unhex(String s)throws IOException{
        if(s==null||!s.matches("[0-9a-fA-F]{32}"))throw new IOException("Invalid pairing code");
        byte[] b=new byte[16];for(int j=0;j<16;j++)b[j]=(byte)Integer.parseInt(s.substring(j*2,j*2+2),16);return b;
    }
    private static void configure(SSLSocket s,boolean client){
        s.setUseClientMode(client);
        java.util.List<String> supported=Arrays.asList(s.getSupportedProtocols());
        java.util.ArrayList<String> enabled=new java.util.ArrayList<>();
        if(supported.contains("TLSv1.3"))enabled.add("TLSv1.3");
        if(supported.contains("TLSv1.2"))enabled.add("TLSv1.2");
        if(enabled.isEmpty())throw new IllegalStateException("TLS 1.2 or later required");
        s.setEnabledProtocols(enabled.toArray(new String[0]));
    }
    public static TlsChannel server(Socket raw,SSLContext context,String code)throws IOException{
        byte[] secret=unhex(code.substring(0,32));
        SSLSocket s=(SSLSocket)context.getSocketFactory().createSocket(raw,null,raw.getPort(),true);
        try{
            configure(s,false);s.startHandshake();TlsChannel c=new TlsChannel(s);
            byte[] supplied=new byte[16];c.in.readFully(supplied);
            if(!MessageDigest.isEqual(secret,supplied))throw new IOException("Pairing rejected");
            c.out.writeByte(1);c.out.flush();return c;
        }catch(IOException|RuntimeException e){try{s.close();}catch(IOException ignored){}throw e;}
    }
    public static TlsChannel client(Socket raw,String code)throws IOException{
        if(code==null||!code.matches("[0-9a-fA-F]{64}"))throw new IOException("Invalid pairing code");
        byte[] secret=unhex(code.substring(0,32)),pin=unhex(code.substring(32));
        try{
            X509TrustManager trust=new X509TrustManager(){
                public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
                public void checkClientTrusted(X509Certificate[] c,String a)throws java.security.cert.CertificateException{
                    throw new java.security.cert.CertificateException("Client certificates not accepted");
                }
                public void checkServerTrusted(X509Certificate[] c,String a)throws java.security.cert.CertificateException{
                    try{
                        if(c==null||c.length==0||!MessageDigest.isEqual(pin(c[0]),pin))
                            throw new java.security.cert.CertificateException("Certificate pin mismatch");
                        c[0].checkValidity();
                    }catch(GeneralSecurityException e){throw new java.security.cert.CertificateException(e);}
                }
            };
            SSLContext context=SSLContext.getInstance("TLS");context.init(null,new TrustManager[]{trust},new SecureRandom());
            SSLSocket s=(SSLSocket)context.getSocketFactory().createSocket(raw,null,raw.getPort(),true);
            try{
                configure(s,true);s.startHandshake();TlsChannel c=new TlsChannel(s);
                c.out.write(secret);c.out.flush();
                if(c.in.readUnsignedByte()!=1)throw new IOException("Pairing rejected");
                return c;
            }catch(IOException|RuntimeException e){try{s.close();}catch(IOException ignored){}throw e;}
        }catch(GeneralSecurityException e){throw new IOException("TLS setup failed",e);}
    }
    public synchronized int write(String frame)throws IOException{return frames.write(out,frame);}
    public String read()throws IOException{return frames.read(in);}
    public void close()throws IOException{socket.close();}
}
