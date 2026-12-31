package uk.co.refereesync.wear;

import android.content.*;
import android.util.Base64;
import uk.co.refereesync.*;

/** Private, durable watch cache and outbox. All writers serialize through here. */
final class WatchStore {
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("watch",Context.MODE_PRIVATE);}
    private static byte[] read(Context c,String key){
        String s=prefs(c).getString(key,"");return s.isEmpty()?null:Base64.decode(s,Base64.NO_WRAP);
    }
    private static String encode(byte[] b){return Base64.encodeToString(b,Base64.NO_WRAP);}
    static synchronized WearFrame frame(Context c){
        try{byte[] b=read(c,"frame");return b==null?null:WearFrame.decode(b);}
        catch(RuntimeException e){return null;}
    }
    static synchronized void frame(Context c,byte[] bytes){
        if(bytes==null)return;
        if(bytes.length==1&&bytes[0]==0){prefs(c).edit().remove("frame").commit();return;}
        try{
            WearFrame next=WearFrame.decode(bytes),old=frame(c);
            if(old!=null&&next.wall<old.wall)return;
            WearOutbox q=queue(c);q.reconcile(next);
            prefs(c).edit().putString("frame",encode(bytes)).putString("outbox",encode(q.encode())).commit();
        }catch(RuntimeException ignored){}
    }
    static synchronized WearOutbox queue(Context c){
        // Do not silently discard a damaged outbox.
        byte[] b=read(c,"outbox");return WearOutbox.decode(b);
    }
    static synchronized void save(Context c,WearOutbox q){
        if(!prefs(c).edit().putString("outbox",encode(q.encode())).commit())
            throw new IllegalStateException("Could not save watch outbox");
    }
    static synchronized void add(Context c,WearCommand cmd){
        WearOutbox q=queue(c);q.add(cmd);save(c,q);
    }
    static synchronized void ack(Context c,java.util.UUID id,int status){
        WearOutbox q=queue(c);q.acknowledge(id,status);q.reconcile(frame(c));save(c,q);
    }
    static synchronized void retry(Context c,java.util.UUID id){
        WearOutbox q=queue(c);q.retry(id);save(c,q);
    }
    static synchronized void discard(Context c,java.util.UUID id){
        WearOutbox q=queue(c);q.discard(id);save(c,q);
    }
    static TimerAlerts timerAlerts(Context c){
        return new TimerAlerts(prefs(c).getString("timerMatch",""),
            prefs(c).getStringSet("timerFired",java.util.Collections.emptySet()));
    }
    static void saveTimerAlerts(Context c,TimerAlerts alerts){
        prefs(c).edit().putString("timerMatch",alerts.match()).putStringSet("timerFired",alerts.fired()).apply();
    }
    static String periodAlert(Context c){return prefs(c).getString("periodAlert","");}
    static void periodAlert(Context c,String value){prefs(c).edit().putString("periodAlert",value).apply();}
    static SharedPreferences preferences(Context c){return prefs(c);}
}
