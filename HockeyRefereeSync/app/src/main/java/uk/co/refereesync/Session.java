package uk.co.refereesync;

import java.util.*;
import java.util.function.*;
import uk.co.refereesync.MatchState.Edit;

/**
 * Single-threaded protocol. H is the match host/clock authority and lock arbiter;
 * C can hold the edit lock. All calls must be serialised on the same thread.
 * A client never edits on OFFER: only a committed STATE grants the lock.
 */
public final class Session {
    public final boolean host;
    public MatchState state;
    public boolean connected=false, ready=false, frozen=false, releasing=false, quarantined=false;
    public String notice="Not connected";
    private final LongSupplier now;
    private final LongSupplier wall;
    private final Consumer<String> send;
    private final Runnable persist;
    private final Consumer<String> trace;
    private final ArrayList<Edit> journal=new ArrayList<>();
    private Edit pending,reviewIntent;
    private long peerConfirmedRevision=-1,peerConfirmedEpoch=-1;
    public long peerConfirmedRevision(){return peerConfirmedRevision;}
    public Edit reviewIntent(){return reviewIntent;}
    /** 0 absent, 1 in flight, 2 requires manual review. */
    int intentStatus(String id){
        if(reviewIntent!=null&&reviewIntent.id.equals(id))return 2;
        if(pending!=null&&pending.id.equals(id))return 1;
        for(Edit e:journal)if(e.id.equals(id))return 1;
        return 0;
    }

    private void retainPending(){
        if(pending!=null){reviewIntent=pending;pending=null;}
    }
    private void acknowledge(){
        if(!host&&connected&&ready&&state!=null&&!quarantined&&!recoveryHold)
            emit("ACK",state.session,Long.toString(state.epoch),Long.toString(state.revision));
    }
    private long offerEpoch=0, offerRevision=0, offerDeadline=0, pendingDeadline=0;
    private long lastRx=0,lastPing=0,pingSerial=0;
    private static final long HEARTBEAT_MS=1500,LINK_TIMEOUT_MS=4500,REQUEST_TIMEOUT_MS=18000;
    private boolean revokeSent=false;
    private long pingSentAt=0,lastClockSync=0,rttMs=-1,clockSyncSerial=0;
    private long clockRequestRevision=-1,clockRequestDeadline=0;
    // A clock action is an edit: acquire the same exclusive master lock first.
    // Never replay this intent after a disconnect or process restart.
    private Boolean clockIntent=null;
    public boolean clockAvailable(){
        return state!=null&&(!state.atPeriodEnd()||state.running)&&!frozen&&!quarantined&&!recoveryHold&&clockIntent==null&&pending==null&&
            (canEdit()&&host || connected&&ready&&journal.isEmpty()&&!releasing);
    }
    public long roundTripMs(){return rttMs;}
    public long clockSyncSerial(){return clockSyncSerial;}
    // 0: none, 1: peer requested independent continuation, 2: local end confirmed.
    private int sharedEndDisposition=0;
    private boolean sharedEndPending=false;
    private long sharedEndDeadline=0;
    public int sharedEndDisposition(){return sharedEndDisposition;}
    public boolean canEndShared(){
        return connected&&ready&&canEdit()&&!sharedEndPending&&sharedEndDisposition==0&&
            pending==null&&reviewIntent==null&&clockIntent==null&&!releasing&&journal.isEmpty()&&
            peerConfirmedEpoch==state.epoch&&peerConfirmedRevision>=state.revision;
    }
    public void requestSharedEnd(){
        if(!canEndShared()){notice="Wait for both phones to confirm the latest revision";return;}
        sharedEndPending=true;sharedEndDeadline=now.getAsLong()+8000;
        notice="Waiting for the other phone to accept independent continuation";
        emit("END_SHARE",state.session,Long.toString(state.epoch),Long.toString(state.revision));
        persist.run();
    }
    private void receiveSharedEnd(String[] f){
        if(f.length!=4||state==null)throw new IllegalArgumentException("End request");
        long ep=Long.parseLong(f[2]),rev=Long.parseLong(f[3]);
        if(!state.session.equals(f[1]))return;
        boolean accepted=ready&&!quarantined&&!recoveryHold&&!frozen&&!releasing&&
            !sharedEndPending&&sharedEndDisposition==0&&pending==null&&reviewIntent==null&&
            clockIntent==null&&journal.isEmpty()&&ep==state.epoch&&rev==state.revision&&
            state.owner.equals(host?"C":"H");
        emit("END_REPLY",state.session,Long.toString(ep),Long.toString(rev),Boolean.toString(accepted));
        if(accepted){
            sharedEndDisposition=1;sharedEndPending=true;
            notice="Other phone ended sharing; continuing independently";persist.run();
        }
    }
    private void receiveEndReply(String[] f){
        if(f.length!=5||!(f[4].equals("true")||f[4].equals("false")))throw new IllegalArgumentException("End reply");
        if(!sharedEndPending||sharedEndDisposition!=0||state==null||!state.session.equals(f[1])||
            Long.parseLong(f[2])!=state.epoch||Long.parseLong(f[3])!=state.revision)return;
        sharedEndPending=false;
        if(Boolean.parseBoolean(f[4])){sharedEndDisposition=2;notice="Shared end confirmed";persist.run();}
        else {notice="Other phone could not end sharing; sync and try again";persist.run();}
    }
    private boolean recoveryHold=false;
    /** Changes whenever a copied UI view must be refreshed, including clock-only samples. */
    public String displayFingerprint(){
        MatchState st=state;
        return connected+"|"+ready+"|"+frozen+"|"+canEdit()+"|"+pendingCount()+"|"+
            notice+"|"+syncHealth()+"|"+sharedEndPending+"|"+sharedEndDisposition+"|"+canEndShared()+"|"+clockSyncSerial+"|"+clockRequestRevision+"|"+peerConfirmedRevision+"|"+
            (reviewIntent==null?"":reviewIntent.id)+"|"+
            (st==null?"":st.session+":"+st.epoch+":"+st.revision+":"+st.log.size()+":"+st.running);
    }
    public long receiveAgeMs(){return connected?Math.max(0,now.getAsLong()-lastRx):Long.MAX_VALUE;}
    public String syncHealth(){
        if(recoveryHold)return "Recovery required";
        if(quarantined)return "Review required";
        if(!connected)return "Offline";
        if(!ready)return "Syncing";
        if(receiveAgeMs()>=HEARTBEAT_MS*2)return "Delayed";
        if(reviewIntent!=null)return "Unrecorded tap needs review";
        if(journal.size()>0||pending!=null||releasing||frozen||
           (host&&(peerConfirmedEpoch!=state.epoch||peerConfirmedRevision<state.revision)))return "Sync pending";
        return "Synced";
    }
    public void holdForRecovery(){
        recoveryHold=true;quarantined=true;frozen=true;ready=false;
        notice="Recovered an older snapshot. Review before starting an independent copy.";
    }

