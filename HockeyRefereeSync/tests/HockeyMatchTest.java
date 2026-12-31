import uk.co.refereesync.*;
import java.util.*;
public final class HockeyMatchTest {
 static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
 static class Pair {
  long time=1000;ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->time,hc::add,()->{}),c=new Session(false,()->time,ch::add,()->{});
  Pair(){h.connected();c.connected();pump();}
  void pump(){for(int n=0;n<500;n++){
   if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;
   check(!(h.canEdit()&&c.canEdit()),"two masters");
  }throw new AssertionError("not settled");}
  void advance(long ms){while(ms>0){long step=Math.min(1000,ms);time+=step;ms-=step;h.checkTimeouts();pump();c.checkTimeouts();pump();}}
 }
 public static void main(String[] args)throws Exception{
  Pair p=new Pair();p.h.edit("FORMAT","A","2x1");p.pump();
  check(p.c.state.format()[0]==2&&p.c.state.format()[1]==1,"format synced");
  p.h.toggleClock();p.pump();p.advance(10000);
  p.c.edit("YELLOW","B",IncidentDetails.player("12",30000));p.pump();
  p.c.edit("SUB","B",IncidentDetails.substitution("12","15"));p.pump();
  check(p.h.state.incidents().size()==2&&p.c.state.incidents().size()==2,"player events");
  MatchState.Edit card=p.h.state.incidents().values().iterator().next();
  check(IncidentDetails.penaltyMs(card.target)==30000&&IncidentDetails.display(card.kind,card.target).contains("#12"),"card details");
  p.advance(60000);check(!p.h.state.running&&!p.c.state.running&&p.h.state.elapsed()==60000,"period auto stop");
  check(!p.h.clockAvailable()&&p.c.state.canAdvance(),"next period required");
  p.c.edit("PERIOD","A","2");p.pump();check(p.h.state.period()==2&&p.c.state.period()==2,"period synced");
  check(p.h.state.clockButtonLabel().equals("Start timer"),"new period label");
  p.c.toggleClock();p.pump();check(p.h.state.running,"second period starts");
  p.advance(60000);check(!p.h.state.running&&p.h.state.elapsed()==120000&&!p.h.state.canAdvance(),"final period ends");
  String state=Wire.pack("STATE",p.h.state.encode());
  MatchState copy=MatchState.decode(Wire.unpack(PacketCodec.decode(PacketCodec.encode(state)))[1],()->p.time);
  check(copy.period()==2&&copy.format()[1]==1&&copy.incidents().size()==2,"snapshot codec");
  check(!p.h.clockAvailable(),"no restart after final period");
  try{IncidentDetails.substitution("2","2");throw new AssertionError("duplicate player");}catch(IllegalArgumentException expected){}
  try{MatchState.validateFormat("99x180");throw new AssertionError("bad format");}catch(IllegalArgumentException expected){}
  System.out.println("PASS hockey format, player cards, substitutions, period boundaries, sync and snapshot");
 }
}
