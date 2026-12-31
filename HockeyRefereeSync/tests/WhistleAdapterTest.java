import uk.co.refereesync.*;
import uk.co.refereesync.integration.*;
import java.util.concurrent.atomic.AtomicLong;

public class WhistleAdapterTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 static class Gateway implements WhistleMatchAdapter.Gateway {
  int links,shares,updates,states;boolean fail;
  public void linkDevice(String code){links++;}
  public void shareMatch(MatchSnapshot s){shares++;}
  public void updateMatch(MatchSnapshot s,String a){updates++;}
  public void updateMatchState(MatchSnapshot s,String a)throws Exception{
   if(fail)throw new Exception("test failure");states++;
  }
 }
 public static void main(String[] args)throws Exception{
  AtomicLong now=new AtomicLong(1000);MatchState state=new MatchState(now::get);
  MatchSnapshot initial=MatchSnapshot.copyOf(state);Gateway g=new Gateway();
  WhistleMatchAdapter a=new WhistleMatchAdapter(g);
  a.linkDevice("test-code");a.shareMatch(initial);
  check(g.links==1&&g.shares==1,"explicit link/share");
  check(!a.updateMatchState(initial,"vendor-action"),"dedupe shared revision");
  state.apply(new MatchState.Edit("event-1","GOAL","A","",100));state.revision++;
  MatchSnapshot goal=MatchSnapshot.copyOf(state);
  check(initial.events.isEmpty()&&goal.events.size()==1,"immutable snapshots");
  try{goal.events.clear();throw new AssertionError("mutable events");}catch(UnsupportedOperationException expected){}
  g.fail=true;try{a.updateMatchState(goal,"vendor-action");throw new AssertionError("failure swallowed");}catch(Exception expected){}
  g.fail=false;check(a.updateMatchState(goal,"vendor-action"),"retry after failure");
  check(!a.updateMatchState(goal,"vendor-action")&&!a.updateMatchState(initial,"vendor-action"),"duplicate/stale");
  a.updateMatch(goal,"vendor-action");check(g.states==1&&g.updates==1,"gateway dispatch");
  try{a.updateMatchState(goal,"");throw new AssertionError("empty action");}catch(IllegalArgumentException expected){}
  MatchState other=new MatchState(now::get);
  try{a.updateMatchState(MatchSnapshot.copyOf(other),"vendor-action");throw new AssertionError("unlinked match");}catch(IllegalStateException expected){}
  a.linkDevice(other.session,"another-test-code");
  check(a.updateMatchState(MatchSnapshot.copyOf(other),"vendor-action"),"explicit link");
  System.out.println("PASS Whistle integration seam: immutable projection, explicit calls, dedupe and retry");
 }
}
