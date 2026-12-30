import uk.co.refereesync.*;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.concurrent.*;
import java.util.function.*;

public class TcpIntegrationTest {
    static long time=1000;
    static final LongSupplier NOW=()->time;
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static DataInputStream in(Socket s)throws IOException{return new DataInputStream(s.getInputStream());}
    static DataOutputStream out(Socket s)throws IOException{return new DataOutputStream(s.getOutputStream());}
    static Consumer<String> writer(DataOutputStream out,CompactFrames codec){return s->{try{codec.write(out,s);}catch(IOException e){throw new RuntimeException(e);}};}
    static void auth(boolean valid)throws Exception{
        try(ServerSocket server=new ServerSocket(0,4,InetAddress.getLoopbackAddress())){
            ExecutorService ex=Executors.newSingleThreadExecutor();
            Future<Boolean> result=ex.submit(()->{
                try(Socket s=server.accept()){
                    s.setSoTimeout(3000);LanAuth.server(in(s),out(s),"01234567",new SecureRandom());return true;
                }catch(IOException expected){return false;}
            });
            boolean client=false;
            try(Socket s=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort())){
                s.setSoTimeout(3000);LanAuth.client(in(s),out(s),valid?"01234567":"99999999");client=true;
            }catch(IOException expected){}
            check(client==valid&&result.get(4,TimeUnit.SECONDS)==valid,"authentication "+valid);ex.shutdownNow();
        }
    }
    static class Pair implements AutoCloseable{
        ServerSocket listener;Socket hs,cs;DataInputStream hi,ci;
        Session h,c;Outage ho,co;CompactFrames hf=new CompactFrames(),cf=new CompactFrames();
        Pair()throws Exception{
            listener=new ServerSocket(0,4,InetAddress.getLoopbackAddress());
            cs=new Socket(InetAddress.getLoopbackAddress(),listener.getLocalPort());hs=listener.accept();
            hs.setSoTimeout(3000);cs.setSoTimeout(3000);hs.setTcpNoDelay(true);cs.setTcpNoDelay(true);
            hi=in(hs);ci=in(cs);Consumer<String> hw=writer(out(hs),hf),cw=writer(out(cs),cf);
            h=new Session(true,NOW,hw,()->{});c=new Session(false,NOW,cw,()->{});
            ho=new Outage(NOW,hw,h::disconnected,h::connected,()->{throw new AssertionError("host outage timeout");},s->{});
            co=new Outage(NOW,cw,c::disconnected,c::connected,()->{throw new AssertionError("guest outage timeout");},s->{});
            h.connected();c.connected();pump(()->h.ready&&c.ready);
        }
        void pump(BooleanSupplier done)throws Exception{
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            while(System.nanoTime()<end){
                boolean read=false;
                if(hi.available()>0){String f=hf.read(hi);if(!ho.consume(f))h.receive(f);read=true;}
                if(ci.available()>0){String f=cf.read(ci);if(!co.consume(f))c.receive(f);read=true;}
                check(!(h.canEdit()&&c.canEdit()),"dual edit owner");
                if(done.getAsBoolean()&&!read)return;
                if(!read)Thread.sleep(5);
            }
            throw new AssertionError("TCP timeout h="+h.summary()+" c="+c.summary());
        }
        public void close()throws IOException{hs.close();cs.close();listener.close();}
    }
    public static void main(String[] args)throws Exception{
        check(LanAuth.parseIPv4("127.0.0.1").length==4,"ipv4");
        try{LanAuth.parseIPv4("999.0.0.1");throw new AssertionError("bad IPv4 accepted");}catch(IOException expected){}
        auth(true);auth(false);
        try(Pair p=new Pair()){
            p.c.edit("GOAL","A","");p.pump(()->p.c.canEdit()&&p.h.state.score("A")==1&&p.c.pendingCount()==0);
            p.ho.begin(15);p.pump(()->p.co.active());
            check(!p.h.connected&&!p.c.connected&&p.c.canEdit()&&!p.h.canEdit(),"blackout ownership");
            p.c.edit("YELLOW","B","");check(p.c.pendingCount()==1,"offline journal");
            time+=15000;p.ho.tick();p.co.tick();
            p.pump(()->p.h.ready&&p.c.ready&&p.c.pendingCount()==0&&p.h.state.incidents().size()==2);
            // An EDIT already in flight is lost when the host blacks out; the
            // guest's journal must replay it after the simulated reconnect.
            p.c.edit("GOAL","B","");
            p.ho.begin(30);p.pump(()->p.co.active());
            check(p.c.pendingCount()>0&&!p.h.connected,"in-flight edit during blackout");
            time+=30000;p.ho.tick();p.co.tick();
            p.pump(()->p.h.ready&&p.c.ready&&p.c.pendingCount()==0&&p.h.state.score("B")==1);
            p.co.begin(5);p.pump(()->p.ho.active());
            time+=5000;p.co.tick();p.ho.tick();p.pump(()->p.h.ready&&p.c.ready&&!p.ho.active()&&!p.co.active());
            p.h.edit("GOAL","B","");p.pump(()->p.h.canEdit()&&p.c.state.score("B")==2);
            check(p.h.state.score("A")==1&&p.h.state.score("B")==2,"post-resume score");
        }
        System.out.println("PASS: TCP loopback, mutual code authentication, wrong code rejection, lock handover, bidirectional 5/15/30s virtual outages and in-flight loss, offline journal replay");
    }
}
