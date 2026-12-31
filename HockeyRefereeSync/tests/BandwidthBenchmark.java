import uk.co.refereesync.*;
import java.io.*;
import java.util.*;

/** Counts application bytes, including the 2-byte frame prefix, not radio headers. */
public class BandwidthBenchmark {
    static int old(String frame)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();new DataOutputStream(b).writeUTF(frame);return b.size();
    }
    static int compact(String frame)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();return PacketCodec.write(new DataOutputStream(b),frame);
    }
    static void row(String label,int old,int now){
        System.out.printf(Locale.UK,"%-34s %7d %7d %7.1f%%%n",label,old,now,100.0*(old-now)/old);
    }
    public static void main(String[] args)throws Exception{
        System.out.printf("%-34s %7s %7s %8s%n","Message","v0.3","v0.4","saved");
        for(int n:new int[]{1,10,50,100,120}){
            MatchState m=new MatchState(()->0L);m.session=new UUID(1,2).toString();
            for(int j=0;j<n-1;j++)m.apply(new MatchState.Edit(new UUID(3,j+1).toString(),
                j%3==0?"GOAL":"YELLOW",j%2==0?"A":"B","",j*1000L));
            MatchState.Edit e=new MatchState.Edit(new UUID(4,5).toString(),"GOAL","A","",(n-1)*1000L);
            m.apply(e);m.revision=n;
            String snap=Wire.pack("STATE",m.encode());
            String delta=Wire.pack("DELTA",m.session,"1",Integer.toString(n),"E",e.encode());
            row("Snapshot, "+n+" events",old(snap),compact(snap));
            row("Goal, "+n+" total events",old(snap),compact(delta));
            String edit=Wire.pack("EDIT",m.session,"1",e.encode());
            row("Guest goal+ACK, "+n+" events",old(edit)+old(snap),compact(edit)+compact(delta));
            String want=Wire.pack("WANT",m.session,"1",Integer.toString(n));
            String offer=Wire.pack("OFFER",m.session,"2",Integer.toString(n));
            String ready=Wire.pack("READY",m.session,"2");
            m.owner="C";m.epoch=2;m.revision=n+1;
            String grant=Wire.pack("GRANT",m.session,"C","2",Integer.toString(n+1));
            String oldWant=Wire.pack("WANT",m.session,"1");
            m.owner="H";m.epoch=1;m.revision=n;
            String oldOffer=Wire.pack("OFFER",m.session,"2",m.encode());
            m.owner="C";m.epoch=2;m.revision=n+1;
            String oldGrant=Wire.pack("STATE",m.encode());
            row("Lock transfer, "+n+" events",old(oldWant)+old(oldOffer)+old(ready)+old(oldGrant),
                compact(want)+compact(offer)+compact(ready)+compact(grant));
        }
        String ping=Wire.pack("PING","1","100");
        row("Heartbeat",old(Wire.pack("PING","1")),compact(ping));
        MatchState m=new MatchState(()->0L);m.baseMs=123456;m.running=true;m.revision=1;
        String clock=Wire.pack("DELTA",m.session,"1","1","C",Wire.pack("123456","true","0","0"));
        row("Clock start/pause",old(Wire.pack("STATE",m.encode())),compact(clock));
        System.out.println("Application bytes only; excludes TCP/IP, Bluetooth, Wi-Fi, retransmissions and pairing.");
    }
}
