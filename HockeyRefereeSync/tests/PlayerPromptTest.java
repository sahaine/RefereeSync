import uk.co.refereesync.*;
import java.util.*;
public final class PlayerPromptTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();long[] t={1000};
  Session h=new Session(true,()->t[0],hc::add,()->{}),c=new Session(false,()->t[0],ch::add,()->{});
  h.connected();c.connected();pump(h,c,hc,ch);
  String goal=UUID.randomUUID().toString(),card=UUID.randomUUID().toString();
  h.editWithId("GOAL","A","",goal);pump(h,c,hc,ch);
  check(h.state.score("A")==1&&c.state.score("A")==1,"goal immediate");
  h.edit("ANNOTATE","A",IncidentDetails.annotation(goal,"9",0));pump(h,c,hc,ch);
  check(h.state.score("A")==1&&c.state.incidents().get(goal).target.equals("p:9:0"),"goal attribution");
  c.editWithId("YELLOW","B","",card);pump(h,c,hc,ch);
  check(h.state.incidents().containsKey(card),"card immediate");
  c.edit("ANNOTATE","B",IncidentDetails.annotation(card,"12",300000));pump(h,c,hc,ch);
  check(h.state.incidents().get(card).target.equals("p:12:300000")&&
        c.state.incidents().get(card).target.equals("p:12:300000"),"card attribution");
  String frame=Wire.pack("EDIT",h.state.session,"2",new MatchState.Edit(UUID.randomUUID().toString(),
    "ANNOTATE","B",IncidentDetails.annotation(card,"12",300000),0).encode());
  check(PacketCodec.decode(PacketCodec.encode(frame)).equals(frame),"binary annotation");
  c.edit("REMOVE","B",card);pump(h,c,hc,ch);
  c.edit("ANNOTATE","B",IncidentDetails.annotation(card,"12",300000));pump(h,c,hc,ch);
  check(!h.state.incidents().containsKey(card)&&!h.quarantined&&!c.quarantined,"removed card cannot be annotated");
  System.out.println("PASS immediate goal/card, player attribution, binary codec and removed-card safety");
 }
 static void pump(Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch){
  for(int n=0;n<500;n++){if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;}
  throw new AssertionError("not settled");
 }
}
