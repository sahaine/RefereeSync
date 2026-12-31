import uk.co.refereesync.*;
import java.util.*;
public final class WearFrameTest {
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 public static void main(String[] args){
  check(WearFrame.penaltySide(94,224)==0&&WearFrame.penaltySide(206,224)==1,"team hit targets");
  check(WearFrame.penaltySide(150,100)==-1&&WearFrame.penaltySide(5,224)==-1,"outside targets");
  List<WearFrame.Penalty> ps=Arrays.asList(
   new WearFrame.Penalty(0,1,15000,0),new WearFrame.Penalty(0,2,12000,0),
   new WearFrame.Penalty(1,2,11000,0),new WearFrame.Penalty(1,1,9000,1000000));
  WearFrame f=new WearFrame(new UUID(1,2),7,10000,60000,1001000,true,2,1,1,2,ps);
  byte[] bytes=f.encode();check(bytes.length==70+18*4,"compact frame");
  WearFrame copy=WearFrame.decode(bytes);
  check(copy.home==2&&copy.away==1&&copy.revision==7&&copy.running,"round trip");
  check(copy.soonest(0,1001000).kind==2,"home next ending");
  check(copy.soonest(1,1001000).kind==2,"active before completed");
  check(copy.soonest(1,1003000).kind==2,"completed at zero retained");
  check(copy.soonest(0,1005000).kind==1,"next active after earlier expiry");
  check(copy.elapsedAt(2000000)==60000,"period cap");
  WearFrame paused=new WearFrame(new UUID(1,2),8,10000,60000,1001000,false,0,0,1,2,ps);
  check(paused.elapsedAt(2000000)==10000,"paused clock");
  WearFrame ended=new WearFrame(new UUID(1,2),9,20000,60000,1001000,false,0,0,1,2,
    Collections.singletonList(new WearFrame.Penalty(0,1,9000,1000000)));
  check(ended.soonest(0,1119999)!=null&&ended.soonest(0,1120000)==null,"retention boundary");
  for(int n=0;n<bytes.length;n++){
   try{WearFrame.decode(Arrays.copyOf(bytes,n));throw new AssertionError("truncated "+n);}
   catch(IllegalArgumentException expected){}
  }
  byte[] bad=bytes.clone();bad[0]=99;
  try{WearFrame.decode(bad);throw new AssertionError("bad version");}catch(IllegalArgumentException expected){}
  System.out.println("PASS wear frame, next penalty per side, pause, expiry and truncation");
 }
}
