package uk.co.refereesync;

/** Penalties count down on the match clock. Completed entries stay on screen
 * for two real minutes, even if play is paused. No match log data is removed. */
public final class PenaltyDisplay {
    public static final long COMPLETED_VISIBLE_MS=120000;
    private PenaltyDisplay(){}
    public static long remaining(long eventAt,long duration,long elapsed){
        if(duration<=0)return 0;
        return Math.max(0,duration-Math.max(0,elapsed-eventAt));
    }
    /** Wall time at which a match-clock threshold was first reached, or 0
     * if the retained history cannot establish it. */
    public static long finishedWall(MatchState state,long end){
        for(int i=0;i<state.clockEvents.size();i++){
            MatchState.ClockEvent start=state.clockEvents.get(i);
            MatchState.ClockEvent next=i+1<state.clockEvents.size()?state.clockEvents.get(i+1):null;
            if(start.running&&start.at<=end&&(next==null||next.at>=end)&&start.wallAt>0)
                return start.wallAt+(end-start.at);
        }
        return 0;
    }
    public static boolean visible(MatchState state,MatchState.Edit event,long duration,long wallNow){
        if(duration<=0)return false;
        long elapsed=state.elapsed(),end=event.at+duration;
        if(elapsed<end)return true;
        long finished=finishedWall(state,end);
        if(finished>0)return wallNow<finished||wallNow-finished<COMPLETED_VISIBLE_MS;
        // Older/pruned logs lack a wall timestamp. Use match time rather
        // than inventing a completion timestamp.
        return elapsed-end<COMPLETED_VISIBLE_MS;
    }
}
