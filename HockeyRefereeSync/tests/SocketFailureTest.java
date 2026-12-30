import uk.co.refereesync.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;

/** Actual TCP EOF and truncated-frame tests, using only loopback sockets. */
public class SocketFailureTest {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static final class Node {
        final boolean host;Session s;String saved;DataOutputStream out;
        Node(boolean h){host=h;fresh();save();}
        void fresh(){s=new Session(host,()->1000L,this::send,this::save);}
        void save(){if(s!=null)saved=s.save();}
        void send(String f){
            if(out==null)return;
            try{PacketCodec.write(out,f);}catch(IOException ex){throw new RuntimeException(ex);}
        }
        void restart(){String checkpoint=saved;fresh();s.restore(checkpoint);saved=checkpoint;}
    }
    static final class Pair implements AutoCloseable{
        final Node h=new Node(true),c=new Node(false);
        ServerSocket listener;Socket hs,cs;DataInputStream hi,ci;
        void open()throws Exception{
            listener=new ServerSocket(0,4,InetAddress.getLoopbackAddress());
            cs=new Socket(InetAddress.getLoopbackAddress(),listener.getLocalPort());hs=listener.accept();listener.close();
            hs.setSoTimeout(3000);cs.setSoTimeout(3000);hs.setTcpNoDelay(true);cs.setTcpNoDelay(true);
            hi=new DataInputStream(hs.getInputStream());ci=new DataInputStream(cs.getInputStream());
            h.out=new DataOutputStream(hs.getOutputStream());c.out=new DataOutputStream(cs.getOutputStream());
            h.s.connected();c.s.connected();pump(()->h.s.ready&&c.s.ready);
        }
        void pump(BooleanSupplier done)throws Exception{
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            while(System.nanoTime()<end){
                boolean got=false;
                if(hi.available()>0){h.s.receive(PacketCodec.read(hi));got=true;}
                if(ci.available()>0){c.s.receive(PacketCodec.read(ci));got=true;}
                check(!(h.s.canEdit()&&c.s.canEdit()),"dual edit authority");
                if(done.getAsBoolean()&&!got)return;
                if(!got)Thread.sleep(2);
            }
            throw new AssertionError("TCP timeout "+h.s.summary()+" / "+c.s.summary());
        }
        void unplug(int side,boolean crash,boolean partial)throws Exception{
            if(side==2){
                // Both endpoints disappear before either can observe EOF.
                h.out=null;c.out=null;hs.close();cs.close();
                if(crash){h.restart();c.restart();}else{h.s.disconnected();c.s.disconnected();}
                close();return;
            }
            Node a=side==0?h:c;Socket sock=side==0?hs:cs;
            DataInputStream other=side==0?ci:hi;
            if(partial){
                a.out.writeShort(100);a.out.write(new byte[]{1,2,3});a.out.flush();
            }
            a.out=null;sock.close();
            if(crash)a.restart();else a.s.disconnected();
            try{PacketCodec.read(other);throw new AssertionError("Expected EOF");}
            catch(EOFException|SocketException expected){}
            Node b=side==0?c:h;b.out=null;b.s.disconnected();
            close();
        }
        public void close()throws IOException{
            if(hs!=null)hs.close();if(cs!=null)cs.close();if(listener!=null)listener.close();
            h.out=null;c.out=null;
        }
    }
    public static void main(String[] args)throws Exception{
        int count=0;
        for(boolean guest:new boolean[]{false,true})
            for(int side=0;side<3;side++)
                for(boolean crash:new boolean[]{false,true})
                    for(boolean partial:new boolean[]{false,true}){
                        try(Pair p=new Pair()){
                            p.open();p.h.s.edit("GOAL","A","");p.pump(()->p.c.s.state.score("A")==1);
                            if(guest){p.c.s.edit("YELLOW","B","");p.pump(()->p.c.s.canEdit()&&p.c.s.pendingCount()==0);}
                            p.unplug(side,crash,partial);
                            Node owner=guest?p.c:p.h;owner.s.edit("GOAL","B","");
                            p.open();p.pump(()->p.c.s.pendingCount()==0&&p.h.s.state.score("B")==1&&p.c.s.state.score("B")==1);
                            check(p.h.s.state.log.size()==p.c.s.state.log.size(),"replay count");
                            count++;
                        }
                    }
        System.out.println("PASS: "+count+" real TCP close/EOF, crash, truncated-frame and offline replay cases");
    }
}
