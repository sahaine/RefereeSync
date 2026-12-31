import uk.co.refereesync.*;
import java.util.*;
public final class IntervalClockTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  HockeyMatchTest.Pair p=new HockeyMatchTest.Pair();
  p.h.edit("FORMAT","A","4x1");p.pump();p.h.toggleClock();p.pump();
  check(p.h.state.breakRemaining()==0,"no interval while playing");
  p.advance(60000);
  check(p.h.state.breakRemaining()==120000&&p.c.state.breakRemaining()==120000,"first interval starts on both");
  p.advance(30000);
  check(p.h.state.breakRemaining()==90000&&p.c.state.breakRemaining()==90000,"countdown ticks");
  String frame=Wire.pack("STATE",p.h.state.encode());
  MatchState restored=MatchState.decode(Wire.unpack(PacketCodec.decode(PacketCodec.encode(frame)))[1],()->p.time);
  check(restored.breakRemaining()==90000,"snapshot preserves interval progress");
  p.h.edit("PERIOD","A","2");p.pump();
  check(p.h.state.breakRemaining()==0&&p.c.state.breakRemaining()==0,"next period clears interval");
  p.h.toggleClock();p.pump();p.advance(60000);
  check(p.h.state.breakRemaining()==600000&&p.c.state.breakRemaining()==600000,"halfway interval");
  p.advance(600000);check(p.h.state.period()==3&&p.c.state.period()==3&&!p.h.state.running,
      "halfway interval automatically advances without starting clock");
  p.h.toggleClock();p.pump();p.advance(60000);
  check(p.h.state.breakRemaining()==120000,"third interval");
  p.advance(120000);check(p.h.state.period()==4&&!p.h.state.running,"third interval advances");
  p.h.toggleClock();p.pump();p.advance(60000);
  check(!p.h.state.canAdvance()&&p.h.state.breakRemaining()==0,"no final interval");
  System.out.println("PASS interval countdown, automatic advance, halfway break, sync, snapshot and final period");
 }
}
