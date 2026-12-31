import uk.co.refereesync.DoubleTapGate;
public final class DoubleTapGateTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args){
  DoubleTapGate g=new DoubleTapGate();
  check(!g.tap(1000,10,10,48),"single ignored");
  check(g.tap(1450,12,12,48),"double accepted at boundary");
  check(!g.tap(1500,10,10,48),"third tap starts new pair");
  check(!g.tap(2000,10,10,48),"late tap starts new pair");
  check(!g.tap(2100,100,10,48),"distant tap starts new pair");
  g.cancel();check(!g.tap(2200,100,10,48),"cancel resets");
  System.out.println("PASS double tap timing, distance and cancellation");
 }
}
