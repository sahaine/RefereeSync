package uk.co.refereesync.wear;

import com.google.android.gms.wearable.*;
import uk.co.refereesync.*;

public final class WatchAckService extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event){
        if(!"/refsync/v1/card-ack".equals(event.getPath()))return;
        try{
            byte[] b=event.getData();WatchStore.ack(this,WearCommand.ackId(b),WearCommand.ackStatus(b));
            WatchSync.flush(this,true);WatchSync.schedule(this);
            // Refresh the authoritative projection; ACK alone does not remove
            // the local overlay until the phone snapshot contains the ID.
            Wearable.getMessageClient(this).sendMessage(event.getSourceNodeId(),"/refsync/v1/request",new byte[0]);
        }catch(RuntimeException ignored){}
    }
}
