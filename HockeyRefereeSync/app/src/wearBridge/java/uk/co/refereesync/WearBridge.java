package uk.co.refereesync;

import android.content.Context;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

/** Debug companion bridge. Data items persist across temporary disconnection. */
public final class WearBridge {
    private WearBridge(){}
    public static void publish(Context context,byte[] frame){
        PutDataRequest request=PutDataRequest.create("/refsync/v1/match").setData(frame).setUrgent();
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener(e->DiagLog.w("WEAR","Data Layer unavailable"));
    }
}
