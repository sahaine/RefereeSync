import uk.co.refereesync.*;
import java.util.UUID;
public final class RapidGoalTest {
 public static void main(String[] args){
  long[] now={1000};
  Session s=new Session(true,()->now[0],x->{},()->{});
  s.edit("GOAL","A","");s.edit("GOAL","A","");
  if(s.state.score("A")!=2)throw new AssertionError("Rapid goals must both count");
  MatchState.Edit last=null;for(MatchState.Edit e:s.state.incidents().values())last=e;
  s.edit("REMOVE","A",last.id);
  if(s.state.score("A")!=1)throw new AssertionError("Explicit undo must remove one goal");
  System.out.println("PASS rapid goals and explicit undo");
 }
}
