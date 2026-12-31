import uk.co.refereesync.*;
import java.util.*;
public final class AdjustTimeTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 static void pump(Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch){
  for(int i=0;i<1000;i++){if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;}
  throw new AssertionError("loop");
 }
 public static void main(String[] args)throws Exception{
  long[] now={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->now[0],hc::add,()->{}),c=new Session(false,()->now[0],ch::add,()->{});
  h.connected();c.connected();pump(h,c,hc,ch);
  h.toggleClock();pump(h,c,hc,ch);now[0]+=30000;
  h.adjustTime(true);pump(h,c,hc,ch);
  check(h.state.elapsed()==20000&&c.state.elapsed()==20000,"add remaining");
  c.adjustTime(false);pump(h,c,hc,ch);
  check(h.state.elapsed()==30000&&c.state.elapsed()==30000,"guest remove and sync");
  check(h.state.running&&c.state.running,"preserve running");
  c.toggleClock();pump(h,c,hc,ch);c.adjustTime(true);pump(h,c,hc,ch);
  check(h.state.elapsed()==20000&&!h.state.running,"paused adjustment");
  String encoded=h.state.encode();MatchState restored=MatchState.decode(encoded,()->now[0]);
  check(restored.elapsed()==20000&&!restored.running,"snapshot does not reapply");
  String wire=Wire.unpack(PacketCodec.decode(PacketCodec.encode(Wire.pack("STATE",encoded))))[1];
  check(MatchState.decode(wire,()->now[0]).elapsed()==20000,"binary snapshot");
  check(MatchLogExport.text(h.state,"Synced",0).contains("Time added · 10s"),"audit");
  MatchState empty=new MatchState(()->0L);
  try{empty.validateAction(new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A","+10",0));
      throw new AssertionError("negative elapsed");}catch(IllegalArgumentException expected){}
  System.out.println("PASS time adjustments, lock handover, sync, bounds and snapshot");
 }
}
