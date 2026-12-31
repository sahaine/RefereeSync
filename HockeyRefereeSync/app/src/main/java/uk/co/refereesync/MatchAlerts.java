package uk.co.refereesync;

import java.util.*;

/** Transient notification cursor. Never replay a restored or newly joined log. */
final class MatchAlerts {
    private String match="";
    private final Set<String> seen=new HashSet<>();
    private long clockRevision=-1;
    static String describe(String kind,String team){
        String side=team.equals("A")?"Home":"Away";
        switch(kind){
            case "GOAL":return side+" goal";
            case "GREEN":return side+" green card";
            case "YELLOW":return side+" yellow card";
            case "RED":return side+" red card";
            case "SHORT_CORNER":return side+" short corner";
            case "CORNER_END":return side+" corner taken";
            case "SUB":return side+" substitution";
            case "REMOVE":return "Event undone";
            case "PERIOD":return "Next period";
            default:return "";
        }
    }
    String update(MatchState state){
        if(state==null){match="";seen.clear();clockRevision=-1;return "";}
        boolean baseline=!state.session.equals(match);
        if(baseline){match=state.session;seen.clear();clockRevision=-1;}
        String message="";
        for(MatchState.Edit e:state.log){
            if(seen.add(e.id)&&!baseline){
                String description=describe(e.kind,e.team);
                if(!description.isEmpty())message=description;
            }
        }
        for(MatchState.ClockEvent e:state.clockEvents){
            if(e.revision>clockRevision){
                if(!baseline)message=e.running?"Timer started / resumed":"Timer paused";
                clockRevision=e.revision;
            }
        }
        return message;
    }
}
