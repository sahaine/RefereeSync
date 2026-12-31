package uk.co.refereesync;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.concurrent.*;
import javax.net.ssl.*;

public final class AutoPairTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void run(KeyStore ks,boolean hostYes,boolean clientYes,boolean correctPin)throws Exception{
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks,"testpass".toCharArray());SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(km.getKeyManagers(),null,new SecureRandom());
        String pin=TlsChannel.hex(TlsChannel.pin((X509Certificate)ks.getCertificate("test")));
        PairingGate host=new PairingGate(),client=new PairingGate();
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try(ServerSocket ss=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
            Future<Boolean> server=pool.submit(()->{
                try(Socket s=ss.accept()){
                    s.setSoTimeout(5000);
                    try(TlsChannel c=AutoTls.server(s,ctx,pin,host,()->{})){
                        c.write(Wire.pack("STATE",new MatchState(()->1000L).encode()));return true;
                    }
                }catch(IOException e){return false;}
            });
            Future<Boolean> peer=pool.submit(()->{
                try(Socket s=new Socket(InetAddress.getLoopbackAddress(),ss.getLocalPort())){
                    s.setSoTimeout(5000);
                    try(TlsChannel c=AutoTls.client(s,correctPin?pin:"00000000000000000000000000000000",client,()->{})){
                        return Wire.unpack(c.read())[0].equals("STATE");
                    }
                }catch(IOException e){return false;}
            });
            if(correctPin){
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
                while((host.code().isEmpty()||client.code().isEmpty())&&System.nanoTime()<until)Thread.sleep(5);
                check(host.code().matches("[0-9]{6}")&&host.code().equals(client.code()),"matching code");
                host.decide(hostYes);client.decide(clientYes);
            }
            boolean expected=correctPin&&hostYes&&clientYes;
            check(server.get(8,TimeUnit.SECONDS)==expected,"server result");
            check(peer.get(8,TimeUnit.SECONDS)==expected,"client result");
        }finally{pool.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        KeyStore ks=KeyStore.getInstance("PKCS12");
        try(InputStream in=new FileInputStream(args[0])){ks.load(in,"testpass".toCharArray());}
        run(ks,true,true,true);run(ks,false,true,true);run(ks,true,false,true);run(ks,true,true,false);
        System.out.println("PASS: matching short codes, mutual approval, rejection and wrong pin");
    }
}
