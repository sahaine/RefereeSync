package uk.co.refereesync;

import android.content.*;
import android.os.IBinder;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.google.android.gms.wearable.Wearable;

public final class WearRequestService extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event){
        String path=event.getPath();
        boolean refresh="/refsync/v1/request".equals(path)&&event.getData().length==0;
        boolean card="/refsync/v1/card".equals(path);
        if(!refresh&&!card)return;
        byte[] bytes=event.getData();String node=event.getSourceNodeId();
        WearCommand command=null;
        if(card)try{command=WearCommand.decode(bytes);}catch(RuntimeException e){return;}
        final WearCommand parsed=command;
        Context app=getApplicationContext();
        ServiceConnection connection=new ServiceConnection(){
            public void onServiceConnected(ComponentName name,IBinder binder){
                try{
                    MatchService service=((MatchService.LocalBinder)binder).service();
                    if(refresh)service.refreshWear();
                    else service.submitWearCard(bytes,status->Wearable.getMessageClient(app)
                        .sendMessage(node,"/refsync/v1/card-ack",WearCommand.ack(parsed.id,status)));
                }finally{app.unbindService(this);}
            }
            public void onServiceDisconnected(ComponentName name){}
        };
        app.bindService(new Intent(app,MatchService.class),connection,Context.BIND_AUTO_CREATE);
    }
}
