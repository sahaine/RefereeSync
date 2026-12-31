package uk.co.refereesync;
import android.content.Context;
import java.util.*;
/** JVM transport test stub; Android NSD is exercised on device, not here. */
final class LanDiscovery {
 interface Changed { void changed(); }
 static final class Peer {}
 LanDiscovery(Context c,Changed changed){}
 void stop(){}
 void advertise(String pin,int port){}
 void search(){}
 List<Peer> peers(){return Collections.emptyList();}
}
