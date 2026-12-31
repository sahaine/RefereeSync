import uk.co.refereesync.*;
import java.util.*;
public final class WireSizeReport {
 static void report(String name,int payload){
  System.out.println(name+" compact frame: "+(payload+2)+" bytes; AES-GCM record: "+(payload+20)+" bytes");
 }
 public static void main(String[] args)throws Exception{
  MatchState m=new MatchState(()->0L);String id="123e4567-e89b-12d3-a456-426614174000";
  CompactFrames c=new CompactFrames();c.encode(Wire.pack("STATE",m.encode()));
  String[] kinds={"GOAL","YELLOW","SUB","FORMAT","PERIOD"};
  String[] targets={"",IncidentDetails.player("12",300000),IncidentDetails.substitution("12","15"),"4x15","2"};
  for(int i=0;i<kinds.length;i++){
   MatchState.Edit e=new MatchState.Edit(id,kinds[i],"B",targets[i],123456);
   String frame=Wire.pack("DELTA",m.session,"1","2","E",e.encode());
   report(kinds[i],c.encode(frame).length);
  }
  String pause=Wire.pack("DELTA",m.session,"1","3","C",Wire.pack("123456","false","0","1700000000000"));
  String resume=Wire.pack("DELTA",m.session,"1","4","C",Wire.pack("123456","true","125001","0"));
  report("PAUSE",c.encode(pause).length);
  report("RESUME",c.encode(resume).length);
  System.out.println("Compact frame uses 2-byte length; AES-GCM record uses 4-byte length + 16-byte tag instead. Excludes radio/network overhead.");
 }
}
