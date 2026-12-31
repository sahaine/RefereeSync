package uk.co.refereesync;

import java.nio.*;
import java.util.UUID;

/** Versioned, bounded watch card command. A stable ID makes retries idempotent. */
public final class WearCommand {
    public final UUID match,id;
    public final int kind,side,player,seconds,reason;
    public final long created,at;
    public WearCommand(UUID match,UUID id,int kind,int side,int player,int seconds,int reason,long created){
        this(match,id,kind,side,player,seconds,reason,created,0);
    }
    public WearCommand(UUID match,UUID id,int kind,int side,int player,int seconds,int reason,long created,long at){
        if(match==null||id==null||kind<1||kind>4||side<0||side>1||
           (kind==4?player< -1||player>999:player<0||player>999)||
           (kind==3||kind==4?seconds!=0:seconds<1||seconds>86400)||
           created<=0||at<0||at>86400000L||(kind==4&&reason!=0))
            throw new IllegalArgumentException("Invalid match action");
        IncidentDetails.reasonLabel(reason);
        this.match=match;this.id=id;this.kind=kind;this.side=side;this.player=player;
        this.seconds=seconds;this.reason=reason;this.created=created;this.at=at;
    }
    public String kind(){return kind==1?"GREEN":kind==2?"YELLOW":kind==3?"RED":"GOAL";}
    public String team(){return side==0?"A":"B";}
    public String target(){
        if(kind==4&&player<0)return "";
        return IncidentDetails.player(Integer.toString(player),seconds*1000L,reason);
    }
    private static void put(ByteBuffer b,UUID id){b.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());}
    private static UUID get(ByteBuffer b){return new UUID(b.getLong(),b.getLong());}
    public byte[] encode(){
        ByteBuffer b=ByteBuffer.allocate(58);b.put((byte)2);put(b,match);put(b,id);
        b.put((byte)kind).put((byte)side).putShort((short)player).putInt(seconds)
            .put((byte)reason).putLong(created).putLong(at);
        return b.array();
    }
    public static WearCommand decode(byte[] data){
        if(data==null||data.length!=58)throw new IllegalArgumentException("Command size");
        ByteBuffer b=ByteBuffer.wrap(data);if(b.get()!=2)throw new IllegalArgumentException("Command version");
        UUID match=get(b),id=get(b);int kind=b.get()&255,side=b.get()&255,player=b.getShort();
        return new WearCommand(match,id,kind,side,player,b.getInt(),b.get()&255,b.getLong(),b.getLong());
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
