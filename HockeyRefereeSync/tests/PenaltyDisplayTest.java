import uk.co.refereesync.*;
import java.util.function.LongSupplier;
public final class PenaltyDisplayTest {
 static void check(boolean v,String what){if(!v)throw new AssertionError(what);}
 public static void main(String[] args){
  final long[] mono={0};
  MatchState m=new MatchState(()->mono[0]);
  MatchState.Edit e=new MatchState.Edit("id","GREEN","A","",1000);
  m.recordClock(1,0,true,-1,1000000);
  m.running=true;m.baseMs=0;m.anchorMs=0;
  mono[0]=30999;
  check(PenaltyDisplay.remaining(1000,30000,m.elapsed())==1,"last millisecond");
  check(PenaltyDisplay.visible(m,e,30000,1030999),"active");
  mono[0]=31000;
  check(PenaltyDisplay.visible(m,e,30000,1031000),"at expiry");
  check(PenaltyDisplay.visible(m,e,30000,1150999),"visible for two minutes");
  check(PenaltyDisplay.signedRemaining(m,e,30000,1032000)==-1000,"one second over");
  check(PenaltyDisplay.signedRemaining(m,e,30000,1150999)==-119999,"overrun until retention ends");
  check(!PenaltyDisplay.visible(m,e,30000,1151000),"removed at boundary");
  m.recordClock(2,31000,false,-1,1031000);
  m.running=false;m.baseMs=31000;
  check(!PenaltyDisplay.visible(m,e,30000,1151000),"expires while paused");
  check(!PenaltyDisplay.visible(m,e,0,1031000),"no duration");
  check(PenaltyDisplay.remaining(1000,30000,0)==30000,"future event");
  MatchState old=new MatchState(()->mono[0]);
  old.baseMs=31000;
  check(PenaltyDisplay.visible(old,e,30000,9999999),"legacy match-time fallback");
  old.baseMs=151000;
  check(!PenaltyDisplay.visible(old,e,30000,9999999),"legacy fallback expires");
  MatchState adjusted=new MatchState(()->mono[0]);
  adjusted.recordClock(1,0,true,-1,1000000);adjusted.running=true;adjusted.anchorMs=0;
  mono[0]=20000;
  adjusted.apply(new MatchState.Edit("adjust","ADJUST","A","+10",20000,1020000));
  check(PenaltyDisplay.finishedWall(adjusted,30000)==1030000,"correction does not delay penalty finish");
  for(int seconds:new int[]{30,60,120,300}){
   final long[] tick={0};
   MatchState x=new MatchState(()->tick[0]);
   x.running=true;x.anchorMs=0;x.recordClock(1,0,true,-1,1000000);
   tick[0]=1000;
   MatchState.Edit card=new MatchState.Edit("card","GREEN","A","",1000,1001000);
   x.apply(card);
   tick[0]=400000;
   long before=PenaltyDisplay.signedRemaining(x,card,600000,1400000);
   x.apply(new MatchState.Edit("remove","ADJUST","A","-"+seconds,x.elapsed(),1400000));
   check(PenaltyDisplay.signedRemaining(x,card,600000,1400000)==before,"remove leaves penalty unchanged "+seconds);
   MatchState.Edit later=new MatchState.Edit("later","YELLOW","B","",x.elapsed(),1400000);
   x.apply(later);
   check(PenaltyDisplay.signedRemaining(x,later,120000,1400000)==120000,"new card after correction");
   x.apply(new MatchState.Edit("add","ADJUST","A","+"+seconds,x.elapsed(),1400000));
   check(PenaltyDisplay.signedRemaining(x,card,600000,1400000)==before,"add leaves penalty unchanged "+seconds);
   tick[0]+=202000;
   check(PenaltyDisplay.signedRemaining(x,card,600000,1602000)==-1000,"expiry and overrun "+seconds);
   MatchState restored=MatchState.decode(x.encode(),()->tick[0]);
   check(PenaltyDisplay.signedRemaining(restored,card,600000,1602000)==-1000,"snapshot "+seconds);
  }
  check(CornerDetails.remaining(CornerDetails.start(1000000,false),1010000)==30000,"corner wall timer");
  System.out.println("PASS completed penalty visibility, pause and boundary");
 }
}