    public Session(boolean host,LongSupplier now,Consumer<String> send,Runnable persist) {
        this(host,now,send,persist,s->{});
    }
    public Session(boolean host,LongSupplier now,Consumer<String> send,Runnable persist,Consumer<String> trace) {
        this(host,now,send,persist,trace,System::currentTimeMillis);
    }
    public Session(boolean host,LongSupplier now,Consumer<String> send,Runnable persist,Consumer<String> trace,LongSupplier wall) {
        this.host=host;this.now=now;this.wall=wall;this.send=send;this.persist=persist;this.trace=trace;
        if(host)state=new MatchState(now);
        log("SESSION_CREATED");
    }
    private String shortId(String s){
        return s==null||!s.matches("[a-zA-Z0-9-]{1,80}")?"-":s.substring(0,Math.min(12,s.length()));
    }
    public String summary(){
        if(state==null)return "role="+(host?"H":"C")+" match=none connected="+connected;
        return "role="+(host?"H":"C")+" match="+shortId(state.session)+" owner="+state.owner+
            " epoch="+state.epoch+" connected="+connected+" ready="+ready+" frozen="+frozen+
            " releasing="+releasing+" journal="+journal.size()+" pending="+(pending!=null)+
            " offer="+offerEpoch+" score="+state.score("A")+":"+state.score("B")+
            " clockMs="+state.elapsed()+" running="+state.running;
    }
    private void log(String event){trace.accept(event+" "+summary());}
    private String frameInfo(String[] f){
        if(f.length==0)return "EMPTY";
        String type=f[0].matches("HELLO|STATE|WANT|OFFER|READY|REVOKE|RELEASED|EDIT|CANCEL|ERROR|PING|PONG|DELTA|RESYNC|GRANT|PATCH|TIME|ACK")?f[0]:"UNKNOWN";
        String info="type="+type;
        if(type.equals("DELTA")&&f.length==6&&f[4].equals("E")){
            try{Edit e=Edit.decode(f[5]);info+=" kind="+e.kind+" team="+e.team+" id="+shortId(e.id);}
            catch(RuntimeException ignored){info+=" invalidEdit=true";}
        }
        if(type.equals("EDIT")&&f.length==4){
            try{Edit e=Edit.decode(f[3]);info+=" kind="+e.kind+" team="+e.team+" id="+shortId(e.id)+" atMs="+e.at;}
            catch(RuntimeException ignored){info+=" invalidEdit=true";}
        }
        return info;
    }
    public boolean canEdit(){return state!=null&&!frozen&&!quarantined&&!recoveryHold&&((host&&state.owner.equals("H"))||(!host&&state.owner.equals("C")));}
    public String owner(){return state==null?"None":state.owner.equals("H")?"Host":"Guest";}
    public int pendingCount(){return journal.size();}
    public boolean hasUnresolvedWork(){
        return pending!=null||!journal.isEmpty()||reviewIntent!=null||clockIntent!=null||releasing||quarantined||recoveryHold;
    }
    private void emit(String... f){
        // RELEASED must be durable before the peer can acquire control.
        if(f[0].equals("RELEASED"))persist.run();
        log("TX "+frameInfo(f));if(connected)send.accept(Wire.pack(f));else log("TX_SKIPPED offline");}
    private String journalEncode(){String[] a=new String[journal.size()];for(int i=0;i<a.length;i++)a[i]=journal.get(i).encode();return Wire.pack(a);}
    private static ArrayList<Edit> journalDecode(String s){
        ArrayList<Edit> out=new ArrayList<>();if(s.isEmpty())return out;
        String[] a=Wire.unpack(s);if(a.length>MatchState.MAX_EDITS)throw new IllegalArgumentException("Journal size");
        for(String f:a)out.add(Edit.decode(f));return out;
    }
    public String save(){
        return Wire.pack(host?"H":"C",state==null?"":state.encode(),journalEncode(),
            Boolean.toString(releasing),Long.toString(System.currentTimeMillis()),Boolean.toString(quarantined),Boolean.toString(recoveryHold),
            pending!=null?pending.encode():reviewIntent!=null?reviewIntent.encode():"");
    }
    public void restore(String s) {
        String[] f=Wire.unpack(s);
        if((f.length!=5&&f.length!=6&&f.length!=7&&f.length!=8)||!f[0].equals(host?"H":"C"))throw new IllegalArgumentException("Saved role");
        state=f[1].isEmpty()?null:MatchState.decode(f[1],now);
        journal.clear();journal.addAll(journalDecode(f[2]));
        releasing=Boolean.parseBoolean(f[3]);quarantined=f.length>=6&&Boolean.parseBoolean(f[5]);recoveryHold=f.length>=7&&Boolean.parseBoolean(f[6]);frozen=releasing||quarantined||recoveryHold;
        // The checkpoint contains elapsed time at the last durable save. Time
        // while the process was dead is unknown; never invent match time.
        if(state!=null)state.anchorMs=now.getAsLong();
        connected=false;ready=false;offerEpoch=0;revokeSent=false;pending=null;
        reviewIntent=f.length>=8&&!f[7].isEmpty()?Edit.decode(f[7]):null;
        if(reviewIntent!=null&&state!=null){
            verifyExisting(state,reviewIntent);if(state.contains(reviewIntent.id))reviewIntent=null;
        }
        peerConfirmedRevision=peerConfirmedEpoch=-1;
        notice=recoveryHold?"Recovery required; review local match":"Restored locally; reconnect to sync";
    }
    /** A restarted process cannot prove that its peer relinquished the lock. */
    public void holdForRestart(){
        if(state==null)return;
        if(state.running){
            state.toggleClock();state.revision++;
            state.recordClock(state.revision,state.elapsed(),false,-1,Math.max(1,wall.getAsLong()));
        }
        recoveryHold=true;frozen=true;ready=false;
        notice="Recovered match is paused. Review before continuing independently.";
    }
    public boolean canRecoverLocal(){
        return recoveryHold&&!quarantined&&state!=null&&pending==null&&journal.isEmpty()&&
            reviewIntent==null&&!releasing&&clockIntent==null;
    }
    public boolean releaseRecoveryForLocal(){
        if(!canRecoverLocal())return false;
        recoveryHold=false;frozen=false;return true;
    }
    public void connected(){
        connected=true;ready=false;offerEpoch=0;revokeSent=false;
        peerConfirmedRevision=peerConfirmedEpoch=-1;
        lastRx=lastPing=lastClockSync=now.getAsLong();rttMs=-1;log("LINK_OPEN");
        notice="Connecting match state";
        if(!host)emit("HELLO",state==null?"":state.session,state==null?"0":Long.toString(state.epoch),journalEncode(),Boolean.toString(releasing),"22",
            state==null?"0":Long.toString(state.revision),state==null?"0":Integer.toString(state.log.size()),
            state==null?"":state.prefixProof(state.log.size()));
        persist.run();
    }
    public void disconnected(){
        connected=false;ready=false;offerEpoch=0;revokeSent=false;retainPending();
        clockRequestRevision=-1;clockIntent=null;
        if(sharedEndDisposition==0)sharedEndPending=false;
        peerConfirmedRevision=peerConfirmedEpoch=-1;
        // A pre-commit offer never grants editing. A release stays frozen until reconciled.
        if(host)frozen=quarantined;else frozen=releasing||quarantined;
        notice=reviewIntent!=null?"Tap not recorded; review it before retrying.":"Disconnected. Last confirmed master retains control.";
        log("LINK_CLOSED");persist.run();
    }
    public void edit(String kind,String team,String target){
        editWithId(kind,team,target,UUID.randomUUID().toString());
    }
    /** Caller-generated ID lets the UI associate a later player annotation
     * with a goal/card without delaying the original score or card. */
    public void editWithId(String kind,String team,String target,String id){
        editAt(kind,team,target,id,-1,0);
    }
    /** A paired watch may submit a queued goal/card with its estimated match
     * time. The caller validates the match identity before reaching here. */
    void editAt(String kind,String team,String target,String id,long observedAt,long observedWall){
        if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException("Invalid event ID");
        if(sharedEndPending){notice="Shared end is pending";return;}
        if(state==null){notice="Join or start a match first";return;}
        if(clockIntent!=null){notice="Clock handover is pending";return;}
        if(reviewIntent!=null){notice="Review the previous unrecorded tap first";return;}
        long wallNow=Math.max(0,Math.min(253402300799999L,wall.getAsLong()));
        if(kind.equals("SHORT_CORNER")&&(target==null||target.isEmpty()||target.equals("reaward")))
            target=CornerDetails.start(Math.max(1,wallNow),"reaward".equals(target));
        if(observedAt>=0&&(!Arrays.asList("GOAL","GREEN","YELLOW","RED").contains(kind)||
           observedAt>state.elapsed()+5000||observedWall<=0||observedWall>wallNow+30000)){
            notice="Watch time needs review";return;
        }
        Edit e=new Edit(id,kind,team,target==null?"":target,
            observedAt<0?state.elapsed():Math.min(observedAt,state.elapsed()),observedAt<0?wallNow:observedWall);
        try{state.validateAction(e);}catch(IllegalArgumentException ex){notice=ex.getMessage();return;}
        log("EDIT_INTENT kind="+e.kind+" team="+e.team+" id="+shortId(e.id));
        if(canEdit()){applyLocal(e);return;}
        if(!connected||!ready||frozen){notice="Read only: reconnect to transfer control";log("EDIT_BLOCKED");return;}
        if(pending!=null){notice="An edit is already waiting";return;}
        requestEdit(e);
    }
    private void requestEdit(Edit e){
        pending=e;pendingDeadline=now.getAsLong()+REQUEST_TIMEOUT_MS;notice="Negotiating edit control";log("LOCK_REQUESTED");
        persist.run();
        if(host){
            if(!state.owner.equals("C")){pending=null;return;}
            if(!revokeSent){revokeSent=true;emit("REVOKE",state.session,Long.toString(state.epoch));}
        } else emit("WANT",state.session,Long.toString(state.epoch),Long.toString(state.revision));
    }
    public void discardReview(){
        if(reviewIntent==null)return;reviewIntent=null;notice="Unrecorded tap dismissed";persist.run();
    }
    public void retryReview(){
        if(reviewIntent==null||recoveryHold||quarantined)return;
        if(!canEdit()&&(!connected||!ready||frozen||pending!=null)){
            notice="Reconnect before retrying this tap";return;
        }
        Edit e=reviewIntent;reviewIntent=null;
        if(canEdit()){applyLocal(e);return;}
        requestEdit(e);
    }
    private boolean sameEdit(Edit a,Edit b){return a.encode().equals(b.encode());}
    private void reconcileReview(){
        if(reviewIntent==null||state==null)return;
        verifyExisting(state,reviewIntent);
        if(state.contains(reviewIntent.id))reviewIntent=null;
    }
    private void verifyExisting(MatchState m,Edit e){
        for(Edit recorded:m.log)if(recorded.id.equals(e.id)&&!sameEdit(recorded,e))
            throw new IllegalArgumentException("Conflicting edit ID");
    }
    private void applyLocal(Edit e){
        try{
            if(!canEdit())return;
            state.validateAction(e);
            if(!state.apply(e))return;
            if(host)state.revision++;
            log("EDIT_APPLIED kind="+e.kind+" team="+e.team+" id="+shortId(e.id));
            if(host){notice="Event recorded";persist.run();if(ready)sendEditDelta(e);}
            else {
                journal.add(e);notice=ready?"Event sent for confirmation":"Event saved locally, pending sync";
                persist.run();if(ready)emit("EDIT",state.session,Long.toString(state.epoch),e.encode());
            }
        }catch(RuntimeException ex){notice=ex.getMessage();pending=null;log("EDIT_FAILED cause="+ex.getClass().getSimpleName());persist.run();}
    }
    private long nextAutoAdvanceAttempt;
    /** The host performs the same locked edit as Next period when the interval
     * finishes. It does not start the next period clock. */
    private void advanceAfterInterval(long t){
        if(!host||state==null||!state.canAdvance()||state.breakDuration()<=0||
           state.breakElapsed()<state.breakDuration()||sharedEndPending||sharedEndDisposition!=0||
           frozen||hasUnresolvedWork()||(!canEdit()&&(!connected||!ready))||t<nextAutoAdvanceAttempt)return;
        nextAutoAdvanceAttempt=t+5000;
        log("INTERVAL_COMPLETE_AUTO_ADVANCE");
        edit("PERIOD","A",Integer.toString(state.period()+1));
    }
    /** True means the transport must be closed and explicitly reconnected. */
    public boolean checkTimeouts(){
        long t=now.getAsLong();
        if(connected && t-lastRx>=LINK_TIMEOUT_MS){
            log("HEARTBEAT_TIMEOUT silentMs="+(t-lastRx));
            disconnected();notice="Connection timed out; reconnect to resync";persist.run();return true;
        }
        if(host&&state!=null&&state.running&&state.atPeriodEnd()&&!quarantined&&!recoveryHold&&!sharedEndPending){
            setClock(false);notice="Period ended";log("PERIOD_ENDED");
        }
        advanceAfterInterval(t);
        // The guest probes every 3s; the host also probes every 12s for RTT.
        // Replies keep both sides live without two simultaneous ping loops.
        if(connected && t-lastPing>=(host?12000:HEARTBEAT_MS)){
            lastPing=pingSentAt=t;
            // Guest PING uses revision+1 as a cumulative durable ACK; zero means
            // not ready or local edits remain. Host PING still carries raw revision.
            long advertised=state==null?0:host?state.revision:
                ready&&!quarantined&&!releasing&&journal.isEmpty()?state.revision+1:0;
            send.accept(Wire.pack("PING",Long.toString(++pingSerial),Long.toString(advertised)));
        }
        if(host&&connected&&ready&&state!=null&&state.running&&t-lastClockSync>=15000){
            lastClockSync=t;emit("TIME",state.session,Long.toString(state.epoch),Long.toString(state.revision),Long.toString(state.elapsed()));
        }
        if(sharedEndPending&&sharedEndDisposition==0&&t>=sharedEndDeadline){
            sharedEndPending=false;notice="Shared end not confirmed; check the other phone before retrying";
            log("SHARED_END_TIMEOUT");persist.run();
        }
        if(clockIntent!=null && t>=clockRequestDeadline){
            clockRequestRevision=-1;clockIntent=null;notice="Clock request not confirmed; check the clock before retrying";
            log("CLOCK_REQUEST_TIMEOUT");persist.run();
        }
        if(pending!=null && t>=pendingDeadline){
            retainPending();revokeSent=false;notice="Tap not recorded; review before retrying";
            log("REQUEST_TIMEOUT");persist.run();
        }
        if(host&&offerEpoch!=0&&t>=offerDeadline){
            offerEpoch=0;frozen=false;notice="Handover timed out; host retains control";log("OFFER_TIMEOUT");
            if(ready){emit("CANCEL",state.session,Long.toString(state.epoch));sendState();}
            persist.run();
        }
        return false;
    }
    /** Adjust remaining time using the normal exclusive edit lock. */
    public void adjustTime(boolean add){adjustTime(add,10);}
    public void adjustTime(boolean add,int seconds){
        if(seconds<1||seconds>300)throw new IllegalArgumentException("Clock adjustment");
        if(state==null||frozen||hasUnresolvedWork()||(!canEdit()&&(!connected||!ready))){
            notice="Connect and wait for sync before adjusting time";return;
        }
        edit("ADJUST","A",(add?"+":"-")+seconds);
    }
    /** Clock changes require the same confirmed master lock as incidents.
     * The host remains the authoritative clock timekeeper and lock arbiter. */
    public void toggleClock(){
        if(sharedEndPending){notice="Shared end is pending";return;}
        if(!clockAvailable()){notice="Connect and wait for sync before changing the clock";return;}
        boolean desired=!state.running;
        if(canEdit()){
            if(host)setClock(desired);
            else {clockIntent=desired;sendClockIntent();}
            return;
        }
        clockIntent=desired;clockRequestDeadline=now.getAsLong()+REQUEST_TIMEOUT_MS;
        notice="Acquiring master control for clock";log("CLOCK_LOCK_REQUESTED");
        if(host){
            if(!state.owner.equals("C")){clockIntent=null;return;}
            if(!revokeSent){revokeSent=true;emit("REVOKE",state.session,Long.toString(state.epoch));}
        }else emit("WANT",state.session,Long.toString(state.epoch),Long.toString(state.revision));
    }
    private void sendClockIntent(){
        if(clockIntent==null||!canEdit())return;
        if(host){boolean desired=clockIntent;clockIntent=null;setClock(desired);return;}
        if(!connected||!ready)return;
        clockRequestRevision=state.revision;clockRequestDeadline=now.getAsLong()+8000;
        notice="Clock change awaiting confirmation";log("CLOCK_REQUESTED");
        emit("CLOCK_SET",state.session,Long.toString(state.epoch),Long.toString(state.revision),
            Boolean.toString(clockIntent));
    }
    private void setClock(boolean running){
        if(state.running==running||running&&state.atPeriodEnd())return;
        long wallNow=Math.max(0,Math.min(253402300799999L,wall.getAsLong()));
        long pausedMs=running&&state.pauseWallMs>0?Math.max(0,Math.min(31536000000L,wallNow-state.pauseWallMs)):-1;
        state.pauseWallMs=running?0:wallNow;
        state.toggleClock();state.revision++;state.recordClock(state.revision,state.elapsed(),state.running,pausedMs,wallNow);
        notice=state.running?"Clock started":"Clock paused";log("CLOCK_TOGGLED");persist.run();
        if(ready)emit("DELTA",state.session,Long.toString(state.epoch),Long.toString(state.revision),"C",
            Wire.pack(Long.toString(state.elapsed()),Boolean.toString(state.running),Long.toString(pausedMs+1),Long.toString(wallNow)));
    }
    private void sendState(){if(state!=null){persist.run();emit("STATE",state.encode());}}
    private void sendEditDelta(Edit e){
        // A stopped clock cannot be corrected by the periodic running-clock
        // samples. Send the authoritative clock snapshot for these rare edits.
        if(e.kind.equals("ADJUST")&&!state.running){sendState();return;}
        emit("DELTA",state.session,Long.toString(state.epoch),Long.toString(state.revision),"E",e.encode());
    }
    private void resync(){
        if(state==null)return;
        ready=false;frozen=true;quarantined=true;notice="Requesting full match resync";log("DELTA_GAP_RESYNC");persist.run();
        emit("RESYNC",state.session,Long.toString(state.epoch));
    }
    private void mergeJournal(List<Edit> edits){
        if(edits.isEmpty())return;
        MatchState candidate=state.copy(now);
        for(Edit e:edits){
            verifyExisting(candidate,e);
            if(!candidate.contains(e.id)&&candidate.apply(e))candidate.revision++;
        }
        state=candidate;
    }
    public void receive(String frame){
        try{
            String[] f=Wire.unpack(frame);
            if(f.length<1)throw new IllegalArgumentException("Empty message");
            String type=f[0];
            if(!connected){log("RX_WHILE_OFFLINE");return;}
            if(recoveryHold){
                log("RECOVERY_HOLD_FRAME_BLOCKED");
                if(host&&type.equals("HELLO"))emit("ERROR","Recovered snapshot requires manual review.");
                return;
            }
            lastRx=now.getAsLong();
            if(type.equals("PING")||type.equals("PONG")){
                if(f.length!=3||!f[1].matches("[0-9]{1,18}")||!f[2].matches("[0-9]{1,18}"))
                    throw new IllegalArgumentException("Heartbeat");
                if(type.equals("PONG")&&Long.parseLong(f[1])==pingSerial&&pingSentAt>0){
                    rttMs=Math.max(0,now.getAsLong()-pingSentAt);log("RTT ms="+rttMs);
                }
                if(type.equals("PING")&&host&&ready&&state!=null&&Long.parseLong(f[2])==state.revision+1){
                    peerConfirmedEpoch=state.epoch;peerConfirmedRevision=state.revision;
                }
                if(type.equals("PING"))send.accept(Wire.pack("PONG",f[1],Long.toString(state==null?0:state.revision)));
                if(!host&&ready&&state!=null&&Long.parseLong(f[2])>state.revision)resync();
                return;
            }
            if(type.equals("END_SHARE")){receiveSharedEnd(f);return;}
            if(type.equals("END_REPLY")){receiveEndReply(f);return;}
            log("RX "+frameInfo(f));
            if(host)receiveHost(type,f);else {
                receiveClient(type,f);
                // Only committed host state advances this indicator. Local optimistic
                // journal edits never advance revision or count as peer confirmation.
                if(ready&&!quarantined&&state!=null&&
                    (type.equals("STATE")||type.equals("DELTA")||type.equals("PATCH")||type.equals("GRANT"))){
                    peerConfirmedEpoch=state.epoch;peerConfirmedRevision=state.revision;
                }
            }
            log("RX_DONE "+frameInfo(f));
        }catch(RuntimeException ex){
            notice="Protocol error: "+ex.getMessage();ready=false;frozen=true;quarantined=true;retainPending();clockIntent=null;clockRequestRevision=-1;
            log("PROTOCOL_ERROR cause="+ex.getClass().getSimpleName());persist.run();
        }
    }
    private void receiveHost(String type,String[] f){
        if(type.equals("HELLO")){
            ready=false;
            if(recoveryHold){emit("ERROR","Recovered snapshot requires manual review.");return;}
            if(f.length!=9||!"22".equals(f[5])){
                ready=false;notice="Protocol version mismatch; update both phones";
                emit("ERROR",notice);log("VERSION_MISMATCH");return;
            }
            if(state==null)throw new IllegalArgumentException("HELLO");
            String id=f[1];long epoch=Long.parseLong(f[2]);List<Edit> j=journalDecode(f[3]);boolean released=Boolean.parseBoolean(f[4]);
            if(!id.isEmpty()&&!id.equals(state.session)){emit("ERROR","Different match. Start a new join on the guest.");return;}
            if(!j.isEmpty()&&(id.isEmpty()||!state.owner.equals("C")||epoch!=state.epoch)){
                // A release may have committed at the host while its GRANT was lost.
                // Accept only an exact replay of edits already in the authoritative log.
                // Unknown or conflicting edits still require manual review.
                boolean alreadyConfirmed=!id.isEmpty();
                for(Edit candidate:j){
                    boolean match=false;
                    for(Edit recorded:state.log)if(recorded.id.equals(candidate.id)&&
                        recorded.encode().equals(candidate.encode())){match=true;break;}
                    if(!match){alreadyConfirmed=false;break;}
                }
                if(!alreadyConfirmed){
                    emit("ERROR","Pending edits need manual review; lock version differs.");return;
                }
                log("CONFIRMED_JOURNAL_REPLAY");
            }
            if(id.equals(state.session)&&state.owner.equals("C")&&epoch==state.epoch){
                mergeJournal(j);
                if(released){state.owner="H";state.epoch++;state.revision++;}
            } else if(state.owner.equals("C")&&id.isEmpty()){
                emit("ERROR","This match already has a guest master.");return;
            }
            ready=true;quarantined=false;frozen=false;notice="Paired";
            if(!released&&j.isEmpty()&&!id.isEmpty()&&epoch==state.epoch){
                long rev=Long.parseLong(f[6]);int count=Integer.parseInt(f[7]);
                if(rev>=0&&rev<=state.revision&&count>=0&&count<=state.log.size()&&
                   state.revision-rev==state.log.size()-count&&state.prefixProof(count).equals(f[8])){
                    String[] tail=new String[state.log.size()-count];
                    for(int n=0;n<tail.length;n++)tail[n]=state.log.get(count+n).encode();
                    persist.run();
                    emit("PATCH",state.session,Long.toString(state.epoch),Long.toString(rev),
                        Long.toString(state.revision),Integer.toString(count),f[8],
                        Long.toString(state.elapsed()),Boolean.toString(state.running),Wire.pack(tail));
                    log("INCREMENTAL_RECONNECT edits="+tail.length);return;
                }
            }
            sendState();return;
        }
        if(type.equals("ACK")){
            if(f.length!=4||state==null||!state.session.equals(f[1]))throw new IllegalArgumentException("Ack session");
            long ep=Long.parseLong(f[2]),rev=Long.parseLong(f[3]);
            if(ready&&ep==state.epoch&&rev>=0&&rev<=state.revision){
                if(peerConfirmedEpoch!=ep){peerConfirmedEpoch=ep;peerConfirmedRevision=rev;}
                else peerConfirmedRevision=Math.max(peerConfirmedRevision,rev);
            }
            return;
        }
        if(type.equals("RESYNC")&&state!=null&&f.length==3&&state.session.equals(f[1])){sendState();return;}
        if(!ready||state==null||f.length<3||!state.session.equals(f[1]))throw new IllegalArgumentException("Session mismatch");
        long epoch=Long.parseLong(f[2]);
        if(type.equals("CLOCK_SET")){
            if(f.length!=5||!(f[4].equals("true")||f[4].equals("false")))throw new IllegalArgumentException("Clock request");
            long rev=Long.parseLong(f[3]);boolean desired=Boolean.parseBoolean(f[4]);
            boolean accepted=state.owner.equals("C")&&epoch==state.epoch&&rev==state.revision&&!frozen&&!quarantined&&!recoveryHold;
            if(accepted&&desired&&state.atPeriodEnd())accepted=false;
            if(accepted)setClock(desired);
            log(accepted?"CLOCK_REQUEST_ACCEPTED":"CLOCK_REQUEST_REJECTED");
            emit("CLOCK_REPLY",state.session,Long.toString(rev),Boolean.toString(accepted));return;
        }
        if(type.equals("WANT")){
            if(epoch!=state.epoch){sendState();return;}
            if(state.owner.equals("C")){sendState();return;}
            if(offerEpoch!=0)return;
            if(f.length!=4)throw new IllegalArgumentException("WANT");
            long peerRevision=Long.parseLong(f[3]);
            frozen=true;offerEpoch=state.epoch+1;offerRevision=state.revision;
            offerDeadline=now.getAsLong()+8000;notice="Transferring edit control";
            if(peerRevision!=state.revision)sendState();
            emit("OFFER",state.session,Long.toString(offerEpoch),Long.toString(offerRevision));return;
        }
        if(type.equals("READY")){
            if(offerEpoch==0||epoch!=offerEpoch||!state.owner.equals("H"))return;
            boolean unchanged=state.revision==offerRevision;
            state.owner="C";state.epoch=offerEpoch;state.revision++;offerEpoch=0;frozen=false;log("LOCK_COMMITTED owner=C");
            notice="Guest owns edit control";persist.run();
            if(unchanged)emit("GRANT",state.session,"C",Long.toString(state.epoch),Long.toString(state.revision));
            else sendState();
            return;
        }
        if(type.equals("EDIT")){
            if(f.length!=4||!state.owner.equals("C")||epoch!=state.epoch){sendState();return;}
            Edit e=Edit.decode(f[3]);verifyExisting(state,e);
            if(!state.contains(e.id))try{state.validateAction(e);}catch(IllegalArgumentException ex){sendState();return;}
            boolean added=state.apply(e);if(added)state.revision++;
            notice="Guest event confirmed";persist.run();
            if(added)sendEditDelta(e);else sendState();return;
        }
        if(type.equals("RELEASED")){
            if(f.length!=5||!state.owner.equals("C")||epoch!=state.epoch){sendState();return;}
            List<Edit> released=journalDecode(f[3]);long peerRevision=Long.parseLong(f[4]);
            mergeJournal(released);
            boolean peerHasState=state.revision==peerRevision+released.size();
            state.owner="H";state.epoch++;state.revision++;log("LOCK_COMMITTED owner=H");
            revokeSent=false;frozen=false;notice="Host owns edit control";persist.run();
            if(peerHasState)emit("GRANT",state.session,"H",Long.toString(state.epoch),Long.toString(state.revision));
            else sendState();
            Edit e=pending;pending=null;if(e!=null)applyLocal(e);
            if(clockIntent!=null)sendClockIntent();return;
        }
        throw new IllegalArgumentException("Unexpected message");
    }
    private void receiveClient(String type,String[] f){
        if(type.equals("CLOCK_REPLY")){
            if(f.length!=4||state==null||!state.session.equals(f[1])||
                !(f[3].equals("true")||f[3].equals("false")))throw new IllegalArgumentException("Clock reply");
            long rev=Long.parseLong(f[2]);
            if(rev==clockRequestRevision){
                clockRequestRevision=-1;clockIntent=null;
                notice=Boolean.parseBoolean(f[3])?"Clock change confirmed":"Clock changed elsewhere; check and retry";
                log("CLOCK_REPLY");
            }
            return;
        }
        if(type.equals("TIME")){
            if(f.length!=5||state==null||!state.session.equals(f[1]))throw new IllegalArgumentException("Time session");
            long ep=Long.parseLong(f[2]),rev=Long.parseLong(f[3]),elapsed=Long.parseLong(f[4]);
            if(ready&&!quarantined&&journal.isEmpty()&&state.running&&ep==state.epoch&&rev==state.revision&&elapsed>=0&&elapsed<=86400000L){
                state.baseMs=Math.min(86400000L,elapsed+(rttMs<0?0:Math.min(500,rttMs/2)));
                state.anchorMs=now.getAsLong();clockSyncSerial++;log("CLOCK_SAMPLED");
            }
            return;
        }
        if(type.equals("PATCH")){
            if(f.length!=10||state==null||!state.session.equals(f[1])||!journal.isEmpty()||releasing||quarantined){
                resync();return;
            }
            long ep=Long.parseLong(f[2]),base=Long.parseLong(f[3]),target=Long.parseLong(f[4]);
            int count=Integer.parseInt(f[5]);long elapsed=Long.parseLong(f[7]);
            if(ep!=state.epoch||base!=state.revision||count!=state.log.size()||
               !state.prefixProof(count).equals(f[6])||elapsed<0||elapsed>86400000L||
               !Boolean.toString(state.running).equals(f[8])){resync();return;}
            ArrayList<Edit> tail=journalDecode(f[9]);
            if(target<base||target-base!=tail.size()){resync();return;}
            // Apply to a copy so malformed tails cannot partially change the live record.
            MatchState next=state.copy(now);
            for(Edit e:tail)if(!next.applyConfirmed(e))throw new IllegalArgumentException("Duplicate patch edit");
            next.revision=target;next.baseMs=elapsed;next.anchorMs=now.getAsLong();
            state=next;ready=true;frozen=false;notice="Synced incrementally";reconcileReview();persist.run();acknowledge();
            log("INCREMENTAL_PATCH_APPLIED edits="+tail.size());return;
        }
        if(type.equals("DELTA")){
            if(f.length!=6||state==null||!state.session.equals(f[1]))throw new IllegalArgumentException("Delta session");
            long epoch=Long.parseLong(f[2]),rev=Long.parseLong(f[3]);
            if(epoch<state.epoch||rev<=state.revision){log("STALE_DELTA_IGNORED");return;}
            if(!ready||epoch!=state.epoch||rev!=state.revision+1){resync();return;}
            if(f[4].equals("E")){
                Edit e=Edit.decode(f[5]);
                if(state.contains(e.id)){
                    for(Edit local:state.log)if(local.id.equals(e.id)&&!local.encode().equals(e.encode()))
                        throw new IllegalArgumentException("Edit ID collision");
                }else state.applyConfirmed(e);
                for(Edit local:journal)if(local.id.equals(e.id)&&!sameEdit(local,e))
                    throw new IllegalArgumentException("Conflicting journal edit ID");
                journal.removeIf(local->local.id.equals(e.id));
            }else if(f[4].equals("C")){
                String[] clock=Wire.unpack(f[5]);if(clock.length!=4||!(clock[1].equals("true")||clock[1].equals("false")))throw new IllegalArgumentException("Clock delta");
                long ms=Long.parseLong(clock[0]),duration=Long.parseLong(clock[2])-1,pauseWall=Long.parseLong(clock[3]);
                if(ms<0||ms>86400000L||duration < -1||duration>31536000000L||pauseWall<0||pauseWall>253402300799999L)throw new IllegalArgumentException("Clock");
                state.baseMs=ms;state.anchorMs=now.getAsLong();state.running=Boolean.parseBoolean(clock[1]);state.pauseWallMs=state.running?0:pauseWall;
                if(!state.running)state.startBreakIfNeeded();
                state.recordClock(rev,ms,state.running,duration,pauseWall);
            }else throw new IllegalArgumentException("Delta kind");
            state.revision=rev;notice=journal.isEmpty()?"Synced":"Sync pending";reconcileReview();
            log("DELTA_APPLIED kind="+f[4]);persist.run();acknowledge();return;
        }
        if(type.equals("ERROR")){notice=f.length>1?f[1]:"Peer error";frozen=true;quarantined=true;ready=false;retainPending();clockIntent=null;clockRequestRevision=-1;persist.run();return;}
        if(type.equals("CANCEL")){
            if(state!=null&&f.length==3&&state.session.equals(f[1])&&state.owner.equals("H")){
                retainPending();clockIntent=null;clockRequestRevision=-1;frozen=false;notice="Handover cancelled; check the match";persist.run();
            }
            return;
        }
        if(type.equals("OFFER")){
            if(pending==null&&clockIntent==null){log("OFFER_IGNORED noPendingEdit");return;}
            if(f.length!=4||state==null||!state.session.equals(f[1])||!state.owner.equals("H")||!journal.isEmpty())
                throw new IllegalArgumentException("Invalid offer");
            long next=Long.parseLong(f[2]),rev=Long.parseLong(f[3]);
            if(next!=state.epoch+1||rev!=state.revision){resync();return;}
            frozen=true;notice="Acknowledging handover";log("OFFER_ACCEPTED");emit("READY",state.session,f[2]);return;
        }
        if(type.equals("GRANT")){
            if(quarantined||recoveryHold||!ready){resync();return;}
            if(f.length!=5||state==null||!state.session.equals(f[1])||!(f[2].equals("H")||f[2].equals("C")))
                throw new IllegalArgumentException("Grant");
            String owner=f[2];long next=Long.parseLong(f[3]),rev=Long.parseLong(f[4]);
            if(next<=state.epoch&&rev<=state.revision){log("STALE_GRANT_IGNORED");return;}
            if(next!=state.epoch+1){resync();return;}
            if(owner.equals("C")){
                if(!state.owner.equals("H")||rev!=state.revision+1){resync();return;}
            }else{
                // Local optimistic edits are already present; the host has confirmed
                // exactly these revisions before granting control back to H.
                if(!state.owner.equals("C")||!releasing||rev!=state.revision+journal.size()+1){resync();return;}
                journal.clear();releasing=false;
            }
            state.owner=owner;state.epoch=next;state.revision=rev;
            frozen=false;quarantined=false;ready=true;notice="Edit control transferred";persist.run();acknowledge();log("LOCK_GRANTED");
            Edit e=pending;pending=null;if(owner.equals("C")&&e!=null)applyLocal(e);
            if(owner.equals("C")&&clockIntent!=null)sendClockIntent();return;
        }
        if(type.equals("REVOKE")){
            if(f.length!=3||state==null||!state.session.equals(f[1])||!state.owner.equals("C")||state.epoch!=Long.parseLong(f[2]))
                throw new IllegalArgumentException("Invalid release");
            frozen=true;releasing=true;notice="Releasing edit control";log("LOCK_RELEASE_ACK");
            emit("RELEASED",state.session,Long.toString(state.epoch),journalEncode(),Long.toString(state.revision));return;
        }
        if(type.equals("STATE")){
            if(recoveryHold){notice="Recovery required; local record preserved";return;}
            if(f.length!=2)throw new IllegalArgumentException("STATE");
            MatchState incoming=MatchState.decode(f[1],now);
            if(state!=null&&!state.session.equals(incoming.session))throw new IllegalArgumentException("Different session");
            if(state!=null && (incoming.epoch<state.epoch||incoming.revision<state.revision)){
                log("STALE_STATE_IGNORED");return;
            }
            if(state!=null && incoming.epoch==state.epoch && !incoming.owner.equals(state.owner))
                throw new IllegalArgumentException("Conflicting lock owner");
            ArrayList<Edit> unacked=new ArrayList<>();
            for(Edit e:journal){verifyExisting(incoming,e);if(!incoming.contains(e.id))unacked.add(e);}
            if(!unacked.isEmpty()&&(!incoming.owner.equals("C")||state==null||incoming.epoch!=state.epoch)){
                frozen=true;quarantined=true;notice="Unconfirmed edits retained; manual review needed";ready=false;persist.run();return;
            }
            boolean stillReleasing=releasing && state!=null && incoming.owner.equals("C") && incoming.epoch==state.epoch;
            journal.clear();journal.addAll(unacked);
            for(Edit e:journal)incoming.applyConfirmed(e);
            state=incoming;releasing=stillReleasing;quarantined=false;frozen=stillReleasing;ready=true;reconcileReview();
            notice=stillReleasing?"Release pending":"Paired";
            persist.run();acknowledge();
            if(stillReleasing){emit("RELEASED",state.session,Long.toString(state.epoch),journalEncode(),Long.toString(state.revision));return;}
            // Resend only after handshake; IDs make retries idempotent.
            for(Edit e:journal)emit("EDIT",state.session,Long.toString(state.epoch),e.encode());
            if(state.owner.equals("C")&&pending!=null){Edit e=pending;pending=null;applyLocal(e);}
            if(state.owner.equals("C")&&clockIntent!=null&&clockRequestRevision<0)sendClockIntent();
            return;
        }
        throw new IllegalArgumentException("Unexpected message");
    }
}
