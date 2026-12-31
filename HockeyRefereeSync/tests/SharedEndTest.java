import uk.co.refereesync.*;
import java.util.*;
public final class SharedEndTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 static class Pair {
  long now=1000;ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->now,hc::add,()->{}),c=new Session(false,()->now,ch::add,()->{});
  Pair()throws Exception{h.connected();c.connected();pump();}
  void pump()throws Exception{
   for(int i=0;i<500;i++){
    if(!hc.isEmpty())c.receive(PacketCodec.decode(PacketCodec.encode(hc.remove())));
    else if(!ch.isEmpty())h.receive(PacketCodec.decode(PacketCodec.encode(ch.remove())));
    else return;
   }throw new AssertionError("loop");
  }
 }
 public static void main(String[] args)throws Exception{
  Pair p=new Pair();check(p.h.canEndShared(),"host can end after ACK");
  check(!p.c.canEndShared(),"non-master cannot end");
  p.h.edit("GOAL","A","");check(!p.h.canEndShared(),"wait for peer confirmation");p.pump();
  p.h.requestSharedEnd();check(!p.h.canEndShared(),"end pending");
  p.h.edit("GOAL","B","");p.pump();
  check(p.h.sharedEndDisposition()==2&&p.c.sharedEndDisposition()==1,"confirmed end both sides");
  check(p.c.state.score("A")==1&&p.h.state.score("B")==0,"no edits during end");
  Pair q=new Pair();q.c.edit("GOAL","B","");q.pump();
  check(q.c.canEndShared(),"guest holding master lock can end");
  q.c.requestSharedEnd();q.pump();
  check(q.c.sharedEndDisposition()==2&&q.h.sharedEndDisposition()==1,"reverse master end");
  Pair r=new Pair();
  r.c.receive(Wire.pack("END_SHARE",r.c.state.session,Long.toString(r.c.state.epoch),"999"));r.pump();
  check(r.c.sharedEndDisposition()==0&&r.c.ready,"stale request rejected without ending");
  r.h.requestSharedEnd();r.hc.clear();
  for(int n=0;n<9;n++){r.now+=1000;r.h.receive(Wire.pack("PONG","0","0"));r.h.checkTimeouts();}
  check(r.h.sharedEndDisposition()==0&&r.h.canEndShared(),"lost request times out safely");
  MatchState original=p.c.state,local=original.detach(()->p.now);
  check(local.session.equals(original.session)&&local.log.size()==original.log.size()&&
        local.score("A")==original.score("A")&&local.owner.equals("H")&&local.epoch>original.epoch,
        "detach preserves match identity and events");
  check(local.prefixProof(local.log.size()).equals(original.prefixProof(original.log.size())),"same event journal");
  System.out.println("PASS shared end, both master roles, revision guard, pending edits, timeout and wire codec");
 }
}
