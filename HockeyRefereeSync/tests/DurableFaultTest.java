import uk.co.refereesync.*;
import java.nio.file.*;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/** Exhaustive byte-boundary corruption of the actual snapshot and encrypted record. */
public class DurableFaultTest {
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static int disk()throws Exception{
        Path dir=Files.createTempDirectory("referee-durable");
        try{
            MatchStore store=new MatchStore(dir.toFile());
            store.save("previous complete checkpoint");store.save("latest complete checkpoint");
            Path latest=dir.resolve("match-1.bin");byte[] good=Files.readAllBytes(latest);int cases=0;
            for(int n=0;n<good.length;n++){
                Files.write(latest,Arrays.copyOf(good,n));
                MatchStore.Loaded recovered=store.load();
                check(recovered.fallback&&recovered.value.equals("previous complete checkpoint"),"truncate "+n);cases++;
                byte[] changed=good.clone();changed[n]^=1;Files.write(latest,changed);
                recovered=store.load();
                check(recovered.fallback&&recovered.value.equals("previous complete checkpoint"),"bit flip "+n);cases++;
            }
            Files.write(latest,good);
            Files.write(dir.resolve("match.tmp"),new byte[]{1,2,3});
            check(store.load().value.equals("latest complete checkpoint"),"orphan temporary file selected");
            return cases+1;
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){paths.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});}}
    }
    static byte[] record(int mutation,boolean truncate)throws Exception{
        String code=SecureChannel.newCode(new SecureRandom());
        try(ServerSocket server=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
            ExecutorService e=Executors.newSingleThreadExecutor();
            try{
                Future<Boolean> result=e.submit(()->{
                    try(Socket s=server.accept()){
                        s.setSoTimeout(4000);
                        SecureChannel c=SecureChannel.server(new DataInputStream(s.getInputStream()),new DataOutputStream(s.getOutputStream()),code,new SecureRandom());
                        try{c.read();return true;}catch(IOException expected){return false;}
                    }
                });
                byte[] original;
                try(Socket s=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort())){
                    s.setSoTimeout(4000);HardeningTest.Switch sw=new HardeningTest.Switch(s.getOutputStream());
                    SecureChannel c=SecureChannel.client(new DataInputStream(s.getInputStream()),new DataOutputStream(sw),code,new SecureRandom());
                    sw.capture=new ByteArrayOutputStream();c.write(Wire.pack("PING","1","0"));
                    original=sw.capture.toByteArray();sw.capture=null;
                    byte[] sent=original.clone();
                    if(mutation>=0){if(truncate)sent=Arrays.copyOf(sent,mutation);else sent[mutation]^=1;}
                    sw.write(sent);sw.flush();s.shutdownOutput();
                    check(result.get(5,TimeUnit.SECONDS)==(mutation<0),"record mutation "+mutation+" truncate="+truncate);
                }
                return original;
            }finally{e.shutdownNow();}
        }
    }
    public static void main(String[] args)throws Exception{
        int d=disk();int length=record(-1,false).length;
        for(int n=0;n<length;n++){record(n,false);record(n,true);}
        System.out.println("PASS: "+d+" snapshot corruption/truncation cases; "+(2*length)+" encrypted record mutation/truncation cases");
    }
}
