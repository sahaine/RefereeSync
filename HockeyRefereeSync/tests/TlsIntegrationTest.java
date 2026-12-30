import uk.co.refereesync.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.concurrent.*;
import javax.net.ssl.*;

public class TlsIntegrationTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static SSLContext context(KeyStore ks)throws Exception{
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,"testpass".toCharArray());
        SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,new SecureRandom());return ctx;
    }
    static void run(KeyStore ks,boolean pinOk,boolean secretOk)throws Exception{
        String secret=TlsChannel.newCode(new SecureRandom());
        String pin=TlsChannel.hex(TlsChannel.pin((X509Certificate)ks.getCertificate("test")));
        String code=(secretOk?secret:TlsChannel.newCode(new SecureRandom()))+(pinOk?pin:"00000000000000000000000000000000");
        SSLContext ctx=context(ks);
        try(ServerSocket ss=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
            ExecutorService e=Executors.newSingleThreadExecutor();
            try{
                Future<Boolean> result=e.submit(()->{
                    try(Socket s=ss.accept()){
                        s.setSoTimeout(5000);try(TlsChannel c=TlsChannel.server(s,ctx,secret)){
                            String frame=c.read();c.write(frame);
                            String delta=c.read();c.write(delta);return true;
                        }
                    }catch(IOException ex){return false;}
                });
                boolean ok=false;
                try(Socket s=new Socket(InetAddress.getLoopbackAddress(),ss.getLocalPort())){
                    s.setSoTimeout(5000);try(TlsChannel c=TlsChannel.client(s,code)){
                        MatchState state=new MatchState(()->1000L);
                        String f=Wire.pack("STATE",state.encode());c.write(f);check(f.equals(c.read()),"state echo");
                        String delta=Wire.pack("DELTA",state.session,"1","1","E",
                            new MatchState.Edit(java.util.UUID.randomUUID().toString(),"GOAL","A","",0).encode());
                        c.write(delta);check(delta.equals(c.read()),"compact delta echo");ok=true;
                    }
                }catch(IOException expected){}
                check(ok==(pinOk&&secretOk),"client authentication");
                check(result.get(6,TimeUnit.SECONDS)==(pinOk&&secretOk),"server authentication");
            }finally{e.shutdownNow();}
        }
    }
    public static void main(String[] args)throws Exception{
        KeyStore ks=KeyStore.getInstance("PKCS12");try(InputStream in=new FileInputStream(args[0])){ks.load(in,"testpass".toCharArray());}
        run(ks,true,true);run(ks,false,true);run(ks,true,false);
        System.out.println("PASS: production TLS loopback, pinned certificate, wrong pin and wrong pairing secret");
    }
}
