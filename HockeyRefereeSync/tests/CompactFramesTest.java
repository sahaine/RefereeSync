import uk.co.refereesync.*;
import java.io.*;
import java.util.*;

public class CompactFramesTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static void reject(CompactFrames c,byte[] b,String m)throws Exception{
        try{c.decode(b);throw new AssertionError(m);}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        CompactFrames a=new CompactFrames(),b=new CompactFrames();
        MatchState m=new MatchState(()->1000L);
        String edit=new MatchState.Edit(UUID.randomUUID().toString(),"GOAL","A","",0).encode();
        String delta=Wire.pack("DELTA",m.session,"1","1","E",edit);
        byte[] full=a.encode(delta);
        check((full[0]&255)==0xd5&&b.decode(full).equals(delta),"unbound full frame");
        byte[] state=a.encode(Wire.pack("STATE",m.encode()));
        check(b.decode(state).startsWith(Wire.pack("STATE")),"bind");
        byte[] small=a.encode(delta);
        check((small[0]&255)==0xd6&&full.length-small.length==17,"17-byte saving");
        check(b.decode(small).equals(delta),"delta roundtrip");
        reject(new CompactFrames(),small,"unbound compact accepted");
        for(int i=0;i<small.length;i++)reject(b,Arrays.copyOf(small,i),"truncated "+i);
        String other=Wire.pack("DELTA",UUID.randomUUID().toString(),"1","1","E",edit);
        check((a.encode(other)[0]&255)==0xd5,"wrong session compressed");
        MatchState different=new MatchState(()->1000L);
        try{a.encode(Wire.pack("STATE",different.encode()));throw new AssertionError("rebind");}catch(IOException expected){}
        String[] types={"WANT","OFFER","READY","REVOKE","RESYNC","CANCEL","GRANT","TIME"};
        for(String t:types){
            String f;
            switch(t){
                case "WANT":case "OFFER":f=Wire.pack(t,m.session,"2","0");break;
                case "GRANT":f=Wire.pack(t,m.session,"C","2","1");break;
                case "TIME":f=Wire.pack(t,m.session,"1","0","100");break;
                default:f=Wire.pack(t,m.session,"1");
            }
            check(b.decode(a.encode(f)).equals(f),"roundtrip "+t);
        }
        System.out.println("PASS: compact frame binding, 17-byte ID removal, control roundtrips, truncation and cross-match rejection");
    }
}
