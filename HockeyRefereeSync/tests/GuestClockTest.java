import uk.co.refereesync.*;
import java.util.*;
public final class GuestClockTest {
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 static class Pair {
  ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();long time=1000;
  Session h=new Session(true,()->time,hc::add,()->{}),c=new Session(false,()->time,ch::add,()->{});
  void pump(){for(int i=0;i<200;i++){
   if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;
  }throw new AssertionError("no convergence");}
  void connect(){h.connected();c.connected();pump();}
 }
 public static void main(String[] args)throws Exception{
  Pair p=new Pair();p.connect();check(p.h.canEdit()&&!p.c.canEdit(),"initial master");
  p.c.toggleClock();check(!p.c.clockAvailable(),"request in flight");
  String want=p.ch.remove();check(Wire.unpack(want)[0].equals("WANT"),"request lock first");
  check(PacketCodec.decode(PacketCodec.encode(want)).equals(want),"codec");
  p.h.receive(want);check(!p.h.state.running&&!p.c.state.running,"not yet started");
  p.c.receive(p.hc.remove());check(!p.c.canEdit(),"offer not a grant");
  p.h.receive(p.ch.remove());check(!p.h.canEdit()&&!p.c.canEdit(),"handover in flight");
  p.pump();
  check(p.c.canEdit()&&!p.h.canEdit()&&p.c.state.running&&p.h.state.running,"guest master and clock started");
  p.time+=4000;p.c.toggleClock();p.pump();
  check(!p.h.state.running&&!p.c.state.running&&p.h.state.elapsed()>=4000,"guest pause");
  p.h.toggleClock();check(!p.h.state.running,"host waits for release");p.pump();
  check(p.h.canEdit()&&!p.c.canEdit()&&p.h.state.running&&p.c.state.running,"host reacquires master");
  // Disconnect before a grant: no delayed clock action may execute on reconnect.
  p.c.toggleClock();p.h.receive(p.ch.remove());
  p.hc.clear();p.ch.clear();p.h.disconnected();p.c.disconnected();p.connect();
  check(p.h.state.running&&p.c.state.running,"aborted request not replayed");
  System.out.println("PASS guest clock acquires master, reverse handover, pause and interrupted transfer");
 }
}
