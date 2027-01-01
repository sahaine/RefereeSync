package uk.co.refereesync;

import java.util.*;
import java.text.SimpleDateFormat;

/** One chronological, human-readable timeline for the screen and share sheet. */
public final class MatchLogExport {
    private MatchLogExport(){}
    public static String time(long ms){
        long seconds=Math.max(0,ms)/1000;
        return String.format(Locale.UK,"%02d:%02d",seconds/60,seconds%60);
    }
    public static String clockTime(long wall){
        return wall==0?"—":new SimpleDateFormat("HH:mm:ss",Locale.UK).format(new Date(wall));
    }
    private static String team(String team){return team.equals("A")?"Home":"Away";}
    /** Classify against the recorded match clock, not device wall clocks. The
     * 30-second window starts when the corner is marked taken. A goal, a new
     * corner or a period change closes the previous window. */
    public static String goalType(MatchState m,MatchState.Edit goal){
        if(!goal.kind.equals("GOAL"))throw new IllegalArgumentException("Not a goal");
        Map<String,MatchState.Edit> prior=new HashMap<>();
        Set<String> removed=new HashSet<>();
        int index=0;
        for(;index<m.log.size();index++){
            MatchState.Edit e=m.log.get(index);
            if(e.id.equals(goal.id))break;
            if(e.kind.equals("REMOVE"))removed.add(e.target);
            else prior.put(e.id,e);
        }
        for(int i=index-1;i>=0;i--){
            MatchState.Edit e=m.log.get(i);
            if(removed.contains(e.id))continue;
            if(e.kind.equals("GOAL")||e.kind.equals("PERIOD")||e.kind.equals("SHORT_CORNER"))break;
            if(e.kind.equals("CORNER_END")){
                MatchState.Edit award=prior.get(e.target);
                long elapsed=goal.at-e.at;
                if(award!=null&&award.kind.equals("SHORT_CORNER")&&!removed.contains(award.id)&&
                   award.team.equals(goal.team)&&elapsed>=0&&elapsed<=30000)return "Short goal";
                return "Field goal";
            }
        }
        return "Field goal";
    }
    private static String details(MatchState m,MatchState.Edit e){
        if(e.kind.equals("ADJUST"))return (e.target.startsWith("+")?"Time added · ":"Time removed · ")+Math.abs(MatchState.adjustmentMs(e.target)/1000)+"s";
        if(e.kind.equals("SHORT_CORNER"))
            return team(e.team)+" Short "+(!e.target.isEmpty()&&CornerDetails.duration(e.target)==0?"re-awarded":"awarded");
        String text=team(e.team)+" "+(e.kind.equals("GOAL")?goalType(m,e):e.kind);
        if(!e.target.isEmpty()){
            text+=IncidentDetails.display(e.kind,e.target);
            long duration=IncidentDetails.penaltyMs(e.target);
            if(duration>0)text+=" · "+time(duration);
            int reason=IncidentDetails.reason(e.target);
            if(reason>0)text+=" · "+IncidentDetails.reasonLabel(reason);
        }
        return text;
    }
    public static final class Entry {
        public final long wall,match,periodTime;
        public final int period;
        public final String action;
        Entry(long wall,long match,int period,long periodTime,String action){
            this.wall=wall;this.match=match;this.period=period;this.periodTime=periodTime;this.action=action;
        }
        public String line(){
            return clockTime(wall)+" | "+time(match)+" | "+action;
        }
    }
    private static Entry entry(MatchState m,long wall,long at,String action){
        int period=1;
        for(MatchState.Edit e:m.log)if(e.kind.equals("PERIOD")){
            boolean before=wall>0&&e.wallAt>0?e.wallAt<=wall:e.at<at;
            if(before)period=Math.max(period,Integer.parseInt(e.target));
        }
        long periodMs=(long)m.format()[1]*60000L;
        return new Entry(wall,at,period,Math.max(0,Math.min(periodMs,at-(period-1)*periodMs)),action);
    }
    public static List<Entry> timeline(MatchState m){
        ArrayList<Entry> entries=new ArrayList<>();
        for(int i=0;i<m.clockEvents.size();i++){
            MatchState.ClockEvent e=m.clockEvents.get(i);
            String action=e.running?(i==0&&m.clockEventsDropped==0?"Clock started":"Clock resumed"):"Clock paused";
            if(e.running&&e.pausedMs>=0)action+=" · paused for "+time(e.pausedMs);
            entries.add(entry(m,e.wallAt,e.at,action));
        }
        // Player annotations enrich the original event in the display. The
        // underlying immutable journal still retains the annotation for audit.
        Map<String,String> annotations=new HashMap<>();
        for(MatchState.Edit e:m.log)if(e.kind.equals("ANNOTATE"))
            annotations.put(IncidentDetails.annotationId(e.target),IncidentDetails.annotatedPlayer(e.target));
        Map<String,MatchState.Edit> known=new HashMap<>();
        for(MatchState.Edit e:m.log){
            if(e.kind.equals("ANNOTATE"))continue;
            String action;
            if(e.kind.equals("ADJUST"))action=details(m,e);
            else if(e.kind.equals("FORMAT"))action="Format "+e.target;
            else if(e.kind.equals("PERIOD"))action="Period "+e.target+" started";
            else if(e.kind.equals("REMOVE")){
                MatchState.Edit original=known.get(e.target);
                action="Removed "+(original==null?"event":details(m,original));
            }else if(e.kind.equals("CORNER_END")){
                action=team(e.team)+" Short taken";
            }else {
                MatchState.Edit display=annotations.containsKey(e.id)?
                    new MatchState.Edit(e.id,e.kind,e.team,annotations.get(e.id),e.at,e.wallAt):e;
                known.put(e.id,display);action=details(m,display);
            }
            entries.add(entry(m,e.wallAt,e.at,action));
        }
        // Match time never advances during a pause; wall time breaks ties. Legacy
        // records without wall timestamps retain their stable insertion order.
        entries.sort(Comparator.comparingLong((Entry e)->e.wall).thenComparingLong(e->e.match)
            .thenComparingInt(e->e.action.startsWith("Clock paused")?2:e.action.startsWith("Clock ")?0:1));
        Collections.reverse(entries); // Newest first in both the screen and shared log.
        return entries;
    }
    /** Escape all dynamic content, including labels supplied by a peer. */
    private static String escape(String s){
        if(s==null)return "";
        return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("\"","&quot;").replace("'","&#39;");
    }
    /** Standalone, offline-readable report using the same timeline as the screen. */
    public static String html(MatchState m,String sync,int pending){
        StringBuilder b=new StringBuilder(4096);
        b.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
         .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
         .append("<title>RefereeSync match log</title><style>")
         .append("body{margin:0;background:#f1f4f6;color:#14232f;font:16px/1.5 system-ui,sans-serif}")
         .append("main{max-width:860px;margin:24px auto;padding:20px;background:white;border-radius:14px}")
         .append("h1,h2{line-height:1.2}h1{margin:0;color:#1764ba}h2{font-size:1.2rem}")
         .append(".score{font-size:2.4rem;font-weight:700;color:#1764ba;margin:8px 0}")
         .append(".meta{color:#465c6c}table{border-collapse:collapse;width:100%;text-align:left}")
         .append("th,td{padding:9px 8px;border-bottom:1px solid #dce4e9;vertical-align:top}")
         .append("th{background:#edf3f8}td:first-child,td:nth-child(2){white-space:nowrap;font-variant-numeric:tabular-nums}")
         .append("@media print{body{background:white}main{margin:0;padding:0}tr{break-inside:avoid}}")
         .append("</style></head><body><main><h1>RefereeSync match log</h1>")
         .append("<div class=\"score\">Home ").append(m.score("A")).append(" : ").append(m.score("B")).append(" Away</div>")
         .append("<p class=\"meta\">Match time: ").append(escape(time(m.elapsed())))
         .append(" · Period ").append(m.period()).append(" / ").append(m.format()[0])
         .append(" · ").append(m.format()[1]).append(" min<br>Shared at (local): ")
         .append(escape(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z",Locale.UK).format(new Date())))
         .append("<br>Sync: ").append(escape(sync)).append(" · Pending changes: ").append(pending).append("</p>")
         .append("<h2>Match timeline</h2>");
        if(m.clockEventsDropped>0)b.append("<p>Older clock entries omitted: ").append(m.clockEventsDropped).append("</p>");
        List<Entry> entries=timeline(m);
        if(entries.isEmpty())b.append("<p>No events recorded.</p>");
        else {
            b.append("<table><thead><tr><th scope=\"col\">Clock Time</th><th scope=\"col\">Match Time</th><th scope=\"col\">Action</th></tr></thead><tbody>");
            for(Entry e:entries)b.append("<tr><td>").append(escape(clockTime(e.wall)))
                .append("</td><td>").append(escape(time(e.match))).append("</td><td>")
                .append(escape(e.action)).append("</td></tr>");
            b.append("</tbody></table>");
        }
        return b.append("</main></body></html>").toString();
    }
    public static String text(MatchState m,String sync,int pending){
        StringBuilder b=new StringBuilder("RefereeSync match log\n");
        b.append("Score: Home ").append(m.score("A")).append(" : ").append(m.score("B")).append(" Away\n");
        b.append("Time: ").append(time(m.elapsed())).append(" · Period ").append(m.period())
            .append(" / ").append(m.format()[0]).append(" (").append(m.format()[1]).append(" min)\n");
        b.append("Shared at (local): ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z",Locale.UK).format(new Date())).append("\n");
        b.append("Sync: ").append(sync).append("; pending changes: ").append(pending).append("\n");
        b.append("\nClock Time | Match Time | Action\n");
        if(m.clockEventsDropped>0)b.append("Older clock entries omitted: ").append(m.clockEventsDropped).append("\n");
        List<Entry> entries=timeline(m);
        if(entries.isEmpty())b.append("No events recorded\n");
        for(Entry e:entries)b.append(e.line()).append("\n");
        return b.toString();
    }
}
