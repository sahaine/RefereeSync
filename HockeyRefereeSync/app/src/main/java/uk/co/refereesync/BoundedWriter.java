package uk.co.refereesync;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** FIFO is intentional: lock grants and revisioned deltas must not overtake
 * each other. Saturation is a link failure, never a silently lost edit. */
public final class BoundedWriter {
    private final ThreadPoolExecutor executor;
    private final AtomicLong highWater=new AtomicLong(),maxAgeMs=new AtomicLong();
    public BoundedWriter(int capacity){
        executor=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<Runnable>(capacity),r->{Thread t=new Thread(r,"link-writer");t.setDaemon(true);return t;},
            new ThreadPoolExecutor.AbortPolicy());
    }
    private final java.util.HashMap<String,Latest> replaceable=new java.util.HashMap<>();
    private final class Latest implements Runnable {
        final String key;Runnable action;
        Latest(String k,Runnable r){key=k;action=r;}
        public void run(){
            Runnable r;synchronized(BoundedWriter.this){replaceable.remove(key);r=action;}r.run();
        }
    }
    /** Only use for messages that are safe to skip (currently clock samples). */
    public synchronized boolean offerLatest(String key,Runnable r){
        Latest old=replaceable.get(key);
        if(old!=null){old.action=r;return true;}
        Latest item=new Latest(key,r);replaceable.put(key,item);
        if(offer(item))return true;
        replaceable.remove(key);return false;
    }
    public boolean offer(Runnable r){
        final long start=System.nanoTime();
        try{executor.execute(()->{
            long age=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            maxAgeMs.accumulateAndGet(age,Math::max);r.run();
        });highWater.accumulateAndGet(executor.getQueue().size(),Math::max);return true;}
        catch(RejectedExecutionException ex){return false;}
    }
    public int depth(){return executor.getQueue().size();}
    public long highWater(){return highWater.get();}
    public long maxAgeMs(){return maxAgeMs.get();}
    public synchronized void clear(){executor.getQueue().clear();replaceable.clear();}
    public void close(){executor.shutdownNow();}
}
