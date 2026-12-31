import uk.co.refereesync.PeriodAlert;
public final class PeriodAlertTest {
 static void check(boolean v,String s){if(!v)throw new AssertionError(s);}
 public static void main(String[] args){
  PeriodAlert a=new PeriodAlert("");
  check(!a.observe("m",1,130000,true),"initial");
  check(a.observe("m",1,120000,true),"threshold");
  check(!a.observe("m",1,120000,false)&&!a.observe("m",1,119000,true),"pause/resume no repeat");
  check(!a.observe("m",2,130000,true)&&a.observe("m",2,119900,true),"next period");
  PeriodAlert restored=new PeriodAlert(a.lastFired());
  check(!restored.observe("m",2,130000,true)&&!restored.observe("m",2,119000,true),"restart no repeat");
  PeriodAlert late=new PeriodAlert("");
  check(!late.observe("m",1,90000,true),"no false alert when opening late");
  check(!late.observe("",0,0,false),"reset");
  check(!late.observe("other",1,130000,false)&&!late.observe("other",1,130000,true)&&
    late.observe("other",1,119999,true),"new match");
  System.out.println("PASS once-per-period two-minute alerts, pause, restart and late join");
 }
}
