package uk.co.refereesync;

/** Typed, bounded metadata stored in the existing event target field.
 * REMOVE targets remain event IDs and are never interpreted as player details. */
public final class IncidentDetails {
    private IncidentDetails(){}
    private static final String[] REASONS={"Not specified","Foul","Dissent","Repeated offences","Dangerous play","Deliberate offence","Other"};
    public static int reasonCount(){return REASONS.length;}
    public static String reasonLabel(int code){
        if(code<0||code>=REASONS.length)throw new IllegalArgumentException("Invalid card reason");
        return REASONS[code];
    }
    public static String[] reasonLabels(){return REASONS.clone();}
    public static int reason(String target){
        if(target==null||target.isEmpty())return 0;
        String[] f=target.split(":",-1);
        if(f[0].equals("p")&&f.length==5&&f[3].equals("r")){
            int n=Integer.parseInt(f[4]);reasonLabel(n);return n;
        }
        return 0;
    }
    public static String player(String number,long duration,int reason){
        reasonLabel(reason);String base=player(number,duration);
        return reason==0?base:base+":r:"+reason;
    }

    private static String player(String s){
        if(s==null||!s.matches("[0-9]{1,3}"))throw new IllegalArgumentException("Enter a player number (0–999)");
        return Integer.toString(Integer.parseInt(s));
    }
    public static String player(String number,long penaltyMs){
        if(penaltyMs<0||penaltyMs>86400000L)throw new IllegalArgumentException("Invalid penalty duration");
        return "p:"+(number==null||number.isEmpty()?"":player(number))+":"+penaltyMs;
    }
    public static String substitution(String off,String on){
        String a=player(off),b=player(on);
        if(a.equals(b))throw new IllegalArgumentException("Enter different off/on player numbers");
        return "s:"+a+":"+b;
    }
    public static String annotation(String eventId,String number,long duration){
        return annotation(eventId,number,duration,0);
    }
    public static String annotation(String eventId,String number,long duration,int reason){
        try{
            String canonical=java.util.UUID.fromString(eventId).toString();
            if(!canonical.equals(eventId))throw new IllegalArgumentException("Invalid event ID");
            String p=number==null||number.isEmpty()?"":player(number);player(p,duration);reasonLabel(reason);
            return "a:"+canonical+":"+p+":"+duration+(reason==0?"":":r:"+reason);
        }catch(RuntimeException e){throw new IllegalArgumentException("Invalid scorer details",e);}
    }
    public static String annotationId(String target){
        String[] f=target.split(":",-1);
        if((f.length!=4&&f.length!=6)||!f[0].equals("a")||(f.length==6&&!f[4].equals("r")))
            throw new IllegalArgumentException("Invalid annotation");
        String canonical=annotation(f[1],f[2],Long.parseLong(f[3]),f.length==6?Integer.parseInt(f[5]):0);
        if(!canonical.equals(target))throw new IllegalArgumentException("Invalid annotation");
        return f[1];
    }
    public static String annotatedPlayer(String target){
        annotationId(target);String[] f=target.split(":",-1);
        return player(f[2],Long.parseLong(f[3]),f.length==6?Integer.parseInt(f[5]):0);
    }
    public static void validate(String kind,String target){
        if(target.isEmpty())return; // Quick-entry incidents have no player details.
        String[] f=target.split(":",-1);
        if(kind.equals("SUB")){
            if(f.length!=3||!f[0].equals("s")||!player(f[1]).equals(f[1])||
                !player(f[2]).equals(f[2])||f[1].equals(f[2]))
                throw new IllegalArgumentException("Enter different off/on player numbers");
        }else {
            if((f.length!=3&&f.length!=5)||!f[0].equals("p")||
               (f.length==5&&(!f[3].equals("r")||kind.equals("GOAL")||reason(target)==0)))
                throw new IllegalArgumentException("Invalid player details");
            if(!f[1].isEmpty()&&!player(f[1]).equals(f[1]))throw new IllegalArgumentException("Noncanonical player number");
            long ms=Long.parseLong(f[2]);
            if(ms<0||ms>86400000L||kind.equals("GOAL")&&ms!=0)throw new IllegalArgumentException("Invalid penalty duration");
        }
    }
    public static String display(String kind,String target){
        if(target.isEmpty())return "";
        String[] f=target.split(":",-1);
        return kind.equals("SUB")?" · #"+f[1]+" off, #"+f[2]+" on":f[1].isEmpty()?"":" · #"+f[1];
    }
    public static boolean hasPlayer(String target){
        if(target==null||target.isEmpty())return false;
        String[] f=target.split(":",-1);return f.length>=3&&f[0].equals("p")&&!f[1].isEmpty();
    }
    public static long penaltyMs(String target){
        if(target.isEmpty())return 0;
        String[] f=target.split(":",-1);return f[0].equals("p")?Long.parseLong(f[2]):0;
    }
}
