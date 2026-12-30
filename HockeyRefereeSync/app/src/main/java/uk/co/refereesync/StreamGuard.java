package uk.co.refereesync;

import java.io.Closeable;
import java.io.IOException;

/** Fence callbacks and failures from previous accepted sockets, even when a
 * listener remains open across several connections. */
public final class StreamGuard {
    private long serial=0;
    private Closeable socket;
    public synchronized long begin(Closeable s){socket=s;return ++serial;}
    public synchronized boolean current(long token){return token==serial;}
    public synchronized void invalidate(){serial++;socket=null;}
    public synchronized void closeIfCurrent(long token){
        if(token!=serial||socket==null)return;
        try{socket.close();}catch(IOException ignored){}
    }
    public synchronized void clear(long token){if(token==serial)socket=null;}
}
