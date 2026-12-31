import uk.co.refereesync.TimerAlerts;
import java.util.*;
public final class TimerAlertsTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 static Map<String,Long> times(Object... a){
  Map<String,Long> m=new LinkedHashMap<>();for(int i=0;i<a.length;i+=2)m.put((String)a[i],(Long)a[i+1]);return m;
 }
 public static void main(String[] args){
  TimerAlerts a=new TimerAlerts("",Collections.emptySet());
  check(a.observe("m",times("a",1000L,"b",2000L)).isEmpty(),"arm");
  check(a.observe("m",times("a",0L,"b",1000L)).equals(Collections.singletonList("a")),"first ends");
  check(a.observe("m",times("a",0L,"b",0L)).equals(Collections.singletonList("b")),"second ends");
  check(a.observe("m",times("a",500L,"b",0L)).isEmpty()&&a.observe("m",times("a",0L)).isEmpty(),"no repeat after correction");
  TimerAlerts restored=new TimerAlerts("m",a.fired());
  check(restored.observe("m",times("a",1000L)).isEmpty()&&restored.observe("m",times("a",0L)).isEmpty(),"restart");
  check(restored.observe("other",times("x",0L)).isEmpty(),"no stale alert");
  restored.observe("other",times("x",1000L));
  restored.observe("other",Collections.emptyMap());
  check(restored.observe("other",times("x",0L)).isEmpty(),"cancelled");
  System.out.println("PASS timer expiry alerts, pause/correction, restart and cancellation");
 }
}
