package uk.co.refereesync;

import java.util.*;

/** Human-readable match report. Never includes pairing tokens, addresses or IDs. */
public final class MatchLogExport {
    private MatchLogExport(){}
    private static String time(long ms){
        long seconds=Math.max(0,ms)/1000;
        return String.format(Locale.UK,"%02d:%02d",seconds/60,seconds%60);
    }
    private static String team(String team){return team.equals("A")?"Home":"Away";}
    private static String details(MatchState.Edit e){
        String text=team(e.team)+" "+(e.kind.equals("SHORT_CORNER")?"Short corner":e.kind);
        if(!e.target.isEmpty()){
            text+=IncidentDetails.display(e.kind,e.target);
            long duration=IncidentDetails.penaltyMs(e.target);
            if(duration>0)text+=" · penalty "+time(duration);
        }
        return text;
    }
    public static String text(MatchState m,String sync,int pending){
        StringBuilder b=new StringBuilder("RefereeSync match log\n");
        b.append("Score: Home ").append(m.score("A")).append(" : ").append(m.score("B")).append(" Away\n");
        b.append("Time: ").append(time(m.elapsed())).append(" · Period ").append(m.period())
            .append(" / ").append(m.format()[0]).append(" (").append(m.format()[1]).append(" min)\n");
        b.append("Shared at (local): ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z",Locale.UK).format(new Date())).append("\n");
        b.append("Sync: ").append(sync).append("; pending changes: ").append(pending).append("\n");
        b.append("\nClock history\n");
        if(m.clockEventsDropped>0)b.append("Older clock entries omitted: ").append(m.clockEventsDropped).append("\n");
        if(m.clockEvents.isEmpty())b.append("No clock changes recorded\n");
        for(int i=0;i<m.clockEvents.size();i++){
            MatchState.ClockEvent e=m.clockEvents.get(i);
            b.append(time(e.at)).append(" · ").append(e.running?(i==0&&m.clockEventsDropped==0?"Clock started":"Clock resumed"):"Clock paused");
            if(e.running&&e.pausedMs>=0)b.append(" · paused for ").append(time(e.pausedMs));
            b.append("\n");
        }
        b.append("\nMatch events (recorded order)\n");
        Map<String,MatchState.Edit> known=new HashMap<>();
        if(m.log.isEmpty())b.append("No events recorded\n");
        for(MatchState.Edit e:m.log){
            b.append(time(e.at)).append(" · ");
            if(e.kind.equals("FORMAT"))b.append("Format ").append(e.target);
            else if(e.kind.equals("PERIOD"))b.append("Period ").append(e.target).append(" started");
            else if(e.kind.equals("REMOVE")){
                MatchState.Edit original=known.get(e.target);
                b.append("Removed ").append(original==null?"incident":details(original));
            }else if(e.kind.equals("ANNOTATE")){
                MatchState.Edit original=known.get(IncidentDetails.annotationId(e.target));
                b.append("Player details updated for ").append(original==null?"incident":team(original.team)+" "+original.kind);
                String target=IncidentDetails.annotatedPlayer(e.target);
                b.append(IncidentDetails.display(original==null?"GOAL":original.kind,target));
                long duration=IncidentDetails.penaltyMs(target);
                if(duration>0)b.append(" · penalty ").append(time(duration));
            }else{
                known.put(e.id,e);b.append(details(e));
            }
            b.append("\n");
        }
        return b.toString();
    }
}
