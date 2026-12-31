import uk.co.refereesync.*;
import java.util.*;
public final class WirePackingTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  String id=UUID.randomUUID().toString();String session=UUID.randomUUID().toString();
  String[] kinds={"GOAL","GREEN","YELLOW","RED","REMOVE","SUB","FORMAT","PERIOD"};
  String[] targets={IncidentDetails.player("999",0),IncidentDetails.player("0",86400000),
    IncidentDetails.player("12",300000),IncidentDetails.player("7",0),UUID.randomUUID().toString(),
    IncidentDetails.substitution("12","15"),"20x72","20"};
  for(int n=0;n<kinds.length;n++)for(String team:new String[]{"A","B"}){
   MatchState.Edit e=new MatchState.Edit(id,kinds[n],team,targets[n],123456);
   String f=Wire.pack("EDIT",session,"15",e.encode());
   check(PacketCodec.decode(PacketCodec.encode(f)).equals(f),"round trip "+kinds[n]);
   for(int i=0;i<PacketCodec.encode(f).length;i++){
    byte[] cut=Arrays.copyOf(PacketCodec.encode(f),i);
    try{PacketCodec.decode(cut);throw new AssertionError("truncated");}catch(java.io.IOException expected){}
   }
  }
  String[] controls={Wire.pack("CLOCK_SET",session,"2","63","true"),Wire.pack("CLOCK_REPLY",session,"64","false"),
    Wire.pack("GRANT",session,"C","64","127")};
  for(String f:controls)check(PacketCodec.decode(PacketCodec.encode(f)).equals(f),"flag control");
  String clock=Wire.pack("DELTA",session,"1","3","C",Wire.pack("123456","false","0","1700000000000"));
  String decoded=PacketCodec.decode(PacketCodec.encode(clock));
  String[] fields=Wire.unpack(decoded),c=Wire.unpack(fields[5]);
  check(c[0].equals("123456")&&c[1].equals("false")&&c[2].equals("0")&&c[3].equals("1700000000000"),"clock time preserved for timeline");
  System.out.println("PASS packed flags, player/format boundaries, truncation and clock timestamp round trip");
 }
}
