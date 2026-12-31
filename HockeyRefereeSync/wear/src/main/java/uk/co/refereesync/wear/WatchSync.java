package uk.co.refereesync.wear;

import android.app.job.*;
import android.content.*;
import android.os.SystemClock;
import com.google.android.gms.wearable.*;
import uk.co.refereesync.*;

/** Best-effort delivery backed by a durable, idempotent outbox. */
final class WatchSync {
    private static final int JOB=4117;
    private static long lastSend;
    static void schedule(Context context){
        Context c=context.getApplicationContext();
        if(WatchStore.queue(c).next()==null)return;
        JobScheduler js=(JobScheduler)c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if(js==null||js.getPendingJob(JOB)!=null)return;
        js.schedule(new JobInfo.Builder(JOB,new ComponentName(c,WatchJob.class))
            .setMinimumLatency(15000).setBackoffCriteria(15000,JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setPersisted(true).build());
    }
    static synchronized void flush(Context context,boolean force){
        Context c=context.getApplicationContext();long now=SystemClock.elapsedRealtime();
        if(!force&&now-lastSend<5000)return;
        WearOutbox.Entry e=WatchStore.queue(c).next();if(e==null)return;
        lastSend=now;WearCommand cmd=e.command;
        Wearable.getNodeClient(c).getConnectedNodes().addOnSuccessListener(nodes->{
            // Sending to a paired node is not confirmation. The phone must ACK.
            for(Node n:nodes)Wearable.getMessageClient(c)
                .sendMessage(n.getId(),"/refsync/v1/card",cmd.encode());
        });
        schedule(c);
    }
}
