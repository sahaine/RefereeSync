import uk.co.refereesync.*;
import java.util.*;
public final class AdjustTimeTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 static void pump(Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch){
  for(int i=0;i<1000;i++){if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;}
  throw new AssertionError("loop");
 }
 static void snapshotAfterAdjustment(long initial,String amount,long expected){
  long[] now={1000};MatchState m=new MatchState(()->now[0]);m.baseMs=initial;
  MatchState.Edit e=new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A",amount,initial);
  check(m.apply(e),"live adjustment");
  check(m.elapsed()==expected,"live elapsed "+amount);
  MatchState copied=m.copy(()->now[0]);
  check(copied.elapsed()==expected&&copied.log.size()==1,"copy "+amount);
  MatchState restored=MatchState.decode(m.encode(),()->now[0]);
  check(restored.elapsed()==expected&&restored.log.get(0).target.equals(amount),"restore "+amount);
  try{
   String frame=Wire.pack("STATE",m.encode());
   String state=Wire.unpack(PacketCodec.decode(PacketCodec.encode(frame)))[1];
   check(MatchState.decode(state,()->now[0]).elapsed()==expected,"binary restore "+amount);
  }catch(Exception ex){throw new AssertionError("binary "+amount,ex);}
  m.toggleClock();now[0]+=2000;
  check(m.copy(()->now[0]).elapsed()==m.elapsed(),"running copy "+amount);
 }
 static void boundaryRegression(){
  // These used to throw during ViewState.copy() on both phones.
  snapshotAfterAdjustment(30000,"+30",0);
  snapshotAfterAdjustment(2090000,"-10",2100000);
  snapshotAfterAdjustment(1000,"+1",0);
  snapshotAfterAdjustment(2099000,"-1",2100000);
  MatchState m=new MatchState(()->0L);m.baseMs=1000;
  for(String invalid:new String[]{"+2","+300"}){
   try{m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A",invalid,m.elapsed()));
    throw new AssertionError("live bounds accepted "+invalid);
   }catch(IllegalArgumentException expected){}
  }
  m.baseMs=m.periodEnd()-1000;
  try{m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A","-2",m.elapsed()));
   throw new AssertionError("remove beyond end");}catch(IllegalArgumentException expected){}
  m.baseMs=1000;
  // A valid history may contain several opposing adjustments.
  m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A","+1",1000));
  m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A","-1",0));
  check(m.copy(()->0L).elapsed()==1000,"opposing adjustments replay");
 }
 static void pairedBoundaryRegression(){
  long[] now={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->now[0],hc::add,()->{}),c=new Session(false,()->now[0],ch::add,()->{});
  h.state.baseMs=30000;h.connected();c.connected();pump(h,c,hc,ch);
  h.adjustTime(true,30);pump(h,c,hc,ch);
  check(h.state.elapsed()==0&&c.state.elapsed()==0,"paired add near start");
  check(h.state.copy(()->now[0]).elapsed()==0&&c.state.copy(()->now[0]).elapsed()==0,"paired copies after add");
  c.adjustTime(false,30);pump(h,c,hc,ch);
  check(h.state.elapsed()==30000&&c.state.elapsed()==30000,"paired remove");
  check(h.state.copy(()->now[0]).elapsed()==30000&&c.state.copy(()->now[0]).elapsed()==30000,"paired copies after remove");
  check(!h.quarantined&&!c.quarantined&&c.pendingCount()==0,"paired sync healthy");
 }
 static void pairedClockSkewRegression(){
  long[] now={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->now[0],hc::add,()->{}),c=new Session(false,()->now[0],ch::add,()->{});
  h.state.baseMs=5000;h.state.running=true;h.connected();c.connected();pump(h,c,hc,ch);
  c.state.baseMs=4800;c.state.anchorMs=now[0];
  h.adjustTime(true,5);pump(h,c,hc,ch);
  check(c.ready&&!c.quarantined&&c.state.log.size()==1,"valid host adjustment with lagging guest clock");
 }
 static void pairedPeriodEndRegression(){
  long[] now={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->now[0],hc::add,()->{}),c=new Session(false,()->now[0],ch::add,()->{});
  h.state.baseMs=h.state.periodEnd()-1000;h.state.running=true;h.connected();c.connected();pump(h,c,hc,ch);
  c.state.baseMs=c.state.periodEnd()-1500;c.state.anchorMs=now[0];
  h.adjustTime(false,1);pump(h,c,hc,ch);
  check(h.state.atPeriodEnd()&&!h.state.running,"host reached period end");
  check(c.ready&&!c.quarantined&&c.state.atPeriodEnd()&&!c.state.running,"peer received final clock state");
 }
 public static void main(String[] args)throws Exception{
  boundaryRegression();pairedBoundaryRegression();pairedClockSkewRegression();pairedPeriodEndRegression();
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
  c.adjustTime(true,5);pump(h,c,hc,ch);
  check(h.state.elapsed()==15000&&c.state.elapsed()==15000,"five seconds added");
  c.adjustTime(false,5);pump(h,c,hc,ch);
  check(h.state.elapsed()==20000&&c.state.elapsed()==20000,"five seconds removed");
  for(String invalid:new String[]{"+0","-301","+999","10","+01","garbage"}){
   try{MatchState.adjustmentMs(invalid);throw new AssertionError("accepted "+invalid);}
   catch(IllegalArgumentException expected){}
  }
  for(int n:new int[]{1,5,10,30,60,120,300})for(String sign:new String[]{"+","-"}){
   MatchState.Edit e=new MatchState.Edit(UUID.randomUUID().toString(),"ADJUST","A",sign+n,0);
   String frame=Wire.pack("EDIT",h.state.session,Long.toString(h.state.epoch),e.encode());
   String decoded=Wire.unpack(PacketCodec.decode(PacketCodec.encode(frame)))[3];
   check(MatchState.Edit.decode(decoded).target.equals(sign+n),"binary roundtrip "+sign+n);
  }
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
