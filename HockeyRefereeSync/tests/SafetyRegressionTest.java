import uk.co.refereesync.*;
import java.util.*;
import java.io.*;
import java.nio.file.*;

public class SafetyRegressionTest {
    static long now=1000;
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static Session guest(MatchState m,String journal){
        Session c=new Session(false,()->now,x->{},()->{});
        c.restore(Wire.pack("C",m.encode(),journal,"false",Long.toString(System.currentTimeMillis()),"false","false"));
        return c;
    }
    static void recovery(){
        MatchState m=new MatchState(()->now);Session c=guest(m,"");c.holdForRecovery();c.connected();
        c.receive(Wire.pack("GRANT",m.session,"C","2","1"));
        c.receive(Wire.pack("STATE",m.encode()));
        check(!c.canEdit()&&c.quarantined&&c.syncHealth().equals("Recovery required"),"recovery bypass");
        Session restored=new Session(false,()->now,x->{},()->{});restored.restore(c.save());
        check(!restored.canEdit()&&restored.syncHealth().equals("Recovery required"),"hold after restart");
    }
    static void collisions(){
        MatchState m=new MatchState(()->now);m.owner="C";m.epoch=2;m.revision=2;
        String id=UUID.randomUUID().toString();
        MatchState.Edit goal=new MatchState.Edit(id,"GOAL","A","",0);
        MatchState.Edit card=new MatchState.Edit(id,"RED","B","",0);m.apply(goal);
        MatchState local=m.copy(()->now);local.log.set(0,card);local.revision=1;
        Session c=guest(local,Wire.pack(card.encode()));c.connected();c.receive(Wire.pack("STATE",m.encode()));
        check(c.quarantined&&c.pendingCount()==1&&c.state.log.get(0).kind.equals("RED"),"guest collision lost");
        Session h=new Session(true,()->now,x->{},()->{});h.state=m;h.connected();
        h.receive(Wire.pack("HELLO",m.session,"2","","false","18","2","1",m.prefixProof(1)));
        h.receive(Wire.pack("EDIT",m.session,"2",card.encode()));
        check(h.quarantined&&h.state.log.get(0).kind.equals("GOAL"),"host collision accepted");
    }
    static class Pair {
        ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
        Session h=new Session(true,()->now,hc::add,()->{}),c=new Session(false,()->now,ch::add,()->{});
        Pair(){h.connected();c.connected();pump();}
        void pump(){int n=0;while(!hc.isEmpty()||!ch.isEmpty()){
            if(++n>500)throw new AssertionError("loop");
            if(!hc.isEmpty())c.receive(hc.remove());if(!ch.isEmpty())h.receive(ch.remove());
        }}
    }
    static void ack(){
        Pair p=new Pair();check(p.h.syncHealth().equals("Synced"),"initial ACK");
        check(p.c.peerConfirmedRevision()==p.c.state.revision,"guest initial host confirmation");
        long guestConfirmed=p.c.peerConfirmedRevision();
        p.h.edit("GOAL","A","");check(p.h.syncHealth().equals("Sync pending"),"premature synced");
        p.c.receive(p.hc.remove());check(p.h.syncHealth().equals("Sync pending"),"before ACK");
        check(p.c.peerConfirmedRevision()==p.c.state.revision&&p.c.peerConfirmedRevision()>guestConfirmed,"guest host revision advanced");
        p.ch.remove(); // lose the explicit ACK; the next guest ping must confirm.
        now+=3000;p.c.checkTimeouts();p.pump();
        check(p.h.syncHealth().equals("Synced"),"cumulative ACK recovery");
        long confirmedBefore=p.c.peerConfirmedRevision();
        p.c.edit("GOAL","B","");
        check(p.c.peerConfirmedRevision()==confirmedBefore,"optimistic edit not confirmed");
        p.pump();
        check(p.c.peerConfirmedRevision()==p.c.state.revision,"guest confirmed committed edit");
        p.h.receive(Wire.pack("ACK",p.h.state.session,Long.toString(p.h.state.epoch),"999999"));
        check(p.h.peerConfirmedRevision()==p.h.state.revision,"future ACK accepted");
    }
    static void pending()throws Exception{
        Pair p=new Pair();p.c.edit("GOAL","B","");p.h.receive(p.ch.remove());p.hc.clear();
        p.h.disconnected();p.c.disconnected();check(p.c.reviewIntent()!=null,"tap lost");
        String id=p.c.reviewIntent().id;Path dir=Files.createTempDirectory("review-intent");
        try{
            JournalStore store=new JournalStore(dir.toFile());String saved=p.c.save();store.save(saved);
            String loaded=new JournalStore(dir.toFile()).load().value;check(saved.equals(loaded),"journal roundtrip");
            Session restored=new Session(false,()->now,p.ch::add,()->{});restored.restore(loaded);p.c=restored;
            check(p.c.reviewIntent()!=null&&p.c.reviewIntent().id.equals(id),"review restore");
            p.h.connected();p.c.connected();p.pump();
            check(p.h.state.score("B")==0&&p.c.reviewIntent()!=null,"tap auto replayed");
            p.c.retryReview();p.pump();check(p.h.state.score("B")==1&&p.c.reviewIntent()==null,"explicit retry");
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){paths.sorted(Comparator.reverseOrder()).forEach(x->{try{Files.delete(x);}catch(IOException ignored){}});}}
    }
    static void clock(){
        Pair p=new Pair();p.h.toggleClock();p.pump();String before=p.c.displayFingerprint();
        p.c.receive(Wire.pack("TIME",p.c.state.session,Long.toString(p.c.state.epoch),Long.toString(p.c.state.revision),"1000"));
        check(!before.equals(p.c.displayFingerprint()),"clock UI fingerprint unchanged");p.pump();
    }
    static class Fake implements Closeable{boolean closed;public void close(){closed=true;}}
    static void fences(){
        StreamGuard g=new StreamGuard();Fake old=new Fake(),fresh=new Fake();
        long a=g.begin(old),b=g.begin(fresh);g.closeIfCurrent(a);g.clear(a);
        check(!fresh.closed&&g.current(b)&&!g.current(a),"stale writer closed new socket");
        g.closeIfCurrent(b);check(fresh.closed,"current socket not closed");
        RetryBudget r=new RetryBudget();for(long d:new long[]{750,1000,1500,2000,2000})check(r.nextDelayMs()==d,"backoff");
        check(r.nextDelayMs()==-1&&r.nextDelayMs()==-1,"retry limit");r.reset();check(r.nextDelayMs()==750,"sync reset");
    }
    public static void main(String[] args)throws Exception{
        recovery();collisions();ack();pending();clock();fences();
        System.out.println("PASS: six safety regressions: recovery hold, edit collisions, durable ACK, stale streams, clock view, pending taps and retry budget");
    }
}
