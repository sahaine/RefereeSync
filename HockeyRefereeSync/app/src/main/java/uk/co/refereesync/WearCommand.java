package uk.co.refereesync;

import java.nio.*;
import java.util.UUID;

/** Versioned, bounded watch card command. A stable ID makes retries idempotent. */
public final class WearCommand {
    public final UUID match,id;
    public final int kind,side,player,seconds,reason;
    public final long created;
    public WearCommand(UUID match,UUID id,int kind,int side,int player,int seconds,int reason,long created){
        if(match==null||id==null||kind<1||kind>3||side<0||side>1||player<0||player>999||
           (kind==3?seconds!=0:seconds<1||seconds>86400)||created<=0)
            throw new IllegalArgumentException("Invalid card");
        IncidentDetails.reasonLabel(reason);
        this.match=match;this.id=id;this.kind=kind;this.side=side;this.player=player;
        this.seconds=seconds;this.reason=reason;this.created=created;
    }
    public String kind(){return kind==1?"GREEN":kind==2?"YELLOW":"RED";}
    public String team(){return side==0?"A":"B";}
    public String target(){return IncidentDetails.player(Integer.toString(player),seconds*1000L,reason);}
    private static void put(ByteBuffer b,UUID id){b.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());}
    private static UUID get(ByteBuffer b){return new UUID(b.getLong(),b.getLong());}
    public byte[] encode(){
        ByteBuffer b=ByteBuffer.allocate(50);b.put((byte)1);put(b,match);put(b,id);
        b.put((byte)kind).put((byte)side).putShort((short)player).putInt(seconds).put((byte)reason).putLong(created);
        return b.array();
    }
    public static WearCommand decode(byte[] data){
        if(data==null||data.length!=50)throw new IllegalArgumentException("Command size");
        ByteBuffer b=ByteBuffer.wrap(data);if(b.get()!=1)throw new IllegalArgumentException("Command version");
        UUID match=get(b),id=get(b);
        return new WearCommand(match,id,b.get()&255,b.get()&255,b.getShort()&65535,b.getInt(),b.get()&255,b.getLong());
    }
    public static byte[] ack(UUID id,int status){
        if(status<1||status>3)throw new IllegalArgumentException("Status");
        ByteBuffer b=ByteBuffer.allocate(17);put(b,id);b.put((byte)status);return b.array();
    }
    public static UUID ackId(byte[] data){
        if(data==null||data.length!=17||data[16]<1||data[16]>3)throw new IllegalArgumentException("Ack");
        return get(ByteBuffer.wrap(data));
    }
    public static int ackStatus(byte[] data){ackId(data);return data[16];}
}
