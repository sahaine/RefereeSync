import uk.co.refereesync.*;
import java.util.*;
import java.io.*;

public class CompactBenchmark {
    static long time=1000,bytes=0,frames=0;
    static final ArrayDeque<byte[]> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
    static CompactFrames hf=new CompactFrames(),cf=new CompactFrames();
    static void send(CompactFrames codec,ArrayDeque<byte[]> q,String s){
        try{byte[] b=codec.encode(s);q.add(b);bytes+=b.length+2;frames++;}
        catch(IOException e){throw new RuntimeException(e);}
    }
    static void pump(Session h,Session c)throws IOException{
        int n=0;
        while(!hc.isEmpty()||!ch.isEmpty()){
            if(++n>1000)throw new AssertionError("loop");
            if(!hc.isEmpty())c.receive(cf.decode(hc.remove()));
            if(!ch.isEmpty())h.receive(hf.decode(ch.remove()));
        }
        if(!h.ready||!c.ready||h.canEdit()&&c.canEdit())throw new AssertionError("sync");
    }
    public static void main(String[] args)throws Exception{
        Session h=new Session(true,()->time,s->send(hf,hc,s),()->{});
        Session c=new Session(false,()->time,s->send(cf,ch,s),()->{});
        h.connected();c.connected();pump(h,c);
        String e=new MatchState.Edit(UUID.randomUUID().toString(),"GOAL","A","",123456).encode();
        String delta=Wire.pack("DELTA",h.state.session,"1","1","E",e);
        int full=PacketCodec.encode(delta).length+2,compact=hf.encode(delta).length+2;
        System.out.println("Example goal DELTA: v0.7="+full+" bytes; compact="+compact+" bytes; saved="+(full-compact)+" bytes.");
        bytes=frames=0;
        for(int i=0;i<4800;i++){time+=1500;h.checkTimeouts();c.checkTimeouts();pump(h,c);}
        long oldBytes=0,oldFrames=0;
        for(int i=1;i<=2400;i++){
            for(int side=0;side<2;side++){
                oldBytes+=PacketCodec.encode(Wire.pack("PING",Integer.toString(i),"0")).length+2;
                oldBytes+=PacketCodec.encode(Wire.pack("PONG",Integer.toString(i),"0")).length+2;oldFrames+=2;
            }
        }
        System.out.println("Ideal idle 2h: v0.7 symmetric heartbeat="+oldFrames+" frames / "+oldBytes+
            " application bytes; v2.4="+frames+" frames / "+bytes+" application bytes.");
        bytes=frames=0;h.edit("GOAL","A","");pump(h,c);
        System.out.println("Confirmed host goal in v0.9: "+frames+" frames / "+bytes+
            " application bytes including durable ACK.");
        System.out.println("Excludes TLS records, TCP/IP, Bluetooth framing, ACKs, retransmissions and radio airtime.");
    }
}
