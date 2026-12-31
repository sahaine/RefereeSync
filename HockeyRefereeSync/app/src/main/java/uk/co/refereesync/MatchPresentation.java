package uk.co.refereesync;

/** Pure match-screen presentation rules, independent of Android views. */
public final class MatchPresentation {
    private MatchPresentation(){}
    public static String status(boolean connected,boolean ready,boolean recovery,String health){
        if(recovery)return "Recovery required";
        if(connected&&ready)return "Sync: "+health;
        if(connected)return "Syncing";
        return "Offline · changes may not be shared";
    }
    public static boolean showUndo(String actionId,boolean editable,long ageMs){
        return editable&&actionId!=null&&!actionId.isEmpty()&&ageMs>=0&&ageMs<5000;
    }
    public static boolean showSubs(boolean stored){return stored;}
    public static boolean showShortCorners(boolean stored){return stored;}
}
