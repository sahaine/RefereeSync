import uk.co.refereesync.*;
import java.util.*;
public final class WearCommandTest {
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 public static void main(String[] args)throws Exception{
  UUID match=UUID.randomUUID(),id=UUID.randomUUID();
  WearCommand c=new WearCommand(match,id,2,1,12,180,2,1000000);
  WearCommand d=WearCommand.decode(c.encode());
  check(d.match.equals(match)&&d.id.equals(id)&&d.team().equals("B")&&d.kind().equals("YELLOW"),"identity");
  check(d.target().equals("p:12:180000:r:2")&&IncidentDetails.reason(d.target())==2,"reason");
  String a=IncidentDetails.annotation(id.toString(),"12",180000,2);
  check(IncidentDetails.annotatedPlayer(a).equals(d.target()),"annotation preserves reason");
  MatchState m=new MatchState(()->0L);
  m.apply(new MatchState.Edit(id.toString(),d.kind(),d.team(),d.target(),0,1000000));
  String frame=Wire.pack("EDIT",m.session,"1",new MatchState.Edit(id.toString(),d.kind(),d.team(),d.target(),0,1000000).encode());
  check(PacketCodec.decode(PacketCodec.encode(frame)).equals(frame),"reason wire roundtrip");
  boolean logged=false;
  for(MatchLogExport.Entry e:MatchLogExport.timeline(m))if(e.action.contains("Dissent"))logged=true;
  check(logged,"reason in log");
  check(WearCommand.ackId(WearCommand.ack(id,1)).equals(id)&&WearCommand.ackStatus(WearCommand.ack(id,1))==1,"ack");
  for(int n=0;n<50;n++)try{WearCommand.decode(Arrays.copyOf(c.encode(),n));throw new AssertionError("truncation");}
    catch(IllegalArgumentException expected){}
  for(int kind=1;kind<=3;kind++){
   WearCommand t=new WearCommand(match,UUID.randomUUID(),kind,0,0,kind==3?0:120,0,1000000);
   check(WearCommand.decode(t.encode()).kind==kind,"card kind");
  }
  try{new WearCommand(match,id,3,0,1,20,0,1);throw new AssertionError("red duration");}
   catch(IllegalArgumentException expected){}
  try{new WearCommand(match,id,1,0,1000,1,0,1);throw new AssertionError("player");}
   catch(IllegalArgumentException expected){}
  System.out.println("PASS wear card commands, reason log, acknowledgements and invalid frames");
 }
}
