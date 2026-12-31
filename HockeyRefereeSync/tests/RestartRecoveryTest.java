package uk.co.refereesync;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class RestartRecoveryTest {
 static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
 public static void main(String[] args)throws Exception{
  long[] time={1000},wall={1700000000000L};
  Session h=new Session(true,()->time[0],s->{},()->{},s->{},()->wall[0]);
  h.toggleClock();time[0]+=10000;wall[0]+=10000;h.edit("GOAL","A","");
  String id=h.state.session,saved=h.save();long elapsed=h.state.elapsed();
  time[0]+=60000;wall[0]+=60000;
  Session restored=new Session(true,()->time[0],s->{},()->{},s->{},()->wall[0]);
  restored.restore(saved);restored.holdForRestart();
  check(restored.state.session.equals(id)&&restored.state.score("A")==1,"preserve match");
  check(!restored.state.running&&restored.state.elapsed()==elapsed,"pause at checkpoint, not wall time");
  check(!restored.canEdit()&&restored.canRecoverLocal(),"explicit recovery required");
  check(restored.releaseRecoveryForLocal()&&restored.canEdit(),"clean recovery");
  MatchState local=restored.state.detach(()->time[0]);
  check(local.session.equals(id)&&local.score("A")==1,"independent retains match");
  Session damaged=new Session(true,()->time[0],s->{},()->{});
  damaged.restore(saved);damaged.holdForRecovery();
  check(!damaged.canRecoverLocal()&&!damaged.releaseRecoveryForLocal(),"damaged checkpoint cannot bypass hold");
  Path dir=Files.createTempDirectory("match-archive-test");
  try{
   File archive=new MatchArchive(dir.toFile()).save(local);
   MatchState copy=MatchState.decode(new String(Files.readAllBytes(archive.toPath()),java.nio.charset.StandardCharsets.UTF_8),()->0L);
   check(copy.session.equals(id)&&copy.score("A")==1,"archive round trip");
  }finally{try(java.util.stream.Stream<Path> files=Files.walk(dir)){
   files.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException e){throw new RuntimeException(e);}});
  }}
  System.out.println("PASS restart hold, clock freeze, explicit recovery and archive");
 }
}
