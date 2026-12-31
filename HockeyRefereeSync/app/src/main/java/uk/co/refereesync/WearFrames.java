package uk.co.refereesync;

import java.util.*;

final class WearFrames {
    static WearFrame copy(MatchState s,long wall){
        List<WearFrame.Penalty> penalties=new ArrayList<>();
        for(MatchState.Edit e:s.incidents().values()){
            int kind=e.kind.equals("GREEN")?1:e.kind.equals("YELLOW")?2:e.kind.equals("RED")?3:0;
            long duration=IncidentDetails.penaltyMs(e.target);
            if(kind==0||duration<=0||!PenaltyDisplay.visible(s,e,duration,wall))continue;
            long end=e.at+duration;
            long finished=s.elapsed()>=end?PenaltyDisplay.finishedWall(s,end):0;
            if(s.elapsed()>=end&&finished==0)finished=wall; // old history: conservative grace period
            penalties.add(new WearFrame.Penalty(e.team.equals("A")?0:1,kind,end,finished));
        }
        penalties.sort(Comparator.comparingLong(p->p.end));
        if(penalties.size()>WearFrame.MAX_PENALTIES)
            penalties=new ArrayList<>(penalties.subList(0,WearFrame.MAX_PENALTIES));
        Set<UUID> ids=new HashSet<>();
        for(MatchState.Edit e:s.log)try{ids.add(UUID.fromString(e.id));}catch(IllegalArgumentException ignored){}
        return new WearFrame(UUID.fromString(s.session),s.revision,s.elapsed(),s.periodEnd(),wall,s.running,
            s.score("A"),s.score("B"),s.period(),s.format()[0],penalties,ids);
    }
}
