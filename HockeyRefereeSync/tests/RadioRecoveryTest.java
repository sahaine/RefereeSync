package uk.co.refereesync;
import java.util.*;
public final class RadioRecoveryTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  check(TransportPolicy.radioRestored(true,false,false)==TransportPolicy.RadioAction.LISTEN,"host reopens listener");
  check(TransportPolicy.radioRestored(true,true,true)==TransportPolicy.RadioAction.LISTEN,"host listens while Wi-Fi linked");
  check(TransportPolicy.radioRestored(false,false,false)==TransportPolicy.RadioAction.SEARCH,"guest rescans");
  check(TransportPolicy.radioRestored(false,true,true)==TransportPolicy.RadioAction.CACHE,"cache fallback on Wi-Fi");
  check(TransportPolicy.radioRestored(false,true,false)==TransportPolicy.RadioAction.NONE,"do not disrupt active radio");
  Map<String,Long> failures=new HashMap<>();failures.put("B:peer",100L);failures.put("W:peer",100L);
  TransportPolicy.clearRadioFailures(failures);
  check(!failures.containsKey("B:peer")&&failures.containsKey("W:peer"),"only radio cooldown reset");
  List<TransportPolicy.Option> options=Arrays.asList(
   new TransportPolicy.Option("I:peer",TransportPolicy.Route.INTERNET,-1),
   new TransportPolicy.Option("B:peer",TransportPolicy.Route.RADIO,-1),
   new TransportPolicy.Option("W:peer",TransportPolicy.Route.LOCAL,100));
  check(TransportPolicy.rank(options,101).get(0).key.equals("B:peer"),"Bluetooth fallback with Wi-Fi unavailable");
  check(TransportPolicy.rank(options,1600).get(0).key.equals("W:peer"),"prefer Wi-Fi after recovery");
  check(TransportPolicy.rank(Arrays.asList(
   new TransportPolicy.Option("W:peer",TransportPolicy.Route.LOCAL,100),
   new TransportPolicy.Option("B:peer",TransportPolicy.Route.RADIO,100),
   new TransportPolicy.Option("I:peer",TransportPolicy.Route.INTERNET,-1)),101).get(0).key.equals("I:peer"),"internet fallback");
  check(TransportPolicy.relayRetryDelay(0)==5000&&TransportPolicy.relayRetryDelay(1)==10000&&
   TransportPolicy.relayRetryDelay(2)==20000&&TransportPolicy.relayRetryDelay(100)==30000&&
   TransportPolicy.relayRetryDelay(-1)==5000,"bounded cloud retry backoff");
  System.out.println("PASS radio lifecycle decisions, cooldown reset and fallback ordering (not physical radios)");
 }
}
