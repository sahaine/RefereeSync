package uk.co.refereesync;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One outstanding operator decision. Disconnect/cancel always rejects. */
final class PairingGate {
    private String code="";
    private CountDownLatch latch;
    private boolean accepted;
    synchronized String code(){return code;}
    boolean await(String value,Runnable changed)throws IOException{
        CountDownLatch current=new CountDownLatch(1);
        synchronized(this){
            if(latch!=null)throw new IOException("Pairing already pending");
            code=value;latch=current;accepted=false;
        }
        changed.run();
        try{
            boolean done=current.await(60,TimeUnit.SECONDS);
            synchronized(this){return done&&latch==current&&accepted;}
        }catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
        finally{synchronized(this){if(latch==current){latch=null;code="";}}changed.run();}
    }
    synchronized void decide(boolean yes){
        if(latch!=null&&latch.getCount()>0){accepted=yes;latch.countDown();}
    }
}
