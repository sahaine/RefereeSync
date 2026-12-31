import uk.co.refereesync.*;
import java.util.*;
public final class ReconnectTimingTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args){
  long[] t={1000};ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->t[0],hc::add,()->{}),c=new Session(false,()->t[0],ch::add,()->{});
  h.connected();c.connected();pump(h,c,hc,ch);
  for(int n=0;n<40;n++){t[0]+=1500;h.checkTimeouts();c.checkTimeouts();pump(h,c,hc,ch);
   check(h.connected&&c.connected,"healthy 1.5s heartbeat");}
  t[0]+=2999;check(!h.syncHealth().equals("Delayed"),"healthy before warning");
  t[0]++;check(h.syncHealth().equals("Delayed")&&c.syncHealth().equals("Delayed"),"3s warning");
  t[0]+=1499;check(!h.checkTimeouts()&&!c.checkTimeouts(),"before 4.5s");
  t[0]++;check(h.checkTimeouts()&&c.checkTimeouts(),"4.5s silent timeout");
  check(!h.connected&&!c.connected,"both disconnected");
  RetryBudget b=new RetryBudget();for(long d:new long[]{750,1000,1500,2000,2000})check(b.nextDelayMs()==d,"retry delay");
  System.out.println("PASS 1.5s heartbeat, 3s warning, 4.5s loss and bounded retry timing");
 }
 static void pump(Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch){
  for(int n=0;n<200;n++){if(!hc.isEmpty())c.receive(hc.remove());else if(!ch.isEmpty())h.receive(ch.remove());else return;}
  throw new AssertionError("not settled");
 }
}
