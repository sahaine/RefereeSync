package uk.co.refereesync;

import java.util.UUID;
import java.util.function.*;

/**
 * Deterministic, transport-independent virtual blackout. Control messages travel
 * outside the match protocol. Both endpoints go logically offline while the
 * underlying socket remains open, then perform the normal reconnect handshake.
 * This is a diagnostic tool, not a substitute for radio tests.
 */
public final class Outage {
    private final LongSupplier now;
    private final Consumer<String> send,trace;
    private final Runnable down,up,fail;
    private String id="";
    private boolean initiator,waiting;
    private long deadline;
    public Outage(LongSupplier now,Consumer<String> send,Runnable down,Runnable up,Runnable fail,Consumer<String> trace){
        this.now=now;this.send=send;this.down=down;this.up=up;this.fail=fail;this.trace=trace;
    }
    public boolean active(){return !id.isEmpty();}
    public long remaining(){return active()?Math.max(0,deadline-now.getAsLong()):0;}
    public void begin(int seconds){
        if(active()||!(seconds==5||seconds==15||seconds==30))return;
        id=UUID.randomUUID().toString();initiator=true;waiting=false;deadline=now.getAsLong()+seconds*1000L;
        send.accept(Wire.pack("SIM_BEGIN",id,Integer.toString(seconds)));
        trace.accept("SIM_BEGIN seconds="+seconds);down.run();
    }
    /** Returns true if this frame was a simulator control or was dropped. */
    public boolean consume(String frame){
        String[] f;
        try{f=Wire.unpack(frame);}catch(RuntimeException ex){
            if(active()){trace.accept("SIM_DROP invalid");return true;}return false;
        }
        if(f.length==3&&f[0].equals("SIM_BEGIN")&&f[1].matches("[a-f0-9-]{36}")){
            int sec;try{sec=Integer.parseInt(f[2]);}catch(NumberFormatException ex){return true;}
            if(!(sec==5||sec==15||sec==30))return true;
            if(active()&&id.compareTo(f[1])<=0)return true;
            boolean wasActive=active();id=f[1];initiator=false;waiting=false;
            deadline=now.getAsLong()+sec*1000L+15000;
            trace.accept("SIM_PEER_BEGIN seconds="+sec);if(!wasActive)down.run();return true;
        }
        if(f.length==2&&f[0].equals("SIM_RESUME")){
            if(active()&&!initiator&&id.equals(f[1])){
                send.accept(Wire.pack("SIM_ACK",id));finish();
            }return true;
        }
        if(f.length==2&&f[0].equals("SIM_ACK")){
            if(active()&&initiator&&waiting&&id.equals(f[1]))finish();return true;
        }
        if(active()){trace.accept("SIM_DROP incoming bytes="+frame.length());return true;}
        return false;
    }
    public void tick(){
        if(!active()||now.getAsLong()<deadline)return;
        if(initiator&&!waiting){
            waiting=true;deadline=now.getAsLong()+10000;trace.accept("SIM_RESUME_SENT");
            send.accept(Wire.pack("SIM_RESUME",id));return;
        }
        trace.accept("SIM_TIMEOUT");reset();fail.run();
    }
    private void finish(){trace.accept("SIM_RESUMED");reset();up.run();}
    public void reset(){id="";initiator=false;waiting=false;deadline=0;}
}
