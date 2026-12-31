package uk.co.refereesync;

public final class FieldRunTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static FieldRun.Sample s(boolean c,boolean r,boolean edit,int a,int b,long rev,int route){
        return new FieldRun.Sample(c,r,edit,false,a,b,rev,0,route,-1);
    }
    public static void main(String[] args){
        FieldRun f=new FieldRun();long wall=1700000000000L;
        FieldRun.Sample local=s(true,true,false,0,0,0,1);
        f.start(local,wall);
        check(f.canPass(local),"linked");f.advance(local,false,wall);
        check(!f.canPass(local),"no fabricated goals");
        FieldRun.Sample goals=s(true,true,false,1,1,4,1);
        check(f.canPass(goals),"both goals");f.advance(goals,false,wall);
        f.advance(goals,false,wall);
        check(!f.canPass(goals),"radio not yet seen");
        FieldRun.Sample radio=s(true,true,false,1,1,4,2);
        f.sample(radio,wall,100);check(f.canPass(radio),"radio");f.advance(radio,false,wall);
        check(!f.canPass(radio),"local not restored");f.advance(goals,false,wall);
        FieldRun.Sample off=s(false,false,false,1,1,4,0);
        f.sample(off,wall,1000);check(!f.canPass(off),"no instant outage pass");
        f.sample(off,wall,5999);check(!f.canPass(off),"less than five seconds");
        f.sample(off,wall,6000);check(f.canPass(off),"outage observed");f.advance(off,false,wall);
        check(!f.canPass(off),"not recovered");check(f.canPass(goals),"recovered");f.advance(goals,false,wall);
        check(f.step==7&&f.report(goals).contains("PASS + OPERATOR CONFIRMATION"),"report complete");
        FieldRun restored=new FieldRun();restored.restore(f.encode());
        check(restored.step==7&&restored.report(goals).contains("Offline for at least 5 seconds"),"restore report");
        FieldRun skipped=new FieldRun();skipped.start(local,wall);skipped.advance(local,true,wall);
        check(skipped.report(local).contains("NOT VERIFIED"),"skip not pass");
        System.out.println("PASS field guide evidence, route transitions, outage duration, recovery and report restore");
    }
}
