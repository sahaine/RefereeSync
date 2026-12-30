import uk.co.refereesync.ScenarioSuite;
public class ScenarioRunner {
    public static void main(String[] args){
        ScenarioSuite.Report r=ScenarioSuite.runAll();
        if(args.length>0&&args[0].equals("--full"))System.out.print(r.text());
        else {for(String f:r.failures)System.out.println(f);System.out.println("Scenarios: "+r.passed+" passed, "+r.failed+" failed; "+r.assertions+" assertions");}
        if(r.failed>0)System.exit(1);
    }
}
