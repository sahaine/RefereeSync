package uk.co.refereesync;

import java.nio.*;
import java.util.*;

/** Small, versioned, read-only watch projection. No player names or IDs. */
public final class WearFrame {
    public static final int MAX_PENALTIES=120;
    public static final long RETAIN_MS=120000;
    public static final class Penalty {
        public final int side,kind; public final long end,finishedWall;
        public Penalty(int side,int kind,long end,long finishedWall){
            if(side<0||side>1||kind<1||kind>3||end<0||end>172800000L||finishedWall<0)
                throw new IllegalArgumentException("Penalty");
            this.side=side;this.kind=kind;this.end=end;this.finishedWall=finishedWall;
        }
    }
    public final UUID matchId;
    public final long revision,elapsed,periodEnd,wall;
    public final boolean running;
    public final int home,away,period,periods;
    public final List<Penalty> penalties;
    public final Set<UUID> recordedIds;
    public WearFrame(UUID matchId,long revision,long elapsed,long periodEnd,long wall,boolean running,
                     int home,int away,int period,int periods,List<Penalty> penalties){
        this(matchId,revision,elapsed,periodEnd,wall,running,home,away,period,periods,penalties,Collections.emptySet());
    }
    public WearFrame(UUID matchId,long revision,long elapsed,long periodEnd,long wall,boolean running,
                     int home,int away,int period,int periods,List<Penalty> penalties,Set<UUID> ids){
        if(ids==null||ids.size()>120)throw new IllegalArgumentException("Recorded IDs");
        if(matchId==null||revision<0||elapsed<0||periodEnd<elapsed||periodEnd>86400000L||wall<=0||
           home<0||home>999||away<0||away>999||period<1||period>periods||periods>20||
           penalties==null||penalties.size()>MAX_PENALTIES)throw new IllegalArgumentException("Frame");
        this.matchId=matchId;this.revision=revision;this.elapsed=elapsed;this.periodEnd=periodEnd;this.wall=wall;
        this.running=running;this.home=home;this.away=away;this.period=period;this.periods=periods;
        this.penalties=Collections.unmodifiableList(new ArrayList<>(penalties));
        this.recordedIds=Collections.unmodifiableSet(new HashSet<>(ids));
    }
    /** Hit testing in the normalized 300 x 300 round face coordinate space. */
    public static int penaltySide(float x,float y){
        if(x<20||x>280||y<175||y>247)return -1;
        return x<150?0:1;
    }
    public long elapsedAt(long now){
        return Math.min(periodEnd,elapsed+(running?Math.max(0,now-wall):0));
    }
    public long remaining(Penalty p,long now){return Math.max(0,p.end-elapsedAt(now));}
    public long signedRemaining(Penalty p,long now){
        long left=remaining(p,now);if(left>0)return left;
        long finished=p.finishedWall>0?p.finishedWall:
            running&&p.end>=elapsed&&p.end<=periodEnd?wall+(p.end-elapsed):0;
        return finished>0?-Math.max(0,now-finished):-Math.max(0,elapsedAt(now)-p.end);
    }
    public boolean visible(Penalty p,long now){
        if(remaining(p,now)>0)return true;
        long endWall=p.finishedWall>0?p.finishedWall:
            running&&p.end>=elapsed&&p.end<=periodEnd?wall+(p.end-elapsed):0;
        // A legacy event without a reliable wall time is kept conservatively.
        return endWall==0||now<endWall||now-endWall<RETAIN_MS;
    }
    /** Prefer the next active penalty; otherwise show the most recently ended one. */
    public Penalty soonest(int side,long now){
        Penalty best=null;
        for(Penalty p:penalties){
            if(p.side!=side||!visible(p,now))continue;
            if(best==null){best=p;continue;}
            long a=remaining(p,now),b=remaining(best,now);
            if((a>0&&b==0)||(a>0&&b>0&&a<b)||(a==0&&b==0&&p.end>best.end))best=p;
        }
        return best;
    }
    public byte[] encode(){
        ByteBuffer b=ByteBuffer.allocate(70+18*penalties.size()+16*recordedIds.size()).order(ByteOrder.BIG_ENDIAN);
        b.put((byte)3).putLong(matchId.getMostSignificantBits()).putLong(matchId.getLeastSignificantBits()).putLong(revision).putLong(elapsed).putLong(periodEnd).putLong(wall)
         .put((byte)(running?1:0)).putInt(home).putInt(away).putInt(period).putInt(periods)
         .putShort((short)penalties.size());
        for(Penalty p:penalties)b.put((byte)p.side).put((byte)p.kind).putLong(p.end).putLong(p.finishedWall);
        b.putShort((short)recordedIds.size());
        for(UUID id:recordedIds)b.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        return b.array();
    }
    public static WearFrame decode(byte[] data){
        if(data==null||data.length<70||data.length>70+18*MAX_PENALTIES+16*120)throw new IllegalArgumentException("Frame size");
        try{
            ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
            if(b.get()!=3)throw new IllegalArgumentException("Version");
            UUID match=new UUID(b.getLong(),b.getLong());
            long rev=b.getLong(),elapsed=b.getLong(),end=b.getLong(),wall=b.getLong();
            byte running=b.get();if(running!=0&&running!=1)throw new IllegalArgumentException("Clock");
            int home=b.getInt(),away=b.getInt(),period=b.getInt(),periods=b.getInt(),n=b.getShort()&65535;
            if(n>MAX_PENALTIES||b.remaining()<n*18+2)throw new IllegalArgumentException("Penalties");
            List<Penalty> ps=new ArrayList<>();
            for(int i=0;i<n;i++)ps.add(new Penalty(b.get()&255,b.get()&255,b.getLong(),b.getLong()));
            int count=b.getShort()&65535;
            if(count>120||b.remaining()!=count*16)throw new IllegalArgumentException("Recorded IDs");
            Set<UUID> ids=new HashSet<>();
            for(int i=0;i<count;i++)ids.add(new UUID(b.getLong(),b.getLong()));
            return new WearFrame(match,rev,elapsed,end,wall,running==1,home,away,period,periods,ps,ids);
        }catch(BufferUnderflowException e){throw new IllegalArgumentException("Truncated frame",e);}
    }
}
