package uk.co.refereesync;
import java.util.UUID;
public final class MatchAlertsTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        MatchState m=new MatchState(()->0L);MatchAlerts alerts=new MatchAlerts();
        check(alerts.update(m).isEmpty());
        MatchState.Edit goal=new MatchState.Edit(UUID.randomUUID().toString(),"GOAL","A","",1000);
        m.apply(goal);check(alerts.update(m).equals("Home goal"));
        check(alerts.update(m).isEmpty());
        MatchAlerts restored=new MatchAlerts();check(restored.update(m).isEmpty());
        m.apply(new MatchState.Edit(UUID.randomUUID().toString(),"REMOVE","A",goal.id,1000));
        check(alerts.update(m).equals("Event undone"));
        m.recordClock(1,1000,false);check(alerts.update(m).equals("Timer paused"));
        check(alerts.update(m).isEmpty());
        check(MatchAlerts.describe("YELLOW","B").equals("Away yellow card"));
        check(MatchAlerts.describe("ANNOTATE","A").isEmpty());
        System.out.println("PASS match action notification cursor and privacy");
    }
}
