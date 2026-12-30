import uk.co.refereesync.*;
import android.os.Handler;
import android.content.Context;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
/** Real production WifiLink, TLS, frames and Session over OS TCP sockets.
 * Android network selection, handler and keystore are test adapters, not phones. */
public class WifiTransportIntegrationTest {
 static final ExecutorService serial=Executors.newSingleThreadExecutor();
 static final Handler handler=new Handler(serial);
 static class Peer implements MatchTransport.Listener {
  WifiLink link;Session session;volatile String closed="";volatile boolean opened;
  Peer(boolean host){
   session=new Session(host,()->System.nanoTime()/1000000L,s->link.send(s),()->{});
   link=new WifiLink(new Context(),this,handler);
  }
  public void opened(String n,String a){opened=true;session.connected();}
  public void frame(String f){session.receive(f);}
  public void closed(String r){closed=r;session.disconnected();}
 }
 interface Check {boolean ok();}
 static boolean onEngine(Check c){try{return serial.submit(()->c.ok()).get(2,TimeUnit.SECONDS);}catch(Exception e){return false;}}
 static void waitFor(Check c,String description)throws Exception{
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
  while(System.nanoTime()<end){if(c.ok())return;Thread.sleep(20);}
  throw new AssertionError("Timed out: "+description);
 }
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] a)throws Exception{
  Peer h=new Peer(true),g=new Peer(false);
  try{
   h.link.listen();waitFor(()->h.link.pairingCode().length()==64,"host listen");
   String good=h.link.pairingCode();
   String bad=(good.charAt(0)=='0'?"1":"0")+good.substring(1);
   g.link.connect("127.0.0.1",bad);
   waitFor(()->!g.closed.isEmpty(),"wrong secret rejected");
   check(!g.opened,"wrong secret must not open");
   g.closed="";g.link.connect("127.0.0.1",good);
   waitFor(()->onEngine(()->h.session.ready&&g.session.ready),"two-sided handshake; guest error="+g.closed);
   check(h.session.state.session.equals(g.session.state.session),"same match");
   serial.submit(()->h.session.edit("GOAL","A","")).get();
   waitFor(()->onEngine(()->g.session.state.score("A")==1),"goal replication");
   serial.submit(()->g.session.edit("GOAL","B","")).get();
   waitFor(()->onEngine(()->h.session.state.score("B")==1&&g.session.state.score("B")==1),"lock handover and guest goal");
   g.link.stop();serial.submit(()->g.session.disconnected()).get();
   waitFor(()->onEngine(()->!h.session.connected),"host sees dropped socket");
   g.link.connect("127.0.0.1",good);
   waitFor(()->onEngine(()->h.session.ready&&g.session.ready),"reconnect");
   check(onEngine(()->h.session.state.score("A")==1&&g.session.state.score("B")==1),"scores preserved");
   System.out.println("PASS production WifiLink: wrong secret rejected, TLS, HELLO/STATE, bidirectional edit, lock and reconnect");
  }finally{h.link.destroy();g.link.destroy();
   Thread.sleep(300);serial.shutdownNow();}
 }
}
