package uk.co.refereesync.integration;

import java.util.*;
import uk.co.refereesync.MatchState;

/** App-owned, immutable integration model. Not a Whistle wire format. */
public final class MatchSnapshot {
    public static final class Event {
        public final String id,kind,team,target;
        public final long elapsedMs;
        private Event(MatchState.Edit e){
            id=e.id;kind=e.kind;team=e.team;target=e.target;elapsedMs=e.at;
        }
    }
    public final String matchId,editOwner;
    public final long revision,epoch,elapsedMs;
    public final boolean clockRunning;
    public final List<Event> events;
    private MatchSnapshot(MatchState s){
        matchId=s.session;editOwner=s.owner;revision=s.revision;epoch=s.epoch;
        elapsedMs=s.elapsed();clockRunning=s.running;
        ArrayList<Event> copy=new ArrayList<>();
        for(MatchState.Edit e:s.log)copy.add(new Event(e));
        events=Collections.unmodifiableList(copy);
    }
    /** Call on the serial match engine thread, never on a mutable state from another thread. */
    public static MatchSnapshot copyOf(MatchState state){
        if(state==null)throw new IllegalArgumentException("Missing match");
        return new MatchSnapshot(state);
    }
}
