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
    private static final class Point {
        final long wall,before,after;final Boolean running;
        Point(long wall,long before,long after,Boolean running){
            this.wall=wall;this.before=before;this.after=after;this.running=running;
        }
    }
    public static long finishedWall(MatchState state,long end){
        java.util.ArrayList<Point> points=new java.util.ArrayList<>();
        for(MatchState.ClockEvent e:state.clockEvents)if(e.wallAt>0)
            points.add(new Point(e.wallAt,e.at,e.at,e.running));
        for(MatchState.Edit e:state.log)if(e.kind.equals("ADJUST")&&e.wallAt>0)
            points.add(new Point(e.wallAt,e.at,e.at+(e.target.equals("+10")?-10000:10000),null));
        points.sort(java.util.Comparator.comparingLong(p->p.wall));
        long lastWall=0,lastAt=0,finished=0;boolean running=false;
        for(Point p:points){
            if(running&&lastAt<=end&&p.before>=end)finished=lastWall+end-lastAt;
            if(p.after<end)finished=0;
            else if(p.before<end&&p.after>=end)finished=p.wall;
            lastWall=p.wall;lastAt=p.after;if(p.running!=null)running=p.running;
        }
        if(running&&lastAt<=end)finished=lastWall+end-lastAt;
        return finished;
    }
    /** Positive while counting down; negative real-time overrun after expiry. */
    public static long signedRemaining(MatchState state,MatchState.Edit event,long duration,long wallNow){
        long left=remaining(event.at,duration,state.elapsed());
        if(left>0)return left;
        long finished=finishedWall(state,event.at+duration);
        return finished>0?-Math.max(0,wallNow-finished):-Math.max(0,state.elapsed()-event.at-duration);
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
