import uk.co.refereesync.*;
import java.util.*;
public final class ClockHistoryTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  long[] time={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->time[0],hc::add,()->{},x->{},()->1700000000000L+time[0]),
   c=new Session(false,()->time[0],ch::add,()->{},x->{},()->1700000000000L+time[0]);
  h.connected();c.connected();pump(h,c,hc,ch);
  check(h.state.clockButtonLabel().equals("Start timer"),"initial label");
  h.toggleClock();pump(h,c,hc,ch);
  check(h.state.clockButtonLabel().equals("Pause timer")&&c.state.clockButtonLabel().equals("Pause timer"),"running label");
  time[0]+=5000;c.toggleClock();pump(h,c,hc,ch);
  check(h.state.clockButtonLabel().equals("Resume timer")&&c.state.clockButtonLabel().equals("Resume timer"),"paused label");
  time[0]+=2000;c.toggleClock();pump(h,c,hc,ch);
  check(h.state.clockEvents.size()==3&&c.state.clockEvents.size()==3,"both histories");
  for(int i=0;i<3;i++){
   MatchState.ClockEvent a=h.state.clockEvents.get(i),b=c.state.clockEvents.get(i);
   check(a.revision==b.revision&&a.at==b.at&&a.running==b.running,"delta history");
  }
  check(h.state.clockEvents.get(0).running&&!h.state.clockEvents.get(1).running&&h.state.clockEvents.get(2).running,"sequence");
  check(h.state.clockEvents.get(1).at==5000&&h.state.clockEvents.get(2).at==5000,"paused time");
  check(h.state.clockEvents.get(0).pausedMs==-1&&h.state.clockEvents.get(2).pausedMs==2000&&
        c.state.clockEvents.get(2).pausedMs==2000,"resume duration on both peers");
  String state=Wire.pack("STATE",h.state.encode());
  MatchState decoded=MatchState.decode(Wire.unpack(PacketCodec.decode(PacketCodec.encode(state)))[1],()->time[0]);
  check(decoded.clockEvents.size()==3&&decoded.clockEvents.get(2).revision==h.state.revision&&
        decoded.clockEvents.get(2).pausedMs==2000,"snapshot codec");
  h.disconnected();c.disconnected();h.toggleClock();
  check(h.state.running,"non-master cannot change offline clock");
  h.connected();c.connected();pump(h,c,hc,ch);h.toggleClock();pump(h,c,hc,ch);
  check(c.state.clockEvents.size()==4&&!c.state.running,"reconnect full history");
  MatchState many=new MatchState(()->0L);
  for(int i=1;i<=MatchState.MAX_CLOCK_EVENTS+3;i++){many.revision=i;many.recordClock(i,0,(i&1)==1);}
  MatchState restored=MatchState.decode(many.encode(),()->0L);
  check(restored.clockEvents.size()==MatchState.MAX_CLOCK_EVENTS&&restored.clockEventsDropped==3,"bounded history");
  System.out.println("PASS clock history: start/pause/resume, both peers, snapshot, reconnect, bounded retention");
 }
 static void pump(Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch){
  for(int i=0;i<300;i++){if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;}
  throw new AssertionError("did not settle");
 }
}
