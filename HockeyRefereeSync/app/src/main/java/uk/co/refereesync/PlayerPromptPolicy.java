package uk.co.refereesync;

/** Seconds: -1 disables prompts, 0 keeps them open, positive values auto-close. */
public final class PlayerPromptPolicy {
    public static final int DEFAULT=5;
    public static int validate(int seconds){
        if(seconds < -1 || seconds > 3600)throw new IllegalArgumentException("Enter -1 to 3600 seconds");
        return seconds;
    }
    public static boolean enabled(int seconds){return validate(seconds)!=-1;}
    public static long timeoutMs(int seconds){return validate(seconds)>0?seconds*1000L:0;}
    /** Cards always require a player; goals may be recorded anonymously. */
    public static boolean validPlayer(boolean card,String value){
        String n=value==null?"":value.trim();
        return n.isEmpty()?!card:n.matches("[0-9]{1,3}");
    }
    public static long defaultPenalty(String kind){
        return kind.equals("GREEN")?120000L:kind.equals("YELLOW")?300000L:0L;
    }
}
