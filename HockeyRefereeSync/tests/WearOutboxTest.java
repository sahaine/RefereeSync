package uk.co.refereesync;
import java.util.*;
public final class WearOutboxTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  UUID match=UUID.randomUUID(),goal=UUID.randomUUID(),card=UUID.randomUUID();
  WearFrame f=new WearFrame(match,1,30000,60000,1000000,true,1,0,1,2,Collections.emptyList());
  WearOutbox q=new WearOutbox();
  q.add(new WearCommand(match,goal,4,1,-1,0,0,1000000,30000));
  q.add(new WearCommand(match,card,2,0,12,180,2,1000000,30000));
  q=WearOutbox.decode(q.encode());
  WearFrame projected=q.project(f,1000000);
  check(projected.home==1&&projected.away==1&&projected.soonest(0,1000000)!=null,"offline score and penalty");
  q.acknowledge(goal,1);
  check(q.project(f,1000000).away==1&&q.next().command.id.equals(card),"ack waits for snapshot");
  WearFrame confirmed=new WearFrame(match,2,30000,60000,1000001,true,1,1,1,2,
    Collections.emptyList(),Collections.singleton(goal));
  q.reconcile(WearFrame.decode(confirmed.encode()));
  check(q.entries.size()==1&&q.project(confirmed,1000001).away==1,"no double count");
  q.acknowledge(card,3);check(q.next()==null&&q.project(confirmed,1000001).soonest(0,1000001)==null,"review not projected");
  q.retry(card);check(q.next()!=null,"manual retry retains ID");
  q.discard(card);check(q.entries.isEmpty(),"discard");
  long[] mono={0},wall={1000000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->mono[0],hc::add,()->{},s->{},()->wall[0]);
  h.connected();h.toggleClock();mono[0]=30000;wall[0]+=30000;
  h.editAt("GOAL","B","",goal.toString(),5000,1005000);
  check(h.state.score("B")==1,"queued goal applied");
  MatchState.Edit recorded=h.state.incidents().get(goal.toString());
  check(recorded.at==5000&&recorded.wallAt==1005000,"original time retained");
  h.editAt("GOAL","B","",goal.toString(),5000,1005000);
  check(h.state.score("B")==1,"duplicate retry ignored");
  h.editAt("YELLOW","A",IncidentDetails.player("12",180000,2),card.toString(),10000,1010000);
  check(h.state.incidents().get(card.toString()).at==10000,"queued card time");
  System.out.println("PASS offline wear outbox, provisional scores, deduplication and original timestamps");
 }
}
