package uk.co.refereesync;

import java.util.*;
import java.util.function.LongSupplier;

/** Match data is an idempotent command log. Clock control belongs to the host. */
public final class MatchState {
    public static final int MAX_EDITS=120;
    public static final class Edit {
        public final String id, kind, team, target;
        public final long at;
        public Edit(String id,String kind,String team,String target,long at) {
            if(id==null || id.length()>80 || id.isEmpty() || at<0 || at>86400000L)
                throw new IllegalArgumentException("Invalid edit");
            if(!Arrays.asList("GOAL","GREEN","YELLOW","RED","REMOVE").contains(kind))
                throw new IllegalArgumentException("Invalid incident");
            if(!"A".equals(team) && !"B".equals(team)) throw new IllegalArgumentException("Invalid team");
            if(target==null || target.length()>80 || ("REMOVE".equals(kind)&&target.isEmpty()))
                throw new IllegalArgumentException("Invalid target");
            this.id=id;this.kind=kind;this.team=team;this.target=target;this.at=at;
        }
        public String encode(){return Wire.pack(id,kind,team,target,Long.toString(at));}
        public static Edit decode(String s){String[] f=Wire.unpack(s);if(f.length!=5)throw new IllegalArgumentException("Edit");return new Edit(f[0],f[1],f[2],f[3],Long.parseLong(f[4]));}
    }
    public String session, owner="H";
    public long epoch=1, revision=0, baseMs=0, anchorMs;
    public boolean running=false;
    public final ArrayList<Edit> log=new ArrayList<>();
    private final LongSupplier now;
    public MatchState(LongSupplier now){this(now,UUID.randomUUID().toString());}
    private MatchState(LongSupplier now,String session){this.now=now;anchorMs=now.getAsLong();this.session=session;}
    public long elapsed(){return Math.min(86400000L,baseMs+(running?Math.max(0,now.getAsLong()-anchorMs):0));}
    public void toggleClock(){baseMs=elapsed();anchorMs=now.getAsLong();running=!running;}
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
    public boolean contains(String id){for(Edit e:log)if(e.id.equals(id))return true;return false;}
    public LinkedHashMap<String,Edit> incidents(){
        LinkedHashMap<String,Edit> result=new LinkedHashMap<>();
        for(Edit e:log) if(e.kind.equals("REMOVE"))result.remove(e.target);else result.put(e.id,e);
        return result;
    }
    public boolean apply(Edit e){
        if(contains(e.id))return false;
        if(log.size()>=MAX_EDITS)throw new IllegalStateException("Match log is full");
        if(e.kind.equals("REMOVE") && !incidents().containsKey(e.target))
            throw new IllegalArgumentException("Incident no longer exists");
        log.add(e);return true;
    }
    public int score(String team){int n=0;for(Edit e:incidents().values())if(e.kind.equals("GOAL")&&e.team.equals(team))n++;return n;}
    public String encode(){
        String[] f=new String[7+log.size()];
        f[0]=session;f[1]=owner;f[2]=Long.toString(epoch);f[3]=Long.toString(elapsed());
        f[4]=Boolean.toString(running);f[5]=Integer.toString(log.size());
        for(int i=0;i<log.size();i++)f[6+i]=log.get(i).encode();
        f[6+log.size()]=Long.toString(revision);
        return Wire.pack(f);
    }
    public static MatchState decode(String s,LongSupplier now){
        String[] f=Wire.unpack(s);
        if(f.length<6)throw new IllegalArgumentException("State");
        int n=Integer.parseInt(f[5]);if(n<0||n>MAX_EDITS||(f.length!=6+n&&f.length!=7+n))throw new IllegalArgumentException("State size");
        if(f[0].isEmpty()||f[0].length()>80||!("H".equals(f[1])||"C".equals(f[1])))throw new IllegalArgumentException("State identity");
        MatchState m=new MatchState(now,f[0]);m.owner=f[1];m.epoch=Long.parseLong(f[2]);m.baseMs=Long.parseLong(f[3]);
        if(m.epoch<1||m.baseMs<0||m.baseMs>86400000L)throw new IllegalArgumentException("State values");
        m.running=Boolean.parseBoolean(f[4]);m.anchorMs=now.getAsLong();
        for(int i=0;i<n;i++)m.apply(Edit.decode(f[6+i]));
        if(f.length==7+n){m.revision=Long.parseLong(f[6+n]);if(m.revision<0)throw new IllegalArgumentException("Revision");}
        return m;
    }
    public MatchState copy(LongSupplier clock){return decode(encode(),clock);}
}
