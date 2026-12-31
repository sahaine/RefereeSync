import uk.co.refereesync.*;
import java.util.*;
public final class ShortCornerTest {
 static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
 public static void main(String[] args)throws Exception{
  HockeyMatchTest.Pair p=new HockeyMatchTest.Pair();
  p.h.toggleClock();p.pump();p.advance(1000);
  p.h.edit("SHORT_CORNER","A","");p.pump();
  p.c.edit("SHORT_CORNER","B","");p.pump();
  check(p.h.state.incidents().size()==2&&p.c.state.incidents().size()==2,"both teams synced");
  check(p.h.state.score("A")==0&&p.c.state.score("B")==0&&p.h.state.running,"no goal or clock side effects");
  MatchState.Edit first=p.h.state.incidents().values().iterator().next();
  p.c.edit("REMOVE","A",first.id);p.pump();
  check(p.h.state.incidents().size()==1&&p.c.state.incidents().size()==1,"undo synced");
  String out=MatchLogExport.text(p.h.state,"Connected",0);
  check(out.contains("Home Short corner")&&out.contains("Away Short corner")&&out.contains("Removed Home Short corner"),"export audit");
  String state=Wire.pack("STATE",p.h.state.encode());
  MatchState copy=MatchState.decode(Wire.unpack(PacketCodec.decode(PacketCodec.encode(state)))[1],()->p.time);
  check(copy.incidents().size()==1&&copy.log.size()==3,"snapshot round trip");
  try{new MatchState.Edit(UUID.randomUUID().toString(),"SHORT_CORNER","A","p:1:0",0);throw new AssertionError("unexpected details");}catch(IllegalArgumentException expected){}
  System.out.println("PASS short corner both directions, undo, clock, score, log and binary snapshot");
 }
}
