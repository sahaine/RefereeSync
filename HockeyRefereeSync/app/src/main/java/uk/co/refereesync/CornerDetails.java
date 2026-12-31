package uk.co.refereesync;

/** Separate wall-time preparation clock: match time may be paused. */
public final class CornerDetails {
    public static final long DEFAULT_MS=40000;
    private CornerDetails(){}
    public static String start(long wallMs,boolean reaward){
        if(wallMs<1||wallMs>253402300799999L)throw new IllegalArgumentException("Invalid corner time");
        return "c:"+wallMs+":"+(reaward?0:DEFAULT_MS);
    }
    public static long started(String s){
        String[] f=s.split(":",-1);
        if(f.length!=3||!f[0].equals("c"))throw new IllegalArgumentException("Invalid corner details");
        long t=Long.parseLong(f[1]),duration=Long.parseLong(f[2]);
        if(t<1||t>253402300799999L||(duration!=0&&duration!=DEFAULT_MS)||
           !s.equals(start(t,duration==0)))throw new IllegalArgumentException("Invalid corner details");
        return t;
    }
    public static long duration(String s){if(s.isEmpty())return 0;started(s);return Long.parseLong(s.split(":")[2]);}
    public static long remaining(String s,long wallMs){
        if(s.isEmpty())return 0;
        long duration=duration(s),elapsed=Math.max(0,wallMs-started(s));
        return Math.max(0,duration-elapsed);
    }
}
