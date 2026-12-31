import uk.co.refereesync.*;
import java.util.UUID;
public final class PlayerPromptPolicyTest {
 static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
 public static void main(String[] args)throws Exception{
  check(PlayerPromptPolicy.validPlayer(false,""),"goal may be anonymous");
  for(boolean card:new boolean[]{false,true}){
   check(PlayerPromptPolicy.validPlayer(card," 12 ")&&PlayerPromptPolicy.validPlayer(card,"0"),"valid player");
   check(!PlayerPromptPolicy.validPlayer(card,"1000")&&!PlayerPromptPolicy.validPlayer(card,"x"),"invalid player");
  }
  check(!PlayerPromptPolicy.validPlayer(true,"")&&!PlayerPromptPolicy.validPlayer(true,"  ")&&
    !PlayerPromptPolicy.validPlayer(true,null),"cards require a player");
  check(PlayerPromptPolicy.DEFAULT==5,"default");
  check(PlayerPromptPolicy.enabled(5)&&PlayerPromptPolicy.timeoutMs(5)==5000,"default timeout");
  check(PlayerPromptPolicy.enabled(0)&&PlayerPromptPolicy.timeoutMs(0)==0,"manual close");
  check(!PlayerPromptPolicy.enabled(-1)&&PlayerPromptPolicy.timeoutMs(-1)==0,"disabled");
  for(int bad:new int[]{-2,3601})try{PlayerPromptPolicy.validate(bad);throw new AssertionError("invalid "+bad);}
   catch(IllegalArgumentException expected){}
  String id=UUID.randomUUID().toString();
  for(String number:new String[]{"","0","12","999"}){
   String target=IncidentDetails.player(number,120000);
   IncidentDetails.validate("GREEN",target);
   String annotation=IncidentDetails.annotation(id,number,120000);
   check(IncidentDetails.annotatedPlayer(annotation).equals(target),"annotation");
   for(MatchState.Edit e:new MatchState.Edit[]{
     new MatchState.Edit(UUID.randomUUID().toString(),"GREEN","A",target,1000),
     new MatchState.Edit(UUID.randomUUID().toString(),"ANNOTATE","A",annotation,1000)}){
    MatchState original=newState(e);
    String wire=Wire.unpack(PacketCodec.decode(PacketCodec.encode(Wire.pack("STATE",original.encode()))))[1];
    MatchState copy=MatchState.decode(wire,()->0L);
    MatchState.Edit last=copy.log.get(copy.log.size()-1);
    check(last.encode().equals(e.encode()),"event codec round trip");
   }
  }
  try{IncidentDetails.player("1000",0);throw new AssertionError("invalid player");}
   catch(IllegalArgumentException expected){}
  check(IncidentDetails.display("GREEN",IncidentDetails.player("",120000)).isEmpty(),"no invented number");
  check(IncidentDetails.penaltyMs(IncidentDetails.player("",120000))==120000,"anonymous penalty duration");
  System.out.println("PASS optional player and timeout policy");
 }
 static MatchState newState(MatchState.Edit e){
  MatchState m=new MatchState(()->0L);
  if(e.kind.equals("ANNOTATE")){
   String[] f=e.target.split(":",-1);
   m.apply(new MatchState.Edit(f[1],"GREEN","A","",1000));
  }
  m.apply(e);return m;
 }
}
