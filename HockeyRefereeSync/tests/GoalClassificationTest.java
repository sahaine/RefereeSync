import uk.co.refereesync.*;
import java.util.UUID;
public final class GoalClassificationTest {
 static String id(){return UUID.randomUUID().toString();}
 static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
 static MatchState.Edit add(MatchState m,String kind,String team,String target,long at){
  MatchState.Edit e=new MatchState.Edit(id(),kind,team,target,at);m.apply(e);return e;
 }
 static MatchState setup(){
  MatchState m=new MatchState(()->0L);
  MatchState.Edit corner=add(m,"SHORT_CORNER","A",CornerDetails.start(1700000000000L,false),10000);
  add(m,"CORNER_END","A",corner.id,10000);return m;
 }
 public static void main(String[] args)throws Exception{
  for(long delta:new long[]{0,29999,30000,30001,45000}){
   MatchState m=setup();MatchState.Edit goal=add(m,"GOAL","A",IncidentDetails.player("9",0),10000+delta);
   String expected=delta<=30000?"Short corner goal":"Field goal";
   check(MatchLogExport.goalType(m,goal).equals(expected),"boundary "+delta);
   check(MatchLogExport.text(m,"Synced",0).contains("Home "+expected+" · #9"),"export "+delta);
   MatchState copy=MatchState.decode(m.encode(),()->0L);
   check(MatchLogExport.goalType(copy,copy.log.get(2)).equals(expected),"snapshot "+delta);
  }
  MatchState away=setup();MatchState.Edit ag=add(away,"GOAL","B","",11000);
  check(MatchLogExport.goalType(away,ag).equals("Field goal"),"opposite team");
  MatchState twice=setup();add(twice,"GOAL","A","",11000);
  check(MatchLogExport.goalType(twice,add(twice,"GOAL","A","",12000)).equals("Field goal"),"second goal");
  MatchState removed=setup();add(removed,"REMOVE","A",removed.log.get(0).id,11000);
  check(MatchLogExport.goalType(removed,add(removed,"GOAL","A","",12000)).equals("Field goal"),"removed corner");
  MatchState notTaken=new MatchState(()->0L);
  add(notTaken,"SHORT_CORNER","A",CornerDetails.start(1700000000000L,false),10000);
  check(MatchLogExport.goalType(notTaken,add(notTaken,"GOAL","A","",11000)).equals("Field goal"),"not taken");
  System.out.println("PASS goal classification, 30s boundary, team, undo and snapshot");
 }
}
