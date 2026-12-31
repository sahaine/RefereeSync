package uk.co.refereesync;

import java.nio.*;
import java.util.*;

/** Durable watch outbox. Replays retain their IDs; review entries are never
 * silently resent or counted in the provisional score. */
public final class WearOutbox {
    public static final int MAX=64,PENDING=0,ACKED=1,REVIEW=2;
    public static final class Entry {
        public final WearCommand command;public int status;
        Entry(WearCommand c,int s){command=c;status=s;}
    }
    public final List<Entry> entries=new ArrayList<>();
    public void add(WearCommand c){
        if(entries.size()>=MAX)throw new IllegalStateException("Outbox full");
        for(Entry e:entries)if(e.command.id.equals(c.id))return;
        entries.add(new Entry(c,PENDING));
    }
    public Entry find(UUID id){for(Entry e:entries)if(e.command.id.equals(id))return e;return null;}
    public Entry next(){for(Entry e:entries)if(e.status==PENDING)return e;return null;}
    public void acknowledge(UUID id,int status){
        Entry e=find(id);if(e!=null)e.status=status==1?ACKED:REVIEW;
    }
    public void retry(UUID id){Entry e=find(id);if(e!=null&&e.status==REVIEW)e.status=PENDING;}
    public void discard(UUID id){entries.removeIf(e->e.command.id.equals(id));}
    public void reconcile(WearFrame f){
        if(f==null)return;
        entries.removeIf(e->e.command.match.equals(f.matchId)&&f.recordedIds.contains(e.command.id));
    }
    public byte[] encode(){
        ByteBuffer b=ByteBuffer.allocate(3+59*entries.size());b.put((byte)1).putShort((short)entries.size());
        for(Entry e:entries)b.put((byte)e.status).put(e.command.encode());return b.array();
    }
    public static WearOutbox decode(byte[] raw){
        WearOutbox q=new WearOutbox();if(raw==null||raw.length==0)return q;
        if(raw.length<3||raw.length>3+59*MAX)throw new IllegalArgumentException("Outbox size");
        ByteBuffer b=ByteBuffer.wrap(raw);if(b.get()!=1)throw new IllegalArgumentException("Outbox version");
        int count=b.getShort()&65535;if(count>MAX||b.remaining()!=59*count)throw new IllegalArgumentException("Outbox count");
        for(int i=0;i<count;i++){
            int status=b.get()&255;if(status>REVIEW)throw new IllegalArgumentException("Outbox status");
            byte[] cmd=new byte[58];b.get(cmd);WearCommand c=WearCommand.decode(cmd);
            q.add(c);q.find(c.id).status=status;
        }return q;
    }
    public WearFrame project(WearFrame f,long now){
        if(f==null)return null;
        int home=f.home,away=f.away;List<WearFrame.Penalty> ps=new ArrayList<>(f.penalties);
        for(Entry e:entries){
            WearCommand c=e.command;
            if(e.status==REVIEW||!c.match.equals(f.matchId)||f.recordedIds.contains(c.id))continue;
            if(c.kind==4){if(c.side==0)home++;else away++;}
            else if(c.seconds>0&&ps.size()<WearFrame.MAX_PENALTIES)
                ps.add(new WearFrame.Penalty(c.side,c.kind,c.at+c.seconds*1000L,0));
        }
        return new WearFrame(f.matchId,f.revision,f.elapsed,f.periodEnd,f.wall,f.running,home,away,
            f.period,f.periods,ps,f.recordedIds);
    }
}
