import uk.co.refereesync.*;
import java.util.*;
public final class GuestClockTest {
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 static class Pair {
  ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  long time=1000;
  Session h=new Session(true,()->time,hc::add,()->{}),c=new Session(false,()->time,ch::add,()->{});
  void pump(){for(int i=0;i<200;i++){
   if(!hc.isEmpty())c.receive(hc.remove());
   else if(!ch.isEmpty())h.receive(ch.remove());
   else return;
  }throw new AssertionError("no convergence");}
  void connect(){h.connected();c.connected();pump();}
 }
 public static void main(String[] args)throws Exception{
  Pair p=new Pair();p.connect();
  p.c.toggleClock();check(!p.c.clockAvailable(),"request in flight");
  String request=p.ch.remove();
  check(PacketCodec.decode(PacketCodec.encode(request)).equals(request),"request codec");
  p.h.receive(request);p.pump();check(p.h.state.running&&p.c.state.running,"guest start");
  long rev=p.h.state.revision;p.h.receive(request);p.pump();
  check(p.h.state.running&&p.h.state.revision==rev,"replay must not toggle");
  p.time+=4000;p.c.toggleClock();p.pump();
  check(!p.h.state.running&&!p.c.state.running&&p.h.state.elapsed()>=4000,"guest pause");
  p.c.toggleClock();String stale=p.ch.remove();p.h.toggleClock();p.pump();
  p.h.receive(stale);p.pump();check(p.h.state.running&&p.c.state.running,"stale request rejected");
  p.h.disconnected();p.c.disconnected();check(!p.c.clockAvailable(),"offline guest blocked");
  p.c.toggleClock();check(p.ch.isEmpty(),"no offline clock request");
  System.out.println("PASS guest clock start, pause, replay, stale revision, offline and codec");
 }
}
