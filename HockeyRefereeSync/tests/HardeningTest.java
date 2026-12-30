import uk.co.refereesync.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.concurrent.*;

public class HardeningTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static class Switch extends OutputStream {
        final OutputStream live;ByteArrayOutputStream capture;
        Switch(OutputStream o){live=o;}
        public void write(int b)throws IOException{if(capture!=null)capture.write(b);else live.write(b);}
        public void write(byte[] b,int o,int n)throws IOException{if(capture!=null)capture.write(b,o,n);else live.write(b,o,n);}
        public void flush()throws IOException{if(capture==null)live.flush();}
    }
    static void secure(boolean correct,boolean tamper,boolean replay)throws Exception{
        String code=SecureChannel.newCode(new SecureRandom());
        try(ServerSocket ss=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
            ExecutorService e=Executors.newSingleThreadExecutor();
            try{
                Future<Boolean> server=e.submit(()->{
                    try(Socket s=ss.accept()){
                        s.setSoTimeout(4000);
                        SecureChannel c=SecureChannel.server(new DataInputStream(s.getInputStream()),new DataOutputStream(s.getOutputStream()),code,new SecureRandom());
                        try{
                            String f=c.read();
                            check(f.equals(Wire.pack("PING","1","0")),"payload");
                            if(replay){try{c.read();throw new AssertionError("replay accepted");}catch(IOException expected){}}
                            return !tamper;
                        }catch(IOException ex){return tamper;}
                    }catch(IOException ex){return false;}
                });
                boolean paired=false;
                try(Socket s=new Socket(InetAddress.getLoopbackAddress(),ss.getLocalPort())){
                    s.setSoTimeout(4000);Switch sw=new Switch(s.getOutputStream());
                    SecureChannel c=SecureChannel.client(new DataInputStream(s.getInputStream()),new DataOutputStream(sw),correct?code:SecureChannel.newCode(new SecureRandom()),new SecureRandom());
                    paired=true;sw.capture=new ByteArrayOutputStream();c.write(Wire.pack("PING","1","0"));
                    byte[] record=sw.capture.toByteArray();sw.capture=null;
                    if(tamper)record[record.length-1]^=1;
                    sw.write(record);sw.flush();if(replay){sw.write(record);sw.flush();}
                }catch(IOException ex){if(correct)throw ex;}
                check(paired==correct,"pairing result");
                check(server.get(5,TimeUnit.SECONDS)==correct,"server result");
            }finally{e.shutdownNow();}
        }
    }
    static void store()throws Exception{
        Path dir=Files.createTempDirectory("referee-store-test");
        try{
            MatchStore s=new MatchStore(dir.toFile());check(s.load()==null,"empty");
            s.save("first");s.save("second");s.save("third");
            check(s.load().value.equals("third")&&!s.load().fallback,"latest");
            Files.write(dir.resolve("match-0.bin"),new byte[]{1,2});
            check(s.load().value.equals("second")&&s.load().fallback,"fallback");
            Files.write(dir.resolve("match-1.bin"),new byte[]{1});
            try{s.load();throw new AssertionError("corrupt accepted");}catch(IOException expected){}
            try{s.save("overwrite");throw new AssertionError("corrupt overwritten");}catch(IOException expected){}
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){paths.sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});}}
    }
    static void recovery(){
        Session h=new Session(true,()->1000,s->{},()->{});
        h.holdForRecovery();String saved=h.save();
        Session r=new Session(true,()->1000,s->{},()->{});r.restore(saved);r.connected();
        check(!r.canEdit()&&r.syncHealth().equals("Recovery required"),"hold persisted");
        r.receive(Wire.pack("HELLO","","0","","false","5"));
        check(!r.canEdit()&&!r.ready,"recovered host cannot resume automatically");
    }
    public static void main(String[] args)throws Exception{
        secure(true,false,false);secure(false,false,false);secure(true,true,false);secure(true,false,true);
        store();recovery();
        System.out.println("PASS: secure pairing, wrong code, tamper, replay, snapshot fallback and recovery hold");
    }
}
