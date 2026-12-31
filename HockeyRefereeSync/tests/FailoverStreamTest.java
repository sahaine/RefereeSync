package uk.co.refereesync;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;

/** Real encrypted streams, with route changes simulated by replacing sockets.
 * This verifies session resume, not Android Bluetooth hardware or discovery. */
public final class FailoverStreamTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 static final class Link implements AutoCloseable {
  Socket hs,gs;LinkHandshake.Result h,g;
  public void close(){try{hs.close();}catch(Exception ignored){}try{gs.close();}catch(Exception ignored){}}
 }
 static Link connect(byte[] token,byte[] id)throws Exception{
  Link l=new Link();ExecutorService pool=Executors.newFixedThreadPool(2);
  PairingGate hg=new PairingGate(),gg=new PairingGate();
  try(ServerSocket server=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
   l.gs=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort());l.hs=server.accept();
   l.hs.setSoTimeout(7000);l.gs.setSoTimeout(7000);
   byte[] hostId=id==null?LinkHandshake.newId():id;
   Future<LinkHandshake.Result> h=pool.submit(()->LinkHandshake.host(l.hs.getInputStream(),l.hs.getOutputStream(),l.hs,hostId,token,hg,()->{}));
   Future<LinkHandshake.Result> g=pool.submit(()->LinkHandshake.guest(l.gs.getInputStream(),l.gs.getOutputStream(),l.gs,hostId,token,gg,()->{}));
   if(token==null){
    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
    while((hg.code().isEmpty()||gg.code().isEmpty())&&System.nanoTime()<end)Thread.sleep(5);
    check(!hg.code().isEmpty()&&hg.code().equals(gg.code()),"pair code");
    hg.decide(true);gg.decide(true);
   }
   l.h=h.get(6,TimeUnit.SECONDS);l.g=g.get(6,TimeUnit.SECONDS);
   check(MessageDigest.isEqual(l.h.token,l.g.token),"resume token");return l;
  }catch(Exception e){l.close();throw e;}finally{pool.shutdownNow();}
 }
 static void pump(Link l,Session h,Session c,ArrayDeque<String> hc,ArrayDeque<String> ch)throws Exception{
  for(int n=0;n<500;n++){
   check(!(h.canEdit()&&c.canEdit()),"dual master");
   if(!hc.isEmpty()){l.h.frames.write(hc.remove());c.receive(l.g.frames.read());}
   else if(!ch.isEmpty()){l.g.frames.write(ch.remove());h.receive(l.h.frames.read());}
   else return;
  }throw new AssertionError("did not settle");
 }
 public static void main(String[] args)throws Exception{
  ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();long[] t={1000};
  Session h=new Session(true,()->t[0],hc::add,()->{}),c=new Session(false,()->t[0],ch::add,()->{});
  byte[] token,id;
  try(Link l=connect(null,null)){
   token=l.h.token;id=l.h.id;h.connected();c.connected();pump(l,h,c,hc,ch);
   c.edit("GOAL","B","");pump(l,h,c,hc,ch);check(c.canEdit()&&h.state.score("B")==1,"guest owns");
  }
  h.disconnected();c.disconnected();hc.clear();ch.clear();
  c.edit("YELLOW","B",IncidentDetails.player("12",300000));
  check(c.pendingCount()==1,"offline journal");
  try(Link l=connect(token,id)){
   h.connected();c.connected();pump(l,h,c,hc,ch);
   check(h.ready&&c.ready&&h.state.incidents().size()==2&&c.pendingCount()==0,"resumed journal");
   h.edit("GOAL","A","");pump(l,h,c,hc,ch);
   check(h.canEdit()&&!c.canEdit()&&c.state.score("A")==1,"handover after resume");
  }
  h.disconnected();c.disconnected();hc.clear();ch.clear();
  try(Link l=connect(token,id)){
   h.connected();c.connected();pump(l,h,c,hc,ch);
   check(h.ready&&c.ready&&c.state.score("A")==1&&c.state.score("B")==1,"second resume");
  }
  System.out.println("PASS encrypted stream replacement, offline journal, repeated resume and master handover (simulated routes)");
 }
}
