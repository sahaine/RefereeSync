package uk.co.refereesync;

/** Detects a running period crossing 2:00, once per match/period. */
public final class PeriodAlert {
    public static final long THRESHOLD_MS=120000;
    private String key="",fired;
    private long previous=-1;
    private boolean wasRunning;
    public PeriodAlert(String lastFired){fired=lastFired==null?"":lastFired;}
    public boolean observe(String match,int period,long remaining,boolean running){
        if(match==null||match.isEmpty()||period<1||remaining<0){
            key="";previous=-1;wasRunning=false;return false;
        }
        String next=match+":"+period;
        if(!next.equals(key)){
            key=next;previous=remaining;wasRunning=running;return false;
        }
        boolean trigger=!key.equals(fired)&&previous>THRESHOLD_MS&&remaining<=THRESHOLD_MS&&
            (running||wasRunning);
        previous=remaining;wasRunning=running;
        if(trigger)fired=key;
        return trigger;
    }
    public String lastFired(){return fired;}
}
