package uk.co.refereesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import uk.co.refereesync.MatchState.Edit;

/**
 * Compact v5 transport packets. The internal Wire format remains useful for
 * storage and tests; it is never sent as base64 over the radio. Integers use
 * unsigned LEB128, UUIDs use 16 bytes, and snapshots use typed fields.
 */
public final class PacketCodec {
    private PacketCodec(){}
    private static final int MAGIC=0xd5, MAX=65535;
    private static final String[] TYPES={"","HELLO","STATE","WANT","OFFER","READY","REVOKE",
        "RELEASED","EDIT","CANCEL","ERROR","PING","PONG","SIM_BEGIN","SIM_RESUME","SIM_ACK","DELTA","RESYNC","GRANT","PATCH","TIME","ACK","CLOCK_SET","CLOCK_REPLY","END_SHARE","END_REPLY"};
    private static final String[] KINDS={"GOAL","GREEN","YELLOW","RED","REMOVE","SUB","FORMAT","PERIOD","ANNOTATE","SHORT_CORNER","CORNER_END","ADJUST"};
    private static final java.util.function.LongSupplier ZERO=()->0L;
    private static boolean helloExtended(String v){return v.matches("([6-9]|1[0-9]|2[012])");}
    private static boolean helloProof(String v){return v.matches("([7-9]|1[0-9]|2[012])");}
    private static int index(String[] a,String s)throws IOException{
        for(int i=0;i<a.length;i++)if(a[i].equals(s))return i;
        throw new IOException("Unknown value");
    }
    private static void num(DataOutputStream o,long n)throws IOException{
        if(n<0)throw new IOException("Negative integer");
        while((n&~0x7fL)!=0){o.writeByte((int)(n&127)|128);n>>>=7;}o.writeByte((int)n);
    }
    private static long num(DataInputStream i)throws IOException{
        long n=0;
        for(int shift=0;shift<63;shift+=7){
            int b=i.readUnsignedByte();n|=(long)(b&127)<<shift;
            if((b&128)==0)return n;
        }
        throw new IOException("Integer overflow");
    }
    private static long flag(long value,boolean bit)throws IOException{
        if(value<0||value>(Long.MAX_VALUE>>>1))throw new IOException("Flagged integer overflow");
        return (value<<1)|(bit?1:0);
    }
    private static void str(DataOutputStream o,String s,int max)throws IOException{
        byte[] b=s.getBytes(StandardCharsets.UTF_8);
        if(b.length>max)throw new IOException("String too long");num(o,b.length);o.write(b);
    }
    private static String str(DataInputStream i,int max)throws IOException{
        long n=num(i);if(n>max)throw new IOException("String too long");
        byte[] b=new byte[(int)n];i.readFully(b);return new String(b,StandardCharsets.UTF_8);
    }
    private static void proof(DataOutputStream out,String s)throws IOException{
        if(s.isEmpty()){out.writeByte(0);return;}
        byte[] b;
        try{b=Base64.getUrlDecoder().decode(s);}catch(IllegalArgumentException e){throw new IOException("Invalid proof",e);}
        if(b.length!=32||!Base64.getUrlEncoder().withoutPadding().encodeToString(b).equals(s))throw new IOException("Invalid proof");
        out.writeByte(1);out.write(b);
    }
    private static String proof(DataInputStream in)throws IOException{
        int tag=in.readUnsignedByte();if(tag==0)return "";if(tag!=1)throw new IOException("Invalid proof tag");
        byte[] b=new byte[32];in.readFully(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
    private static void id(DataOutputStream o,String s)throws IOException{
        if(s.isEmpty()){o.writeByte(0);return;}
        try{
            UUID u=UUID.fromString(s);
            if(u.toString().equalsIgnoreCase(s)){
                o.writeByte(1);o.writeLong(u.getMostSignificantBits());o.writeLong(u.getLeastSignificantBits());return;
            }
        }catch(IllegalArgumentException ignored){}
        o.writeByte(2);str(o,s,80); // non-UUID IDs supported for imported/test records
    }
    private static String id(DataInputStream i)throws IOException{
        switch(i.readUnsignedByte()){
            case 0:return "";
            case 1:return new UUID(i.readLong(),i.readLong()).toString();
            case 2:return str(i,80);
            default:throw new IOException("Invalid ID");
        }
    }
    /** One byte packs kind (4 bits), team (1 bit), and target shape (3 bits).
     * Player numbers, durations and formats are unsigned integers on the wire. */
    private static long playerCode(String player,int reason)throws IOException{
        try{IncidentDetails.reasonLabel(reason);
            return (player.isEmpty()?1000:positive(player))+1001L*reason;
        }catch(RuntimeException e){throw new IOException("Player code",e);}
    }
    private static String playerFromCode(long value,long duration){
        int reason=(int)(value/1001),player=(int)(value%1001);
        return IncidentDetails.player(player==1000?"":Integer.toString(player),duration,reason);
    }
    private static void edit(DataOutputStream o,Edit e)throws IOException{
        int kind=index(KINDS,e.kind),tag=0;
        if(!e.target.isEmpty()){
            if(e.kind.equals("REMOVE")||e.kind.equals("CORNER_END"))tag=1;
            else if(e.kind.equals("SHORT_CORNER"))tag=7;
            else if(e.kind.equals("SUB"))tag=3;
            else if(e.kind.equals("FORMAT"))tag=4;
            else if(e.kind.equals("PERIOD")||e.kind.equals("ADJUST"))tag=5;
            else if(e.kind.equals("ANNOTATE"))tag=6;
            else tag=2;
        }
        id(o,e.id);o.writeByte(kind|(e.team.equals("B")?16:0)|(tag<<5));num(o,e.at);num(o,e.wallAt);
        String[] f=e.target.split(":",-1);
        switch(tag){
            case 0:break;
            case 1:id(o,e.target);break;
            case 2:num(o,playerCode(f[1],IncidentDetails.reason(e.target)));num(o,positive(f[2]));break;
            case 3:num(o,positive(f[1]));num(o,positive(f[2]));break;
            case 4:
                MatchState.validateFormat(e.target);String[] fmt=e.target.split("x");
                num(o,positive(fmt[0]));num(o,positive(fmt[1]));break;
            case 5:
                if(e.kind.equals("ADJUST")){
                    long ms=MatchState.adjustmentMs(e.target),seconds=Math.abs(ms)/1000;
                    num(o,seconds==10?(ms>0?1:2):seconds*2+(ms>0?1:2));
                }else num(o,positive(e.target));break;
            case 6:
                IncidentDetails.annotationId(e.target);String[] a=e.target.split(":");
                id(o,a[1]);num(o,playerCode(a[2],IncidentDetails.reason(IncidentDetails.annotatedPlayer(e.target))));num(o,positive(a[3]));break;
            case 7:num(o,CornerDetails.started(e.target));num(o,CornerDetails.duration(e.target));break;
            default:throw new IOException("Target shape");
        }
    }
    private static Edit edit(DataInputStream i)throws IOException{
        String id=id(i);int flags=i.readUnsignedByte(),kind=flags&15,tag=flags>>>5;
        if(kind>=KINDS.length)throw new IOException("Invalid event");
        String k=KINDS[kind],target="";long at=num(i),wallAt=num(i);
        try{
            switch(tag){
                case 0:break;
                case 1:if(!k.equals("REMOVE")&&!k.equals("CORNER_END"))throw new IOException("Target kind");target=id(i);break;
                case 2:
                    if(k.equals("REMOVE")||k.equals("SUB")||k.equals("FORMAT")||k.equals("PERIOD"))throw new IOException("Target kind");
                    long player=num(i);target=playerFromCode(player,num(i));break;
                case 3:
                    if(!k.equals("SUB"))throw new IOException("Target kind");
                    target=IncidentDetails.substitution(Long.toString(num(i)),Long.toString(num(i)));break;
                case 4:
                    if(!k.equals("FORMAT"))throw new IOException("Target kind");
                    target=num(i)+"x"+num(i);MatchState.validateFormat(target);break;
                case 5:
                    long value=num(i);
                    if(k.equals("ADJUST")){
                        if(value==1||value==2)target=value==1?"+10":"-10";
                        else {
                            long seconds=(value-1)/2;
                            if(seconds<1||seconds>300||seconds==10)throw new IOException("Adjustment");
                            target=((value&1)==1?"+":"-")+seconds;
                        }
                    }
                    else if(k.equals("PERIOD"))target=Long.toString(value);else throw new IOException("Target kind");
                    break;
                case 6:if(!k.equals("ANNOTATE"))throw new IOException("Target kind");
                    String eventId=id(i);long scorer=num(i);
                    long annotationDuration=num(i);String decoded=playerFromCode(scorer,annotationDuration);
                    String[] details=decoded.split(":",-1);
                    target=IncidentDetails.annotation(eventId,details[1],annotationDuration,IncidentDetails.reason(decoded));break;
                case 7:
                    if(!k.equals("SHORT_CORNER"))throw new IOException("Target kind");
                    long started=num(i),duration=num(i);
                    if(duration!=0&&duration!=CornerDetails.DEFAULT_MS)throw new IOException("Corner duration");
                    target=CornerDetails.start(started,duration==0);break;
                default:throw new IOException("Target shape");
            }
            return new Edit(id,k,(flags&16)==0?"A":"B",target,at,wallAt);
        }catch(RuntimeException ex){throw new IOException("Invalid event",ex);}
    }
    private static void journal(DataOutputStream o,String s)throws IOException{
        String[] a=s.isEmpty()?new String[0]:Wire.unpack(s);
        if(a.length>MatchState.MAX_EDITS)throw new IOException("Journal too large");
        num(o,a.length);for(String e:a)edit(o,Edit.decode(e));
    }
    private static String journal(DataInputStream i)throws IOException{
        long n=num(i);if(n>MatchState.MAX_EDITS)throw new IOException("Journal too large");
        String[] a=new String[(int)n];for(int k=0;k<n;k++)a[k]=edit(i).encode();return Wire.pack(a);
    }
    private static void state(DataOutputStream o,String s)throws IOException{
        MatchState m=MatchState.decode(s,ZERO);
        id(o,m.session);num(o,flag(m.epoch,m.owner.equals("C")));num(o,m.revision);
        num(o,m.elapsed());o.writeBoolean(m.running);num(o,m.log.size());
        for(Edit e:m.log)edit(o,e);
        num(o,m.clockEventsDropped);num(o,m.clockEvents.size());
        for(MatchState.ClockEvent e:m.clockEvents){num(o,e.revision);num(o,e.at);num(o,((e.pausedMs+1)<<1)|(e.running?1:0));num(o,e.wallAt);}
        num(o,m.breakElapsed());
    }
    private static String state(DataInputStream i)throws IOException{
        MatchState m=new MatchState(ZERO);m.session=id(i);
        long ownership=num(i);
        m.owner=(ownership&1)==0?"H":"C";m.epoch=ownership>>>1;m.revision=num(i);m.baseMs=num(i);
        if(m.session.isEmpty()||m.epoch<1||m.baseMs>86400000L)throw new IOException("State");
        m.running=i.readBoolean();long n=num(i);if(n>MatchState.MAX_EDITS)throw new IOException("State size");
        try{for(int k=0;k<n;k++)m.apply(edit(i),false);}catch(RuntimeException ex){throw new IOException("State edits",ex);}
        m.clockEventsDropped=num(i);long clocks=num(i);
        if(clocks>MatchState.MAX_CLOCK_EVENTS)throw new IOException("Clock history size");
        try{for(int k=0;k<clocks;k++){long rev=num(i),at=num(i),flags=num(i);m.recordClock(rev,at,(flags&1)!=0,(flags>>>1)-1,num(i));}}
        catch(RuntimeException ex){throw new IOException("Clock history",ex);}
        try{m.restoreBreakElapsed(num(i));}catch(RuntimeException ex){throw new IOException("Break time",ex);}
        return m.encode();
    }
    private static long positive(String s)throws IOException{
        try{long n=Long.parseLong(s);if(n<0)throw new NumberFormatException();return n;}
        catch(NumberFormatException ex){throw new IOException("Invalid integer",ex);}
    }
    public static byte[] encode(String frame)throws IOException{
        try{
            String[] f=Wire.unpack(frame);int t=index(TYPES,f[0]);if(t==0)throw new IOException("Empty type");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(bytes);
            o.writeByte(MAGIC);o.writeByte(t);
            switch(f[0]){
                case "HELLO":
                    if(f.length!=6&&f.length!=9)throw new IOException("HELLO");
                    id(o,f[1]);num(o,positive(f[2]));journal(o,f[3]);o.writeBoolean(Boolean.parseBoolean(f[4]));num(o,positive(f[5]));
                    if(helloExtended(f[5])){
                        if(f.length!=9)throw new IOException("HELLO proof");
                        num(o,positive(f[6]));num(o,positive(f[7]));if(helloProof(f[5]))proof(o,f[8]);else str(o,f[8],64);
                    }else if(f.length!=6)throw new IOException("HELLO version");break;
                case "CLOCK_SET":
                    if(f.length!=5||!(f[4].equals("true")||f[4].equals("false")))throw new IOException("Clock set");
                    id(o,f[1]);num(o,positive(f[2]));num(o,flag(positive(f[3]),Boolean.parseBoolean(f[4])));break;
                case "CLOCK_REPLY":
                    if(f.length!=4||!(f[3].equals("true")||f[3].equals("false")))throw new IOException("Clock reply");
                    id(o,f[1]);num(o,flag(positive(f[2]),Boolean.parseBoolean(f[3])));break;
                case "TIME":
                    if(f.length!=5)throw new IOException("Time");
                    id(o,f[1]);num(o,positive(f[2]));num(o,positive(f[3]));num(o,positive(f[4]));break;
                case "PATCH":
                    if(f.length!=10)throw new IOException("Patch");
                    id(o,f[1]);num(o,positive(f[2]));num(o,positive(f[3]));num(o,positive(f[4]));
                    num(o,positive(f[5]));proof(o,f[6]);num(o,positive(f[7]));
                    o.writeBoolean(Boolean.parseBoolean(f[8]));journal(o,f[9]);break;
                case "STATE": if(f.length!=2)throw new IOException("STATE");state(o,f[1]);break;
                case "END_SHARE":
                    if(f.length!=4)throw new IOException("Shared end");
                    id(o,f[1]);num(o,positive(f[2]));num(o,positive(f[3]));break;
                case "END_REPLY":
                    if(f.length!=5||!(f[4].equals("true")||f[4].equals("false")))throw new IOException("Shared end reply");
                    id(o,f[1]);num(o,positive(f[2]));num(o,flag(positive(f[3]),Boolean.parseBoolean(f[4])));break;
                case "OFFER":case "WANT":case "ACK":
                    if(f.length!=4)throw new IOException("Handover");id(o,f[1]);num(o,positive(f[2]));num(o,positive(f[3]));break;
                case "GRANT":
                    if(f.length!=5||!(f[2].equals("H")||f[2].equals("C")))throw new IOException("Grant");
                    id(o,f[1]);num(o,flag(positive(f[3]),f[2].equals("C")));num(o,positive(f[4]));break;
                case "EDIT": if(f.length!=4)throw new IOException("EDIT");id(o,f[1]);num(o,positive(f[2]));edit(o,Edit.decode(f[3]));break;
                case "RELEASED": if(f.length!=5)throw new IOException("RELEASED");id(o,f[1]);num(o,positive(f[2]));journal(o,f[3]);num(o,positive(f[4]));break;
                case "READY":case "REVOKE":case "CANCEL":case "RESYNC":
                    if(f.length!=3)throw new IOException("Control");id(o,f[1]);num(o,positive(f[2]));break;
                case "DELTA":
                    if(f.length!=6)throw new IOException("DELTA");
                    id(o,f[1]);num(o,positive(f[2]));num(o,positive(f[3]));
                    if(f[4].equals("E")){o.writeByte(0);edit(o,Edit.decode(f[5]));}
                    else if(f[4].equals("C")){
                        String[] c=Wire.unpack(f[5]);if((c.length!=2&&c.length!=4)||!(c[1].equals("true")||c[1].equals("false")))throw new IOException("Clock");
                        long duration=c.length==4?positive(c[2]):0;
                        if(duration>31536000001L)throw new IOException("Clock duration");
                        o.writeByte(1);num(o,positive(c[0]));num(o,(duration<<1)|(Boolean.parseBoolean(c[1])?1:0));num(o,c.length==4?positive(c[3]):0);
                    }else throw new IOException("Delta kind");break;
                case "PING":case "PONG": if(f.length!=3)throw new IOException("Ping");num(o,positive(f[1]));num(o,positive(f[2]));break;
                case "SIM_BEGIN": if(f.length!=3)throw new IOException("Simulation");id(o,f[1]);num(o,positive(f[2]));break;
                case "SIM_RESUME":case "SIM_ACK": if(f.length!=2)throw new IOException("Simulation");id(o,f[1]);break;
                case "ERROR": if(f.length!=2)throw new IOException("Error");str(o,f[1],256);break;
                default:throw new IOException("Unsupported packet");
            }
            o.flush();byte[] b=bytes.toByteArray();if(b.length>MAX)throw new IOException("Packet too large");return b;
        }catch(IllegalArgumentException ex){throw new IOException("Invalid frame",ex);}
    }
    public static String decode(byte[] b)throws IOException{
        if(b.length<2||b.length>MAX)throw new IOException("Packet size");
        try{
            DataInputStream i=new DataInputStream(new ByteArrayInputStream(b));
            if(i.readUnsignedByte()!=MAGIC)throw new IOException("Protocol version mismatch");
            int type=i.readUnsignedByte();if(type==0||type>=TYPES.length)throw new IOException("Packet type");
            String t=TYPES[type],f;
            switch(t){
                case "HELLO":{
                    String sid=id(i),ep=Long.toString(num(i)),j=journal(i),rel=Boolean.toString(i.readBoolean()),v=Long.toString(num(i));
                    if(helloExtended(v)){
                        String rev=Long.toString(num(i)),count=Long.toString(num(i));
                        f=Wire.pack(t,sid,ep,j,rel,v,rev,count,helloProof(v)?proof(i):str(i,64));
                    }else f=Wire.pack(t,sid,ep,j,rel,v);break;
                }
                case "CLOCK_SET":{
                    String session=id(i),epoch=Long.toString(num(i));long flags=num(i);
                    f=Wire.pack(t,session,epoch,Long.toString(flags>>>1),Boolean.toString((flags&1)!=0));break;
                }
                case "CLOCK_REPLY":{
                    String session=id(i);long flags=num(i);
                    f=Wire.pack(t,session,Long.toString(flags>>>1),Boolean.toString((flags&1)!=0));break;
                }
                case "TIME":f=Wire.pack(t,id(i),Long.toString(num(i)),Long.toString(num(i)),Long.toString(num(i)));break;
                case "PATCH":f=Wire.pack(t,id(i),Long.toString(num(i)),Long.toString(num(i)),Long.toString(num(i)),
                    Long.toString(num(i)),proof(i),Long.toString(num(i)),Boolean.toString(i.readBoolean()),journal(i));break;
                case "STATE":f=Wire.pack(t,state(i));break;
                case "END_SHARE":f=Wire.pack(t,id(i),Long.toString(num(i)),Long.toString(num(i)));break;
                case "END_REPLY":{
                    String sid=id(i),ep=Long.toString(num(i));long flags=num(i);
                    f=Wire.pack(t,sid,ep,Long.toString(flags>>>1),Boolean.toString((flags&1)!=0));break;
                }
                case "OFFER":case "WANT":case "ACK":
                    f=Wire.pack(t,id(i),Long.toString(num(i)),Long.toString(num(i)));break;
                case "GRANT":{
                    String session=id(i);long owner=num(i);
                    f=Wire.pack(t,session,(owner&1)==0?"H":"C",Long.toString(owner>>>1),Long.toString(num(i)));break;
                }
                case "EDIT":f=Wire.pack(t,id(i),Long.toString(num(i)),edit(i).encode());break;
                case "RELEASED":f=Wire.pack(t,id(i),Long.toString(num(i)),journal(i),Long.toString(num(i)));break;
                case "READY":case "REVOKE":case "CANCEL":case "RESYNC":
                    f=Wire.pack(t,id(i),Long.toString(num(i)));break;
                case "DELTA":{
                    String session=id(i),epoch=Long.toString(num(i)),revision=Long.toString(num(i));
                    int kind=i.readUnsignedByte();
                    if(kind==0)f=Wire.pack(t,session,epoch,revision,"E",edit(i).encode());
                    else if(kind==1){
                        long ms=num(i),flags=num(i),wallAt=num(i);
                        f=Wire.pack(t,session,epoch,revision,"C",Wire.pack(Long.toString(ms),
                            Boolean.toString((flags&1)!=0),Long.toString(flags>>>1),Long.toString(wallAt)));
                    }
                    else throw new IOException("Delta kind");break;
                }
                case "PING":case "PONG":f=Wire.pack(t,Long.toString(num(i)),Long.toString(num(i)));break;
                case "SIM_BEGIN":f=Wire.pack(t,id(i),Long.toString(num(i)));break;
                case "SIM_RESUME":case "SIM_ACK":f=Wire.pack(t,id(i));break;
                case "ERROR":f=Wire.pack(t,str(i,256));break;
                default:throw new IOException("Packet type");
            }
            if(i.available()!=0)throw new IOException("Trailing bytes");return f;
        }catch(RuntimeException ex){throw new IOException("Invalid packet",ex);}
    }
    public static int write(DataOutputStream out,String frame)throws IOException{
        byte[] b=encode(frame);
        byte[] packet=new byte[b.length+2];packet[0]=(byte)(b.length>>>8);packet[1]=(byte)b.length;
        System.arraycopy(b,0,packet,2,b.length);out.write(packet);out.flush();return packet.length;
    }
    public static String read(DataInputStream in)throws IOException{
        int n=in.readUnsignedShort();if(n<2)throw new IOException("Packet size");
        byte[] b=new byte[n];in.readFully(b);return decode(b);
    }
}
