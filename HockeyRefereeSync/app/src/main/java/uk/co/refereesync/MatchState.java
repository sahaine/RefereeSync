package uk.co.refereesync;

import java.util.*;
import java.util.function.LongSupplier;

/** Match data is an idempotent command log. Clock control belongs to the host. */
public final class MatchState {
    public static final int MAX_EDITS=120, MAX_CLOCK_EVENTS=256;
    public static final class ClockEvent {
        public final long revision,at,pausedMs,wallAt; public final boolean running;
        ClockEvent(long revision,long at,boolean running,long pausedMs,long wallAt){
            if(revision<0||at<0||at>86400000L||pausedMs < -1||pausedMs>31536000000L)throw new IllegalArgumentException("Clock event");
            if(wallAt<0||wallAt>253402300799999L)throw new IllegalArgumentException("Clock wall time");
            this.revision=revision;this.at=at;this.running=running;this.pausedMs=pausedMs;this.wallAt=wallAt;
        }
    }
    public final ArrayList<ClockEvent> clockEvents=new ArrayList<>();
    public long clockEventsDropped=0,pauseWallMs=0;
    public void recordClock(long revision,long at,boolean running){recordClock(revision,at,running,-1);}
    public void recordClock(long revision,long at,boolean running,long pausedMs){recordClock(revision,at,running,pausedMs,0);}
    public void recordClock(long revision,long at,boolean running,long pausedMs,long wallAt){
        if(!clockEvents.isEmpty()&&clockEvents.get(clockEvents.size()-1).revision>=revision)
            throw new IllegalArgumentException("Clock event order");
        if(clockEvents.size()==MAX_CLOCK_EVENTS){clockEvents.remove(0);clockEventsDropped++;}
        clockEvents.add(new ClockEvent(revision,at,running,pausedMs,wallAt));
    }
    private String clockHistory(){
        String[] fields=new String[1+clockEvents.size()];
        fields[0]=Wire.pack(Long.toString(clockEventsDropped),Long.toString(pauseWallMs));
        for(int i=0;i<clockEvents.size();i++){
            ClockEvent e=clockEvents.get(i);
            fields[i+1]=Wire.pack(Long.toString(e.revision),Long.toString(e.at),Boolean.toString(e.running),Long.toString(e.pausedMs),Long.toString(e.wallAt));
        }
        return Wire.pack(fields);
    }
    private void restoreClockHistory(String raw){
        String[] fields=Wire.unpack(raw);
        if(fields.length<1||fields.length>MAX_CLOCK_EVENTS+1)throw new IllegalArgumentException("Clock history");
        // v1.8 stored only the dropped count; preserve its history without inventing durations.
        if(fields[0].matches("[0-9]+"))clockEventsDropped=Long.parseLong(fields[0]);
        else {
            String[] meta=Wire.unpack(fields[0]);if(meta.length!=2)throw new IllegalArgumentException("Clock metadata");
            clockEventsDropped=Long.parseLong(meta[0]);pauseWallMs=Long.parseLong(meta[1]);
        }
        if(clockEventsDropped<0||pauseWallMs<0||pauseWallMs>253402300799999L)throw new IllegalArgumentException("Clock count");
        for(int i=1;i<fields.length;i++){
            String[] f=Wire.unpack(fields[i]);
            if((f.length!=3&&f.length!=4&&f.length!=5)||!(f[2].equals("true")||f[2].equals("false")))throw new IllegalArgumentException("Clock event");
            recordClock(Long.parseLong(f[0]),Long.parseLong(f[1]),Boolean.parseBoolean(f[2]),f.length>=4?Long.parseLong(f[3]):-1,f.length==5?Long.parseLong(f[4]):0);
        }
    }
    public static final class Edit {
        public final String id, kind, team, target;
        public final long at,wallAt;
        public Edit(String id,String kind,String team,String target,long at){this(id,kind,team,target,at,0);}
        public Edit(String id,String kind,String team,String target,long at,long wallAt) {
            if(wallAt<0||wallAt>253402300799999L)throw new IllegalArgumentException("Event wall time");
            if(id==null || id.length()>80 || id.isEmpty() || at<0 || at>86400000L)
                throw new IllegalArgumentException("Invalid edit");
            if(!Arrays.asList("GOAL","GREEN","YELLOW","RED","REMOVE","SUB","FORMAT","PERIOD","ANNOTATE","SHORT_CORNER","CORNER_END","ADJUST").contains(kind))
                throw new IllegalArgumentException("Invalid event");
            if(!"A".equals(team) && !"B".equals(team)) throw new IllegalArgumentException("Invalid team");
            if(target==null || target.length()>80 || ("REMOVE".equals(kind)&&target.isEmpty()))
                throw new IllegalArgumentException("Invalid target");
            if(kind.equals("SHORT_CORNER")){if(!target.isEmpty())CornerDetails.started(target);}
            else if(kind.equals("CORNER_END")){
                if(target.isEmpty()||!UUID.fromString(target).toString().equals(target))throw new IllegalArgumentException("Invalid corner reference");
            }else if(kind.equals("ADJUST")){
                if(!team.equals("A"))throw new IllegalArgumentException("Clock adjustment");
                adjustmentMs(target);
            }else if(kind.equals("ANNOTATE"))IncidentDetails.annotationId(target);
            else if(!kind.equals("REMOVE")&&!kind.equals("FORMAT")&&!kind.equals("PERIOD"))IncidentDetails.validate(kind,target);
            this.id=id;this.kind=kind;this.team=team;this.target=target;this.at=at;this.wallAt=wallAt;
        }
        public String encode(){return wallAt==0?Wire.pack(id,kind,team,target,Long.toString(at)):
            Wire.pack(id,kind,team,target,Long.toString(at),Long.toString(wallAt));}
        public static Edit decode(String s){String[] f=Wire.unpack(s);if(f.length!=5&&f.length!=6)throw new IllegalArgumentException("Edit");
            return new Edit(f[0],f[1],f[2],f[3],Long.parseLong(f[4]),f.length==6?Long.parseLong(f[5]):0);}
    }
    public String session, owner="H";
    public long epoch=1, revision=0, baseMs=0, anchorMs;
    private long breakAnchor=-1,breakBase=0;
    /** Lab defaults: two minutes between periods, ten at the halfway interval. */
    public long breakDuration(){
        if(period()>=format()[0])return 0;
        return (format()[0]%2==0&&period()==format()[0]/2?10:2)*60000L;
    }
    public long breakElapsed(){
        return breakAnchor<0?0:Math.min(breakDuration(),breakBase+Math.max(0,now.getAsLong()-breakAnchor));
    }
    public long breakRemaining(){return canAdvance()?Math.max(0,breakDuration()-breakElapsed()):0;}
    public void restoreBreakElapsed(long ms){
        if(ms<0||ms>600000)throw new IllegalArgumentException("Break duration");
        if(canAdvance()){breakBase=Math.min(ms,breakDuration());breakAnchor=now.getAsLong();}
    }
    public void startBreakIfNeeded(){
        if(canAdvance()&&breakAnchor<0){breakBase=0;breakAnchor=now.getAsLong();}
    }
    public boolean running=false;
    public final ArrayList<Edit> log=new ArrayList<>();
    private final LongSupplier now;
    public MatchState(LongSupplier now){this(now,UUID.randomUUID().toString());}
    private MatchState(LongSupplier now,String session){this.now=now;anchorMs=now.getAsLong();this.session=session;}
    /** Operator presets: number of periods x minutes per period. */
    public static String[] formatPresets(){return new String[]{"4x10","4x15","2x20","2x30","2x35"};}
    public int[] format(){
        for(int i=log.size()-1;i>=0;i--)if(log.get(i).kind.equals("FORMAT")){
            String[] f=log.get(i).target.split("x",-1);return new int[]{Integer.parseInt(f[0]),Integer.parseInt(f[1])};
        }
        return new int[]{2,35};
    }
    public int period(){int p=1;for(Edit e:log)if(e.kind.equals("PERIOD"))p++;return p;}
    public long periodEnd(){return (long)period()*format()[1]*60000L;}
    public long elapsed(){return Math.min(periodEnd(),baseMs+(running?Math.max(0,now.getAsLong()-anchorMs):0));}
    public boolean canConfigure(){
        if(!clockEvents.isEmpty()||running||baseMs!=0)return false;
        for(Edit e:log)if(!e.kind.equals("FORMAT"))return false;
        return true;
    }
    public boolean canAdvance(){return !running&&elapsed()>=periodEnd()&&period()<format()[0];}
    public boolean atPeriodEnd(){return elapsed()>=periodEnd();}
    public String clockButtonLabel(){
        if(running)return "Pause timer";
        long start=(long)(period()-1)*format()[1]*60000L;
        for(int i=clockEvents.size()-1;i>=0;i--){
            ClockEvent e=clockEvents.get(i);
            if(e.at<start)break;
            if(e.running)return "Resume timer";
        }
        return "Start timer";
    }
    /** Signed change to remaining time, in milliseconds. Bounded for safe clock edits. */
    public static long adjustmentMs(String value){
        if(value==null||!value.matches("[+-][1-9][0-9]{0,2}"))throw new IllegalArgumentException("Clock adjustment");
        int seconds=Integer.parseInt(value);
        if(Math.abs(seconds)>300)throw new IllegalArgumentException("Clock adjustment exceeds five minutes");
        return seconds*1000L;
    }
    public static void validateFormat(String value){
        if(value==null||!value.matches("[1-9][0-9]?x[1-9][0-9]{0,2}"))throw new IllegalArgumentException("Invalid match format");
        String[] f=value.split("x");int periods=Integer.parseInt(f[0]),minutes=Integer.parseInt(f[1]);
        if(periods>20||minutes>180||(long)periods*minutes>1440)throw new IllegalArgumentException("Invalid match format");
    }
    /** Validate user actions against the current live state, not while restoring history. */
    public void validateAction(Edit e){
        if(e.kind.equals("ADJUST")){
            long shifted=elapsed()+-adjustmentMs(e.target);
            long start=periodEnd()-(long)format()[1]*60000L;
            if(shifted<start||shifted>periodEnd())throw new IllegalArgumentException("Adjustment exceeds period bounds");
        }
        if(e.kind.equals("ANNOTATE"))validateAnnotation(e);
        if(e.kind.equals("CORNER_END"))validateCornerEnd(e);
        if(e.kind.equals("FORMAT")){validateFormat(e.target);if(!canConfigure())throw new IllegalArgumentException("Set format before starting the clock");}
        if(e.kind.equals("PERIOD")&&(!canAdvance()||!e.target.equals(Integer.toString(period()+1))))
            throw new IllegalArgumentException("Finish the current period first");
    }
    public void toggleClock(){
        baseMs=elapsed();anchorMs=now.getAsLong();running=!running;
        if(!running)startBreakIfNeeded();
    }
    /** Stable proof of the immutable log prefix; excludes ticking clock time. */
    public String prefixProof(int count){
        if(count<0||count>log.size())throw new IllegalArgumentException("Prefix size");
        try{
            java.security.MessageDigest d=java.security.MessageDigest.getInstance("SHA-256");
            for(int i=0;i<count;i++){
                byte[] b=log.get(i).encode().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                d.update(java.nio.ByteBuffer.allocate(4).putInt(b.length).array());d.update(b);
            }
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(d.digest());
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private void validateAnnotation(Edit e){
        Edit original=incidents().get(IncidentDetails.annotationId(e.target));
        if(original==null||!original.team.equals(e.team)||
           !Arrays.asList("GOAL","GREEN","YELLOW","RED").contains(original.kind))
            throw new IllegalArgumentException("Event no longer available");
        IncidentDetails.validate(original.kind,IncidentDetails.annotatedPlayer(e.target));
    }
    public boolean contains(String id){for(Edit e:log)if(e.id.equals(id))return true;return false;}
    public LinkedHashMap<String,Edit> incidents(){
        LinkedHashMap<String,Edit> result=new LinkedHashMap<>();
        for(Edit e:log) if(e.kind.equals("REMOVE"))result.remove(e.target);
        else if(e.kind.equals("ANNOTATE")){
            String id=IncidentDetails.annotationId(e.target);Edit old=result.get(id);
            if(old!=null)result.put(id,new Edit(id,old.kind,old.team,IncidentDetails.annotatedPlayer(e.target),old.at,old.wallAt));
        }else if(!e.kind.equals("FORMAT")&&!e.kind.equals("PERIOD")&&!e.kind.equals("CORNER_END")&&!e.kind.equals("ADJUST"))result.put(e.id,e);
        return result;
    }
    /** Most recent surviving corner, unless it has been explicitly taken. */
    public Edit activeCorner(){
        Edit latest=null;
        for(Edit e:incidents().values())if(e.kind.equals("SHORT_CORNER"))latest=e;
        if(latest==null)return null;
        for(Edit e:log)if(e.kind.equals("CORNER_END")&&e.target.equals(latest.id))return null;
        return latest;
    }
    private void validateCornerEnd(Edit e){
        Edit c=activeCorner();
        if(c==null||!c.id.equals(e.target)||!c.team.equals(e.team))
            throw new IllegalArgumentException("Corner is no longer active");
    }
    public boolean apply(Edit e){return apply(e,true);}
    // A host-confirmed edit must not be rejected because a peer's running
    // clock is a few milliseconds behind the authority.
    boolean applyConfirmed(Edit e){return apply(e,true,false);}
    // Snapshot decoding replays the log without applying clock changes twice.
    boolean apply(Edit e,boolean affectClock){return apply(e,affectClock,affectClock);}
    private boolean apply(Edit e,boolean affectClock,boolean validateClock){
        if(contains(e.id))return false;
        if(log.size()>=MAX_EDITS)throw new IllegalStateException("Match log is full");
        // A snapshot already contains the final clock value. Historical edits
        // must not be checked against it or applied a second time.
        if(validateClock&&e.kind.equals("ADJUST")){
            long shifted=elapsed()-adjustmentMs(e.target);
            long start=periodEnd()-(long)format()[1]*60000L;
            if(shifted<start||shifted>periodEnd())throw new IllegalArgumentException("Adjustment exceeds period bounds");
        }
        if(e.kind.equals("ANNOTATE"))validateAnnotation(e);
        if(e.kind.equals("CORNER_END"))validateCornerEnd(e);
        if(e.kind.equals("FORMAT")){validateFormat(e.target);if(e.at!=0)throw new IllegalArgumentException("Invalid format time");}
        if(e.kind.equals("PERIOD")&&(!e.target.matches("[2-9]|1[0-9]|20")||
            Integer.parseInt(e.target)!=period()+1||period()>=format()[0]||e.at<periodEnd()))
            throw new IllegalArgumentException("Invalid period");
        if(e.kind.equals("REMOVE") && !incidents().containsKey(e.target))
            throw new IllegalArgumentException("Event no longer exists");
        if(e.kind.equals("ADJUST")&&affectClock){
            long start=periodEnd()-(long)format()[1]*60000L;
            baseMs=Math.max(start,Math.min(periodEnd(),elapsed()+-adjustmentMs(e.target)));
            anchorMs=now.getAsLong();
            if(baseMs<periodEnd()){breakAnchor=-1;breakBase=0;}
            else {running=false;startBreakIfNeeded();}
        }
        log.add(e);
        if(e.kind.equals("PERIOD")){breakAnchor=-1;breakBase=0;}
        return true;
    }
    /** Display only: wire team IDs remain A/B for compatibility. */
    public static String teamMark(String team){
        if("A".equals(team))return "H";
        if("B".equals(team))return "A";
        return "?";
    }
    public int score(String team){int n=0;for(Edit e:incidents().values())if(e.kind.equals("GOAL")&&e.team.equals(team))n++;return n;}
    public String encode(){
        String[] f=new String[9+log.size()];
        f[0]=session;f[1]=owner;f[2]=Long.toString(epoch);f[3]=Long.toString(elapsed());
        f[4]=Boolean.toString(running);f[5]=Integer.toString(log.size());
        for(int i=0;i<log.size();i++)f[6+i]=log.get(i).encode();
        f[6+log.size()]=Long.toString(revision);
        f[7+log.size()]=clockHistory();
        f[8+log.size()]=Long.toString(breakElapsed());
        return Wire.pack(f);
    }
    public static MatchState decode(String s,LongSupplier now){
        String[] f=Wire.unpack(s);
        if(f.length<6)throw new IllegalArgumentException("State");
        int n=Integer.parseInt(f[5]);if(n<0||n>MAX_EDITS||(f.length!=6+n&&f.length!=7+n&&f.length!=8+n&&f.length!=9+n))throw new IllegalArgumentException("State size");
        if(f[0].isEmpty()||f[0].length()>80||!("H".equals(f[1])||"C".equals(f[1])))throw new IllegalArgumentException("State identity");
        MatchState m=new MatchState(now,f[0]);m.owner=f[1];m.epoch=Long.parseLong(f[2]);m.baseMs=Long.parseLong(f[3]);
        if(m.epoch<1||m.baseMs<0||m.baseMs>86400000L)throw new IllegalArgumentException("State values");
        m.running=Boolean.parseBoolean(f[4]);m.anchorMs=now.getAsLong();
        for(int i=0;i<n;i++)m.apply(Edit.decode(f[6+i]),false);
        if(f.length>=7+n){m.revision=Long.parseLong(f[6+n]);if(m.revision<0)throw new IllegalArgumentException("Revision");}
        if(f.length>=8+n)m.restoreClockHistory(f[7+n]);
        if(f.length==9+n)m.restoreBreakElapsed(Long.parseLong(f[8+n]));
        else m.startBreakIfNeeded();
        return m;
    }
    public MatchState copy(LongSupplier clock){return decode(encode(),clock);}
    /** Detach the same match from its peer. Keep identity, events and clock history. */
    public MatchState detach(LongSupplier clock){
        MatchState local=copy(clock);local.owner="H";local.epoch++;local.revision++;return local;
    }
}
