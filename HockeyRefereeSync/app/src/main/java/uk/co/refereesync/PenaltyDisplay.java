package uk.co.refereesync;

/** Penalties run on played time, independent of corrections to the match clock.
 * Completed entries stay visible for two wall-clock minutes. */
public final class PenaltyDisplay {
    public static final long COMPLETED_VISIBLE_MS=120000;
    private PenaltyDisplay(){}
    public static long remaining(long eventAt,long duration,long elapsed){
        if(duration<=0)return 0;
        return Math.max(0,duration-Math.max(0,elapsed-eventAt));
    }
    /** Undo clock corrections for timer calculations. Positive ADJUST adds time
     * to the displayed clock by subtracting it from elapsed match time. */
    public static long timerElapsed(MatchState state){
        long offset=0;
        for(MatchState.Edit e:state.log)
            if(e.kind.equals("ADJUST"))offset+=MatchState.adjustmentMs(e.target);
        return state.elapsed()+offset;
    }
    public static long timerAt(MatchState state,MatchState.Edit event){
        long offset=0;
        for(MatchState.Edit e:state.log){
            if(e.id.equals(event.id))return event.at+offset;
            if(e.kind.equals("ADJUST"))offset+=MatchState.adjustmentMs(e.target);
        }
        // Legacy/external events not present in the retained log.
        return event.at;
    }
    private static final class Point {
        final long wall,at,adjust;final Boolean running;
        Point(long wall,long at,long adjust,Boolean running){
            this.wall=wall;this.at=at;this.adjust=adjust;this.running=running;
        }
    }
    /** Wall timestamp when played time first crossed the timer threshold. */
    public static long finishedWall(MatchState state,long end){
        java.util.ArrayList<Point> points=new java.util.ArrayList<>();
        for(MatchState.ClockEvent e:state.clockEvents)if(e.wallAt>0)
            points.add(new Point(e.wallAt,e.at,0,e.running));
        for(MatchState.Edit e:state.log)if(e.kind.equals("ADJUST")&&e.wallAt>0)
            points.add(new Point(e.wallAt,e.at,MatchState.adjustmentMs(e.target),null));
        points.sort(java.util.Comparator.comparingLong(p->p.wall));
        long offset=0,lastWall=0,lastAt=0;boolean running=false;
        for(Point p:points){
            long at=p.at+offset;
            if(running&&lastAt<=end&&at>=end)return lastWall+end-lastAt;
            offset+=p.adjust;
            lastWall=p.wall;lastAt=at;
            if(p.running!=null)running=p.running;
        }
        return running&&lastAt<=end?lastWall+end-lastAt:0;
    }
    /** Positive while counting down; negative wall-time overrun after expiry. */
    public static long signedRemaining(MatchState state,MatchState.Edit event,long duration,long wallNow){
        long start=timerAt(state,event),elapsed=timerElapsed(state);
        long left=remaining(start,duration,elapsed);
        if(left>0)return left;
        long finished=finishedWall(state,start+duration);
        return finished>0?-Math.max(0,wallNow-finished):-Math.max(0,elapsed-start-duration);
    }
    public static boolean visible(MatchState state,MatchState.Edit event,long duration,long wallNow){
        if(duration<=0)return false;
        long end=timerAt(state,event)+duration,elapsed=timerElapsed(state);
        if(elapsed<end)return true;
        long finished=finishedWall(state,end);
        if(finished>0)return wallNow<finished||wallNow-finished<COMPLETED_VISIBLE_MS;
        return elapsed-end<COMPLETED_VISIBLE_MS;
    }
}
