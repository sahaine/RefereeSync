import uk.co.refereesync.*;
import java.util.*;
public final class MatchLogExportTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args){
  MatchState m=new MatchState(()->0L);
  String goal=UUID.randomUUID().toString(),card=UUID.randomUUID().toString();
  m.apply(new MatchState.Edit(goal,"GOAL","A","",12000));
  m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"ANNOTATE","A",IncidentDetails.annotation(goal,"9",0),12000));
  m.apply(new MatchState.Edit(card,"YELLOW","B",IncidentDetails.player("12",300000),15000));
  m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"SUB","B",IncidentDetails.substitution("12","15"),16000));
  m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"REMOVE","B",card,17000));
  m.recordClock(1,0,true);m.recordClock(2,10000,false);m.recordClock(3,10000,true,65000);
  List<MatchLogExport.Entry> timeline=MatchLogExport.timeline(m);
  for(int i=1;i<timeline.size();i++)check(timeline.get(i-1).match>=timeline.get(i).match,"newest match time first");
  check(timeline.get(0).action.startsWith("Removed"),"latest event first");
  String out=MatchLogExport.text(m,"Sync pending",1);
  for(String expected:new String[]{"Home 1 : 0 Away","pending changes: 1","Clock resumed · paused for 01:05",
      "Home Field goal · #9","Away YELLOW · #12 · penalty 05:00",
      "SUB · #12 off, #15 on","Removed Away YELLOW"})check(out.contains(expected),expected);
  check(!out.contains(goal)&&!out.contains(card)&&!out.contains(m.session),"no internal IDs");
  check(!out.contains("Player details updated for"),"no redundant annotation row");
  System.out.println("PASS shareable match log, clock, attribution, removal and privacy");
 }
}
