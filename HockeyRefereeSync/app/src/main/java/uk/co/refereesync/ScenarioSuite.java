package uk.co.refereesync;

import java.util.*;
import java.util.function.*;

/**
 * Isolated deterministic protocol fault laboratory. No Android APIs, real match
 * data, sockets or UI state are touched. Both the JVM runner and app use this.
 */
public final class ScenarioSuite {
    public static final class Report {
        public int passed,failed,assertions;
        public final ArrayList<String> failures=new ArrayList<>();
        public final ArrayList<String> results=new ArrayList<>();
        public String text(){
            StringBuilder b=new StringBuilder("Scenario tests: "+passed+" passed, "+failed+" failed; "+assertions+" assertions.\n");
            for(String s:results)b.append(s).append('\n');return b.toString();
        }
    }
    private interface Case { void run(); }
    private final Report report=new Report();
    private void test(String name,Case c){
        try{c.run();report.passed++;report.results.add("PASS "+name);}
        catch(Throwable e){report.failed++;String s="FAIL "+name+": "+e.getClass().getSimpleName()+" "+e.getMessage();
            report.results.add(s);report.failures.add(s);}
    }
    private void check(boolean v,String why){report.assertions++;if(!v)throw new AssertionError(why);}
    private static final class Frame {
        final int from;final String data,type;
        Frame(int from,String data){
            this.from=from;this.data=data;
            String t;try{t=Wire.unpack(data)[0];}catch(RuntimeException e){t="INVALID";}type=t;
        }
    }
    private final class Pair {
        long time=1000;
        final Node h=new Node(0),c=new Node(1);
        final ArrayDeque<Frame> wire=new ArrayDeque<>();
        final boolean[] up={false,false};
        String duplicate="",drop="";
        int dropped=0,delivered=0,blackholeMask=0;
        final Map<String,Integer> counts=new HashMap<>();
        final ArrayDeque<String> trace=new ArrayDeque<>();
        final class Node {
            final int side;Session s;String saved;Outage sim;int failures;
            Node(int side){this.side=side;fresh();}
            void fresh(){
                s=new Session(side==0,()->time,f->send(side,f),()->save(),m->{});
                save();
                sim=new Outage(()->time,f->send(side,f),()->s.disconnected(),()->s.connected(),
                    ()->{failures++;s.disconnected();},m->{});
            }
            void save(){if(s!=null)saved=s.save();}
            void restart(){
                String checkpoint=saved;
                fresh();s.restore(checkpoint);saved=checkpoint;
            }
        }
        void note(String m){trace.add(m);if(trace.size()>18)trace.remove();}
        void send(int from,String f){
            // Run all simulated traffic through the same binary codec used by radios.
            try{f=PacketCodec.decode(PacketCodec.encode(f));}catch(java.io.IOException ex){throw new AssertionError("Codec: "+ex);}
            Frame x=new Frame(from,f);counts.put(x.type,counts.getOrDefault(x.type,0)+1);
            if(!up[0]||!up[1]||(blackholeMask&(1<<from))!=0||x.type.equals(drop)){dropped++;note("drop "+from+" "+x.type);
                if(x.type.equals(drop))drop="";return;}
            wire.add(x);note("queue "+from+" "+x.type);
            if(x.type.equals(duplicate)){wire.add(x);duplicate="";}
        }
        void invariant(){
            check(!(h.s.canEdit()&&c.s.canEdit()),"two edit masters; "+trace);
            for(Node n:new Node[]{h,c})if(n.s.state!=null){
                HashSet<String> ids=new HashSet<>();
                for(MatchState.Edit e:n.s.state.log)check(ids.add(e.id),"duplicate ID; "+trace);
            }
        }
        void connect(){
            up[0]=up[1]=true;h.s.connected();c.s.connected();invariant();
        }
        boolean step(){
            Frame x=wire.poll();if(x==null)return false;
            Node n=x.from==0?c:h;
            if(up[1-x.from]){
                note("deliver "+x.from+" "+x.type);delivered++;
                if(!n.sim.consume(x.data))n.s.receive(x.data);
            } else {dropped++;note("late drop "+x.type);}
            invariant();return true;
        }
        void drain(){
            int n=0;while(step())if(++n>500)throw new AssertionError("message loop "+trace);
        }
        void down(int which,boolean crash){
            Node n=which==0?h:c;up[which]=false;n.sim.reset();
            if(crash)n.restart();else n.s.disconnected();
            note((crash?"crash ":"down ")+which);invariant();
        }
        void settleDisconnect(){
            for(int i=0;i<2;i++){
                Node n=i==0?h:c;
                if(up[i]){up[i]=false;n.sim.reset();n.s.disconnected();}
            }
            wire.clear();invariant();
        }
        void tick(long ms){
            time+=ms;h.sim.tick();c.sim.tick();
            if(h.s.checkTimeouts()){up[0]=false;h.sim.reset();note("heartbeat timeout host");}
            if(c.s.checkTimeouts()){up[1]=false;c.sim.reset();note("heartbeat timeout guest");}
            invariant();
        }
        Set<String> ids(){
            Set<String> ids=new HashSet<>();
            for(Node n:new Node[]{h,c})if(n.s.state!=null)for(MatchState.Edit e:n.s.state.log)ids.add(e.id);
            return ids;
        }
        void converged(Set<String> required){
            drain();invariant();
            check(h.s.ready&&c.s.ready,"not ready "+h.s.summary()+" / "+c.s.summary()+" "+trace);
            check(h.s.state!=null&&c.s.state!=null,"missing state");
            check(h.s.state.session.equals(c.s.state.session)&&h.s.state.epoch==c.s.state.epoch&&
                h.s.state.owner.equals(c.s.state.owner),"lock mismatch "+trace);
            check(h.s.state.log.size()==c.s.state.log.size(),"log size mismatch "+trace);
            for(int i=0;i<h.s.state.log.size();i++)check(h.s.state.log.get(i).encode().equals(c.s.state.log.get(i).encode()),"log mismatch "+trace);
            check(ids().containsAll(required),"lost committed edit "+trace);
            check(c.s.pendingCount()==0,"unacknowledged journal "+trace);
            check(h.s.canEdit()^c.s.canEdit(),"not exactly one owner "+trace);
        }
        void start(boolean guestOwner){
            connect();converged(Collections.emptySet());
            h.s.edit("GOAL","A","");drain();
            if(guestOwner){c.s.edit("YELLOW","B","");drain();}
            check(guestOwner?c.s.canEdit():h.s.canEdit(),"initial owner");
        }
    }
    private void matrix(boolean guestOwner,int side,boolean crash){
        Pair p=new Pair();p.start(guestOwner);
        Set<String> before=p.ids();
        if(side==2){p.down(0,crash);p.down(1,crash);}
        else {p.down(side,crash);} // survivor has not yet noticed the socket loss
        Pair.Node owner=guestOwner?p.c:p.h, follower=guestOwner?p.h:p.c;
        owner.s.edit("GOAL","B","");p.invariant();
        check(owner.s.state.score("B")==1,"offline owner could not edit");
        int followerCount=follower.s.state.log.size();follower.s.edit("RED","A","");p.invariant();
        check(follower.s.state.log.size()==followerCount,"offline follower edited");
        before.addAll(p.ids());p.settleDisconnect();p.connect();p.converged(before);
        check(p.h.s.state.score("B")==1,"offline goal missing");
    }
    private void cut(boolean reverse,int cut,int side,boolean crash){
        Pair p=new Pair();p.start(reverse);
        if(reverse)p.h.s.edit("RED","A","");else p.c.s.edit("GOAL","B","");
        for(int i=0;i<cut;i++)if(!p.step())break;
        Set<String> committed=p.ids();
        if(side==2){p.down(0,crash);p.down(1,crash);}else p.down(side,crash);
        p.settleDisconnect();p.connect();p.converged(committed);
        // The recovered owner must be able to make another edit.
        Pair.Node owner=p.h.s.canEdit()?p.h:p.c;
        owner.s.edit("GREEN","A","");p.drain();p.converged(committed);
    }
    private void overlap(){
        Pair p=new Pair();p.start(true);
        p.h.s.edit("GOAL","A",""); // host asks for release
        p.c.s.edit("GOAL","B",""); // guest still owns until release arrives
        Set<String> ids=p.ids();p.drain();p.converged(ids);
        check(p.h.s.state.score("B")==1,"in-flight guest edit lost");
        check(p.h.s.state.score("A")==2,"host requested goal lost");
    }
    private void duplicates(String type){
        Pair p=new Pair();p.start(false);p.duplicate=type;
        p.c.s.edit("GOAL","B","");p.drain();p.converged(p.ids());
        check(p.h.s.state.score("B")==1,"duplicate goal for "+type);
        if(type.equals("RELEASED")||type.equals("REVOKE")){
            // These types occur on the reverse transfer; exercised below instead.
            throw new AssertionError("invalid test");
        }
    }
    private void reverseDuplicates(String type){
        Pair p=new Pair();p.start(true);p.duplicate=type;
        p.h.s.edit("RED","B","");p.drain();p.converged(p.ids());
        check(p.h.s.state.incidents().size()==3,"duplicate reverse "+type);
    }
    private void virtual(int initiator,int sec,boolean simultaneous){
        Pair p=new Pair();p.start(true);
        if(initiator==0)p.h.sim.begin(sec);else p.c.sim.begin(sec);
        if(simultaneous){if(initiator==0)p.c.sim.begin(sec);else p.h.sim.begin(sec);}
        p.drain();check(p.h.sim.active()&&p.c.sim.active(),"blackout not on both ends");
        check(!p.h.s.connected&&!p.c.s.connected,"logical link still up");
        p.c.s.edit("GOAL","B","");Set<String> ids=p.ids();
        for(int i=0;i<sec;i++){p.tick(1000);p.drain();}
        check(!p.h.sim.active()&&!p.c.sim.active(),"blackout did not end");
        p.converged(ids);check(p.h.s.state.score("B")==1,"virtual offline goal lost");
    }
    private void lostSimControl(){
        Pair p=new Pair();p.start(false);p.drop="SIM_BEGIN";p.h.sim.begin(5);p.drain();
        p.tick(5000);p.drain();p.tick(10001);p.drain();
        check(p.h.failures==1&&!p.h.sim.active(),"missing control did not time out");
        p.settleDisconnect();p.connect();p.converged(p.ids());
    }
    private void malformed(){
        Pair p=new Pair();p.start(false);Set<String> ids=p.ids();
        p.c.s.receive("%%%bad");check(!p.c.s.canEdit(),"malformed did not freeze guest");p.invariant();
        p.settleDisconnect();p.connect();p.converged(ids);
        p.h.s.receive(Wire.pack("EDIT",p.h.s.state.session,"999",new MatchState.Edit("fake","GOAL","B","",0).encode()));
        p.drain();check(p.h.s.state.score("B")==0,"stale epoch applied");p.converged(ids);
    }
    private void silent(boolean guestOwner,int mask){
        Pair p=new Pair();p.start(guestOwner);p.blackholeMask=mask;
        Pair.Node owner=guestOwner?p.c:p.h;
        owner.s.edit("GOAL","B","");Set<String> ids=p.ids();
        for(int i=0;i<35;i++){p.tick(1000);p.drain();}
        check(!p.h.s.connected&&!p.c.s.connected,"silent loss not detected "+p.trace);
        p.settleDisconnect();p.blackholeMask=0;p.connect();p.converged(ids);
        check(p.h.s.state.score("B")==1,"silent loss discarded edit");
    }
    private void offlineRestart(boolean guestOwner,int side){
        Pair p=new Pair();p.start(guestOwner);p.down(0,false);p.down(1,false);p.settleDisconnect();
        Pair.Node owner=guestOwner?p.c:p.h;owner.s.edit("GOAL","B","");Set<String> ids=p.ids();
        (side==0?p.h:p.c).restart();p.invariant();
        p.connect();p.converged(ids);check(p.h.s.state.score("B")==1,"offline restart lost goal");
    }
    private void staleSnapshot(){
        Pair p=new Pair();p.start(true);
        String stale=Wire.pack("STATE",p.c.s.state.encode());
        p.h.s.edit("RED","A","");p.drain();Set<String> ids=p.ids();
        p.c.s.receive(stale);p.invariant();p.converged(ids);
        check(!p.c.s.canEdit()&&p.h.s.canEdit(),"stale lock restored");
    }
    private void staleSameEpoch(){
        Pair p=new Pair();p.start(false);
        p.h.s.toggleClock();p.drain();
        String old=Wire.pack("STATE",p.c.s.state.encode());
        long epoch=p.c.s.state.epoch;
        p.h.s.edit("GOAL","B","");p.h.s.toggleClock();p.drain();
        check(!p.c.s.state.running&&p.c.s.state.score("B")==1,"setup");
        p.c.s.receive(old);p.invariant();
        check(p.c.s.state.epoch==epoch&&!p.c.s.state.running&&p.c.s.state.score("B")==1,
            "same-epoch stale state rolled back score or clock");
        p.converged(p.ids());
    }
    private void conflictingSnapshot(){
        Pair p=new Pair();p.start(true);
        MatchState bad=p.c.s.state.copy(()->p.time);bad.owner="H";
        p.c.s.receive(Wire.pack("STATE",bad.encode()));
        check(p.c.s.quarantined&&!p.c.s.canEdit(),"conflicting lock not quarantined");
        p.down(1,true);p.settleDisconnect();
        check(!p.c.s.canEdit(),"quarantine lost on restart");
        p.connect();p.converged(p.ids());
        check(!p.c.s.quarantined,"valid state did not clear quarantine");
    }
    private void requestTimeout(){
        Pair p=new Pair();p.start(false);p.drop="WANT";p.c.s.edit("GOAL","B","");p.drain();
        for(int i=0;i<20;i++){p.tick(1000);p.drain();}
        check(p.h.s.canEdit()&&!p.c.s.canEdit(),"timed out request changed owner");
        check(p.c.s.reviewIntent()!=null,"timed-out tap not retained");
        p.c.s.retryReview();p.drain();p.converged(p.ids());
        check(p.h.s.state.score("B")==1,"retry after timeout");
    }
    private void offlineClock(){
        Pair p=new Pair();p.start(false);p.h.sim.begin(15);p.drain();
        p.h.s.toggleClock(); // host holds the lock while offline
        for(int i=0;i<15;i++){p.tick(1000);p.drain();}
        p.converged(p.ids());check(p.c.s.state.running,"clock state not reconciled");
    }
    private void versionMismatch(){
        Pair p=new Pair();p.start(false);Set<String> ids=p.ids();
        p.h.s.receive(Wire.pack("HELLO",p.h.s.state.session,"1","","false"));
        p.drain();check(p.c.s.quarantined&&!p.c.s.canEdit(),"old protocol not rejected");
        p.settleDisconnect();p.connect();p.converged(ids);
    }
    private void staleRelease(){
        Pair p=new Pair();p.start(true);
        String old=Wire.pack("STATE",p.c.s.state.encode());
        p.h.s.edit("GOAL","B","");p.step(); // REVOKE freezes guest
        check(p.c.s.releasing&&!p.c.s.canEdit(),"guest did not freeze");
        p.c.s.receive(old);p.invariant();
        check(p.c.s.releasing&&!p.c.s.canEdit(),"old state undid release");
        p.drain();p.converged(p.ids());
    }
    private void pendingLimit(){
        Pair p=new Pair();p.start(true);p.down(0,false);p.down(1,false);p.settleDisconnect();
        while(p.c.s.state.log.size()<MatchState.MAX_EDITS)p.c.s.edit("GREEN","A","");
        Set<String> ids=p.ids();int n=p.c.s.state.log.size();
        p.c.s.edit("GOAL","B","");
        check(p.c.s.state.log.size()==n,"log cap exceeded");
        p.connect();p.converged(ids);
    }
    private void lostDelta(boolean secondEdit){
        Pair p=new Pair();p.start(false);p.drop="DELTA";
        p.h.s.edit("GOAL","B","");p.drain();
        check(p.c.s.state.score("B")==0,"delta was not dropped");
        if(secondEdit){p.h.s.edit("YELLOW","B","");p.drain();}
        else for(int n=0;n<4;n++){p.tick(1000);p.drain();}
        p.converged(p.ids());check(p.c.s.state.score("B")==1,"missed delta not repaired");
    }
    private void lostGuestAck(){
        Pair p=new Pair();p.start(true);p.drop="DELTA";
        p.c.s.edit("GOAL","B","");p.drain();
        check(p.c.s.pendingCount()==1,"missing acknowledgement");
        for(int n=0;n<4;n++){p.tick(1000);p.drain();}
        p.converged(p.ids());check(p.h.s.state.score("B")==1,"duplicate or lost goal");
    }
    private void duplicateInitialState(){
        Pair p=new Pair();p.duplicate="STATE";p.connect();p.converged(Collections.emptySet());
        p.h.s.edit("GOAL","A","");p.drain();p.converged(p.ids());
    }
    private void compactTraffic(){
        Pair p=new Pair();p.start(false);
        for(int i=0;i<40;i++){p.h.s.edit("GREEN","A","");p.drain();}
        p.counts.clear();p.h.s.edit("GOAL","B","");p.drain();
        check(p.counts.getOrDefault("DELTA",0)==1&&!p.counts.containsKey("STATE"),"host edit sent snapshot");
        p.counts.clear();p.c.s.edit("YELLOW","B","");p.drain();
        check(p.counts.getOrDefault("GRANT",0)==1&&!p.counts.containsKey("STATE")&&!p.counts.containsKey("OFFER_FULL"),
            "handover sent snapshot");
        p.counts.clear();p.h.s.edit("RED","A","");p.drain();
        check(p.counts.getOrDefault("GRANT",0)==1&&!p.counts.containsKey("STATE"),"return handover sent snapshot");
        p.converged(p.ids());
    }
    // Lose a specific frame at the transport boundary, then force a full reconnect.
    // A pending user intent need not be committed; every already-applied edit must survive.
    private void lostHandover(boolean reverse,String frame,int crashSide){
        Pair p=new Pair();p.start(reverse);
        p.drop=frame;
        if(reverse)p.h.s.edit("GOAL","B","");else p.c.s.edit("GOAL","B","");
        p.drain();
        check(p.drop.isEmpty(),"fault frame not emitted: "+frame+" "+p.trace);
        Set<String> required=p.ids();
        if(crashSide==2){p.down(0,true);p.down(1,true);}
        else p.down(crashSide,true);
        p.settleDisconnect();
        // Timeouts must not manufacture a second owner while disconnected.
        for(int i=0;i<20;i++){p.tick(1000);p.drain();}
        p.connect();p.converged(required);
        Pair.Node owner=p.h.s.canEdit()?p.h:p.c;
        owner.s.edit("GREEN","A","");p.drain();p.converged(required);
    }
    private void delayedSnapshot(int delay,boolean reverse){
        Pair p=new Pair();p.start(reverse);
        String old=Wire.pack("STATE",p.c.s.state.encode());
        Pair.Node owner=reverse?p.c:p.h;
        owner.s.edit("GOAL","B","");p.drain();Set<String> required=p.ids();
        for(int i=0;i<delay;i++){p.tick(1000);p.drain();}
        p.c.s.receive(old);p.invariant();p.drain();p.converged(required);
        check(p.h.s.state.score("B")==1,"delayed snapshot rolled back goal");
    }
    private void clockDuringTransfer(int cut,boolean reverse){
        Pair p=new Pair();p.start(reverse);
        if(reverse)p.h.s.edit("GOAL","B","");else p.c.s.edit("GOAL","B","");
        for(int i=0;i<cut;i++)if(!p.step())break;
        boolean available=p.h.s.clockAvailable();
        p.h.s.toggleClock();p.invariant();p.drain();
        Set<String> required=p.ids();p.converged(required);
        check(p.h.s.state.running==available&&p.c.s.state.running==available,
            "clock must change only when its lock can be acquired");
    }
    private void replayAfterReconnect(int count,boolean guest){
        Pair p=new Pair();p.start(guest);
        Pair.Node owner=guest?p.c:p.h;
        owner.s.edit("GOAL","B","");
        ArrayList<Frame> delayed=new ArrayList<>(p.wire);
        p.drain();Set<String> required=p.ids();
        p.settleDisconnect();p.connect();p.converged(required);
        for(int n=0;n<count;n++)for(Frame f:delayed){(f.from==0?p.c:p.h).s.receive(f.data);p.invariant();}
        p.drain();p.converged(required);
        check(p.h.s.state.score("B")==1,"replayed message duplicated goal");
    }
    private void reorderedDeltas(boolean guest,int skip){
        Pair p=new Pair();p.start(guest);
        Pair.Node owner=guest?p.c:p.h;
        owner.s.edit("GOAL","B","");
        // Confirm the first edit before collecting two host deltas.
        p.drain();
        if(!p.h.s.canEdit()){p.h.s.edit("GREEN","A","");p.drain();}
        p.h.s.edit("GREEN","A","");p.h.s.edit("YELLOW","B","");
        ArrayList<Frame> batch=new ArrayList<>();
        while(!p.wire.isEmpty())batch.add(p.wire.remove());
        check(batch.size()>=2,"missing deltas");
        Set<String> required=p.ids();
        if(skip==0)Collections.reverse(batch);
        else if(skip==1)batch.remove(0);
        else {Frame f=batch.get(0);batch.add(0,f);batch.add(f);}
        p.wire.addAll(batch);p.drain();
        for(int i=0;i<5;i++){p.tick(1000);p.drain();}
        p.converged(required);
        check(p.h.s.state.score("B")==1,"reordered delta changed score");
    }
    private void heartbeatBoundary(int ms,boolean guest){
        Pair p=new Pair();p.start(guest);
        Pair.Node owner=guest?p.c:p.h;
        p.blackholeMask=3;owner.s.edit("GOAL","B","");Set<String> required=p.ids();
        p.tick(ms);p.drain();
        if(ms<15000)check(p.h.s.connected&&p.c.s.connected,"premature timeout");
        else check(!p.h.s.connected&&!p.c.s.connected,"late timeout");
        p.settleDisconnect();p.blackholeMask=0;p.connect();p.converged(required);
    }
    private void repeatedReconnect(int rounds,boolean guest){
        Pair p=new Pair();p.start(guest);
        Set<String> required=p.ids();
        for(int i=0;i<rounds;i++){
            p.settleDisconnect();p.connect();p.converged(required);
            Pair.Node owner=p.h.s.canEdit()?p.h:p.c;
            owner.s.edit("GREEN","A","");p.drain();required.addAll(p.ids());
            if(i%2==0){p.h.s.toggleClock();p.drain();}
        }
        p.converged(required);
    }
    private void releasedJournalAfterLostGrant(){
        Pair p=new Pair();p.start(true);
        p.drop="DELTA";p.c.s.edit("GOAL","B","");p.drain();
        check(p.c.s.pendingCount()==1&&p.h.s.state.score("B")==1,"setup unacknowledged goal");
        p.drop="GRANT";p.h.s.edit("GREEN","A","");
        int steps=0;while(!p.drop.isEmpty()&&p.step())if(++steps>40)throw new AssertionError("handover loop");
        check(p.drop.isEmpty(),"grant not dropped");
        check(p.h.s.canEdit()&&!p.c.s.canEdit(),"release ownership");
        Set<String> required=p.ids();p.settleDisconnect();p.connect();p.converged(required);
        check(p.h.s.state.score("B")==1&&p.c.s.pendingCount()==0,"confirmed journal not cleared");
    }
    private void conflictingJournalRejected(){
        Pair p=new Pair();p.start(false);
        MatchState.Edit forged=new MatchState.Edit(p.h.s.state.log.get(0).id,"RED","B","",0);
        p.h.s.receive(Wire.pack("HELLO",p.h.s.state.session,"999",Wire.pack(forged.encode()),"true","5"));
        check(!p.h.s.ready,"conflicting journal accepted");
        check(p.h.s.state.score("A")==1&&p.h.s.state.score("B")==0,"conflicting journal changed state");
        p.invariant();
    }
    private void incrementalReconnect(boolean clockChange,boolean badPrefix){
        Pair p=new Pair();p.start(false);
        p.settleDisconnect();p.h.s.edit("GOAL","B","");p.h.s.edit("GREEN","A","");
        if(clockChange)p.h.s.toggleClock();
        if(badPrefix){
            MatchState.Edit original=p.c.s.state.log.get(0);
            p.c.s.state.log.set(0,new MatchState.Edit(original.id,"RED",original.team,original.target,original.at));
        }
        Set<String> required=new HashSet<>();for(MatchState.Edit e:p.h.s.state.log)required.add(e.id);
        p.counts.clear();p.connect();p.converged(required);
        if(clockChange||badPrefix)check(p.counts.getOrDefault("STATE",0)>0,"expected full fallback");
        else check(p.counts.getOrDefault("PATCH",0)>0&&!p.counts.containsKey("STATE"),"expected incremental patch");
        check(p.c.s.state.score("B")==1,"incremental score");
    }
    private void clockResample(){
        Pair p=new Pair();p.start(false);p.h.s.toggleClock();p.drain();
        p.c.s.state.baseMs+=3000;
        for(int i=0;i<16;i++){p.tick(1000);p.drain();}
        check(p.c.s.clockSyncSerial()>0,"no clock sample");
        check(Math.abs(p.h.s.state.elapsed()-p.c.s.state.elapsed())<=500,"clock drift not corrected");
        check(p.h.s.roundTripMs()>=0&&p.c.s.roundTripMs()>=0,"RTT unavailable");
        p.converged(p.ids());
    }
    private void stress(int seed){
        Random r=new Random(seed);Pair p=new Pair();p.start(false);
        for(int n=0;n<24;n++){
            int choice=r.nextInt(6);
            if(choice<3){
                Pair.Node actor=r.nextBoolean()?p.h:p.c;
                if(actor.s.reviewIntent()!=null){if(r.nextBoolean())actor.s.retryReview();else actor.s.discardReview();}
                else actor.s.edit(r.nextBoolean()?"GOAL":"GREEN",r.nextBoolean()?"A":"B","");
                int deliveries=r.nextInt(8);for(int i=0;i<deliveries;i++)if(!p.step())break;
            }else if(choice==3){p.h.s.toggleClock();if(r.nextBoolean())p.step();}
            else {
                Set<String> required=p.ids();
                int side=r.nextInt(3);boolean crash=r.nextBoolean();
                if(side==2){p.down(0,crash);p.down(1,crash);}else p.down(side,crash);
                p.settleDisconnect();p.connect();p.converged(required);
            }
            p.invariant();
        }
        p.converged(p.ids());
    }
    public static Report runAll(){
        ScenarioSuite s=new ScenarioSuite();
        for(boolean guest:new boolean[]{false,true})for(int side=0;side<3;side++)for(boolean crash:new boolean[]{false,true}){
            final boolean g=guest,cr=crash;final int d=side;
            s.test("owner="+(g?"guest":"host")+" loss="+(d==2?"both":d==0?"host":"guest")+" "+(cr?"crash":"disconnect"),()->s.matrix(g,d,cr));
        }
        for(boolean reverse:new boolean[]{false,true})for(int cut=0;cut<=7;cut++)for(int side=0;side<3;side++)for(boolean crash:new boolean[]{false,true}){
            final boolean rev=reverse,cr=crash;final int k=cut,d=side;
            s.test("handover "+(rev?"to host":"to guest")+" cut="+k+" side="+d+" crash="+cr,()->s.cut(rev,k,d,cr));
        }
        for(boolean guest:new boolean[]{false,true})for(int mask=1;mask<=3;mask++){
            final boolean g=guest;final int m=mask;
            s.test("silent blackhole owner="+(g?"guest":"host")+" directions="+m,()->s.silent(g,m));
        }
        for(boolean guest:new boolean[]{false,true})for(int side=0;side<2;side++){
            final boolean g=guest;final int d=side;
            s.test("offline edit then restart owner="+(g?"guest":"host")+" side="+d,()->s.offlineRestart(g,d));
        }
        s.test("stale lock snapshot ignored",s::staleSnapshot);
        s.test("stale same-epoch score and clock ignored",s::staleSameEpoch);
        s.test("conflicting lock survives crash in quarantine",s::conflictingSnapshot);
        s.test("lost request times out and retries",s::requestTimeout);
        s.test("offline host clock reconciles",s::offlineClock);
        s.test("mixed protocol versions rejected",s::versionMismatch);
        s.test("stale state cannot undo release",s::staleRelease);
        s.test("offline journal at operation limit",s::pendingLimit);
        s.test("lost delta recovered by heartbeat",()->s.lostDelta(false));
        s.test("delta gap recovered by snapshot",()->s.lostDelta(true));
        s.test("lost guest acknowledgement recovered",s::lostGuestAck);
        s.test("duplicate initial snapshot",s::duplicateInitialState);
        s.test("compact edits and bidirectional handover",s::compactTraffic);
        s.test("concurrent edits while releasing",s::overlap);
        for(String t:new String[]{"WANT","OFFER","READY","GRANT","DELTA","EDIT"}){
            final String type=t;s.test("duplicate "+t,()->s.duplicates(type));
        }
        for(String t:new String[]{"REVOKE","RELEASED","GRANT"}){
            final String type=t;s.test("duplicate "+t,()->s.reverseDuplicates(type));
        }
        for(int side=0;side<2;side++)for(int sec:new int[]{5,15,30})for(boolean both:new boolean[]{false,true}){
            final int d=side,v=sec;final boolean b=both;
            s.test("virtual outage side="+d+" seconds="+v+" simultaneous="+b,()->s.virtual(d,v,b));
        }
        s.test("lost simulator control timeout",s::lostSimControl);
        s.test("malformed frame and stale epoch",s::malformed);
        for(boolean reverse:new boolean[]{false,true}){
            String[] frames=reverse?new String[]{"REVOKE","RELEASED","GRANT","DELTA"}:
                new String[]{"WANT","OFFER","READY","GRANT","EDIT","DELTA"};
            for(String frame:frames)for(int side=0;side<3;side++){
                final boolean r=reverse;final String f=frame;final int d=side;
                s.test("lost "+f+" reverse="+r+" crash="+d,()->s.lostHandover(r,f,d));
            }
            for(int cut=0;cut<8;cut++){final int k=cut;final boolean r=reverse;
                s.test("clock during transfer cut="+k+" reverse="+r,()->s.clockDuringTransfer(k,r));}
            for(int delay:new int[]{0,1,5,14,16,30}){final int d=delay;final boolean r=reverse;
                s.test("delayed snapshot seconds="+d+" reverse="+r,()->s.delayedSnapshot(d,r));}
            for(int repeat:new int[]{1,2,5,20}){final int n=repeat;final boolean r=reverse;
                s.test("post-reconnect replay="+n+" guest="+r,()->s.replayAfterReconnect(n,r));}
        }
        for(boolean guest:new boolean[]{false,true}){
            for(int mode=0;mode<3;mode++){final int m=mode;final boolean g=guest;
                s.test("reordered or missing delta mode="+m+" guest="+g,()->s.reorderedDeltas(g,m));}
            for(int ms:new int[]{2999,3000,14999,15000,15001,60000}){final int t=ms;final boolean g=guest;
                s.test("heartbeat boundary ms="+t+" guest="+g,()->s.heartbeatBoundary(t,g));}
            for(int rounds:new int[]{2,5,12}){final int n=rounds;final boolean g=guest;
                s.test("reconnect cycles="+n+" guest="+g,()->s.repeatedReconnect(n,g));}
        }
        s.test("lost release grant with unacknowledged confirmed journal",s::releasedJournalAfterLostGrant);
        s.test("conflicting journal with reused ID rejected",s::conflictingJournalRejected);
        for(boolean clock:new boolean[]{false,true})for(boolean bad:new boolean[]{false,true}){
            final boolean c=clock,b=bad;s.test("incremental reconnect clockChange="+c+" badPrefix="+b,()->s.incrementalReconnect(c,b));
        }
        s.test("periodic clock sample corrects drift and measures RTT",s::clockResample);
        for(int seed=0;seed<1000;seed++){final int x=seed;s.test("random seed="+x,()->s.stress(x));}
        return s.report;
    }
}
