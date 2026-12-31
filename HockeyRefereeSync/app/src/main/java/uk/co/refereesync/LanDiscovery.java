package uk.co.refereesync;

import android.content.Context;
import android.net.nsd.*;
import java.net.*;
import java.util.*;

/** DNS-SD discovery only. All advertised fields are untrusted; TLS and
 * operator comparison authenticate the eventual connection. */
final class LanDiscovery {
    static final String TYPE="_refereesync._tcp.";
    static final class Peer {
        final String name,ip,pin;
        Peer(String n,String i,String p){name=n;ip=i;pin=p;}
    }
    interface Changed { void changed(); }
    private final NsdManager nsd;
    private final Changed changed;
    private final Map<String,Peer> peers=new TreeMap<>();
    private NsdManager.DiscoveryListener discovery;
    private NsdManager.RegistrationListener registration;
    private int generation;
    LanDiscovery(Context c,Changed l){nsd=(NsdManager)c.getSystemService(Context.NSD_SERVICE);changed=l;}
    synchronized List<Peer> peers(){return new ArrayList<>(peers.values());}
    synchronized void stop(){
        generation++;
        if(nsd!=null){
            if(discovery!=null)try{nsd.stopServiceDiscovery(discovery);}catch(RuntimeException ignored){}
            if(registration!=null)try{nsd.unregisterService(registration);}catch(RuntimeException ignored){}
        }
        discovery=null;registration=null;peers.clear();changed.changed();
    }
    synchronized void advertise(String pin,int port){
        stop();if(nsd==null)return;
        int g=generation;
        NsdServiceInfo info=new NsdServiceInfo();info.setServiceType(TYPE);
        info.setServiceName("RefereeSync "+pin.substring(0,4));
        info.setPort(port);info.setAttribute("v","1");info.setAttribute("pin",pin);
        registration=new NsdManager.RegistrationListener(){
            public void onServiceRegistered(NsdServiceInfo i){}
            public void onRegistrationFailed(NsdServiceInfo i,int e){DiagLog.w("DISCOVERY","registration failed "+e);}
            public void onServiceUnregistered(NsdServiceInfo i){}
            public void onUnregistrationFailed(NsdServiceInfo i,int e){}
        };
        try{nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,registration);}
        catch(RuntimeException e){DiagLog.w("DISCOVERY","registration unavailable");}
    }
    synchronized void search(){search(38942);}
    synchronized void search(int port){
        stop();if(nsd==null)return;
        final int g=generation;
        discovery=new NsdManager.DiscoveryListener(){
            public void onDiscoveryStarted(String t){}
            public void onDiscoveryStopped(String t){}
            public void onStartDiscoveryFailed(String t,int e){DiagLog.w("DISCOVERY","search failed "+e);}
            public void onStopDiscoveryFailed(String t,int e){}
            public void onServiceLost(NsdServiceInfo i){
                synchronized(LanDiscovery.this){if(g!=generation)return;peers.remove(i.getServiceName());}
                changed.changed();
            }
            public void onServiceFound(NsdServiceInfo i){
                synchronized(LanDiscovery.this){if(g!=generation)return;}
                try{nsd.resolveService(i,new NsdManager.ResolveListener(){
                    public void onResolveFailed(NsdServiceInfo x,int e){DiagLog.w("DISCOVERY","resolve failed "+e);}
                    public void onServiceResolved(NsdServiceInfo x){
                        byte[] ver=x.getAttributes().get("v"),p=x.getAttributes().get("pin");
                        if(ver==null||p==null||x.getPort()!=port||!(x.getHost() instanceof Inet4Address))return;
                        String pin=new String(p,java.nio.charset.StandardCharsets.US_ASCII);
                        if(!new String(ver,java.nio.charset.StandardCharsets.US_ASCII).equals("1")||!pin.matches("[A-Fa-f0-9]{32}"))return;
                        synchronized(LanDiscovery.this){
                            if(g!=generation)return;
                            peers.put(x.getServiceName(),new Peer(x.getServiceName(),x.getHost().getHostAddress(),pin));
                        }
                        changed.changed();
                    }
                });}catch(RuntimeException e){DiagLog.w("DISCOVERY","resolve unavailable");}
            }
        };
        try{nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,discovery);}
        catch(RuntimeException e){DiagLog.w("DISCOVERY","search unavailable");}
    }
}
