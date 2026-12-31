package uk.co.refereesync;

/** Typed, bounded metadata stored in the existing event target field.
 * REMOVE targets remain event IDs and are never interpreted as player details. */
public final class IncidentDetails {
    private IncidentDetails(){}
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
        try{
            String canonical=java.util.UUID.fromString(eventId).toString();
            if(!canonical.equals(eventId))throw new IllegalArgumentException("Invalid event ID");
            String p=number==null||number.isEmpty()?"":player(number);player(p,duration);
            return "a:"+canonical+":"+p+":"+duration;
        }catch(RuntimeException e){throw new IllegalArgumentException("Invalid scorer details",e);}
    }
    public static String annotationId(String target){
        String[] f=target.split(":",-1);
        if(f.length!=4||!f[0].equals("a"))throw new IllegalArgumentException("Invalid annotation");
        String canonical=annotation(f[1],f[2],Long.parseLong(f[3]));
        if(!canonical.equals(target))throw new IllegalArgumentException("Invalid annotation");
        return f[1];
    }
    public static String annotatedPlayer(String target){
        annotationId(target);String[] f=target.split(":",-1);
        return player(f[2],Long.parseLong(f[3]));
    }
    public static void validate(String kind,String target){
        if(target.isEmpty())return; // Quick-entry incidents have no player details.
        String[] f=target.split(":",-1);
        if(kind.equals("SUB")){
            if(f.length!=3||!f[0].equals("s")||!player(f[1]).equals(f[1])||
                !player(f[2]).equals(f[2])||f[1].equals(f[2]))
                throw new IllegalArgumentException("Enter different off/on player numbers");
        }else {
            if(f.length!=3||!f[0].equals("p"))throw new IllegalArgumentException("Invalid player details");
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
