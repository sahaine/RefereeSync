import uk.co.refereesync.*;
import java.io.*;
import java.util.*;

public class CodecTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    public static void main(String[] args)throws Exception{
        MatchState state=new MatchState(()->0L);
        MatchState.Edit e=new MatchState.Edit(UUID.randomUUID().toString(),"GOAL","A","",123456);
        state.apply(e);state.revision=1;
        String[] frames={
            Wire.pack("STATE",state.encode()),
            Wire.pack("HELLO",state.session,"1","", "false","5"),
            Wire.pack("EDIT",state.session,"1",e.encode()),
            Wire.pack("DELTA",state.session,"1","1","E",e.encode()),
            Wire.pack("DELTA",state.session,"1","2","C",Wire.pack("123456","true","0","0")),
            Wire.pack("GRANT",state.session,"C","2","2"),
            Wire.pack("PING","12","2"),Wire.pack("SIM_BEGIN",UUID.randomUUID().toString(),"15")
        };
        int truncated=0;
        for(String f:frames){
            byte[] b=PacketCodec.encode(f);
            check(PacketCodec.decode(b).equals(f),"round trip");
            for(int n=0;n<b.length;n++){
                try{PacketCodec.decode(Arrays.copyOf(b,n));throw new AssertionError("truncated packet accepted");}
                catch(IOException expected){truncated++;}
            }
            byte[] trailing=Arrays.copyOf(b,b.length+1);
            try{PacketCodec.decode(trailing);throw new AssertionError("trailing bytes accepted");}catch(IOException expected){}
        }
        Random r=new Random(418);
        int accepted=0,rejected=0;
        for(int n=0;n<2000;n++){
            byte[] b=new byte[2+r.nextInt(100)];r.nextBytes(b);
            if(n%2==0)b[0]=(byte)0xd5;
            try{String f=PacketCodec.decode(b);PacketCodec.encode(f);accepted++;}catch(IOException expected){rejected++;}
        }
        System.out.println("PASS: binary codec round trips, "+truncated+" truncated prefixes, trailing bytes; fuzz rejected="+rejected+" valid="+accepted);
    }
}
