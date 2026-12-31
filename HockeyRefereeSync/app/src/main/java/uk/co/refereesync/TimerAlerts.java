package uk.co.refereesync;

import java.util.*;

/** Edge-triggered countdown alerts. Never alert for a timer first seen expired,
 * cancelled early, or already acknowledged before a restart. */
public final class TimerAlerts {
    private final Set<String> armed=new HashSet<>(),fired=new HashSet<>();
    private String match="";
    public TimerAlerts(String match,Set<String> fired){
        this.match=match==null?"":match;if(fired!=null)this.fired.addAll(fired);
    }
    public List<String> observe(String id,Map<String,Long> remaining){
        if(id==null||id.isEmpty()){match="";armed.clear();fired.clear();return Collections.emptyList();}
        if(!id.equals(match)){match=id;armed.clear();fired.clear();}
        ArrayList<String> ended=new ArrayList<>();
        armed.retainAll(remaining.keySet());
        for(Map.Entry<String,Long> e:remaining.entrySet()){
            String key=e.getKey();long left=e.getValue();
            if(left>0){if(!fired.contains(key))armed.add(key);}
            else if(armed.remove(key)&&fired.add(key))ended.add(key);
        }
        return ended;
    }
    public String match(){return match;}
    public Set<String> fired(){return new HashSet<>(fired);}
}
