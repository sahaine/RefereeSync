package uk.co.refereesync;

import java.util.*;

/** Deterministic route selection. A failed route is temporarily cooled down,
 * never treated as proof that another peer is the same match. */
final class TransportPolicy {
    enum Route { LOCAL, RADIO, INTERNET }
    enum RadioAction { LISTEN, SEARCH, CACHE, NONE }
    // Retry the optional cloud route without flooding the network.
    static long relayRetryDelay(int attempt){
        return Math.min(30000L,5000L<<Math.min(Math.max(0,attempt),3));
    }
    static RadioAction radioRestored(boolean host,boolean linked,boolean local){
        if(host)return RadioAction.LISTEN;
        if(!linked)return RadioAction.SEARCH;
        return local?RadioAction.CACHE:RadioAction.NONE;
    }
    static void clearRadioFailures(Map<String,Long> failures){
        failures.keySet().removeIf(k->k.startsWith("B:"));
    }
    static final class Option {
        final String key;final Route route;final long failedAt;
        Option(String key,Route route,long failedAt){this.key=key;this.route=route;this.failedAt=failedAt;}
    }
    static List<Option> rank(Collection<Option> options,long now){
        ArrayList<Option> out=new ArrayList<>();
        for(Option o:options)if(o.failedAt<0||now-o.failedAt>=1500)out.add(o);
        out.sort(Comparator.comparing((Option o)->o.route).thenComparing(o->o.key));
        return out;
    }
}
