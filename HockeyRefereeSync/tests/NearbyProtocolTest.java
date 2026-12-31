package uk.co.refereesync;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** The same byte-stream handshake is used for both local sockets and RFCOMM.
 * These tests use loopback sockets; they do not simulate Android radios. */
public final class NearbyProtocolTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static final class Exchange {
        byte[] token,id;
    }
    static Exchange pair(byte[] previous,byte[] guestToken,byte[] expected,boolean approve,boolean shouldPass)throws Exception{
        byte[] id=LinkHandshake.newId();
        if(expected!=null)id=expected;
        final byte[] hostId=id;
        PairingGate hg=new PairingGate(),gg=new PairingGate();
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try(ServerSocket server=new ServerSocket(0,2,InetAddress.getLoopbackAddress())){
            Future<LinkHandshake.Result> h=pool.submit(()->{
                try(Socket s=server.accept()){
                    s.setSoTimeout(5000);
                    LinkHandshake.Result r=LinkHandshake.host(s.getInputStream(),s.getOutputStream(),s,hostId,previous,hg,()->{});
                    String state=Wire.pack("STATE",new MatchState(()->1000L).encode());
                    r.frames.write(state);check(Wire.unpack(r.frames.read())[0].equals("STATE"),"guest frame");
                    return r;
                }catch(IOException e){return null;}
            });
            Future<LinkHandshake.Result> g=pool.submit(()->{
                try(Socket s=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort())){
                    s.setSoTimeout(5000);
                    LinkHandshake.Result r=LinkHandshake.guest(s.getInputStream(),s.getOutputStream(),s,hostId,guestToken,gg,()->{});
                    String frame=r.frames.read();check(Wire.unpack(frame)[0].equals("STATE"),"host frame");
                    r.frames.write(frame);
                    return r;
                }catch(IOException e){return null;}
            });
            if(previous==null){
                long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
                while((hg.code().isEmpty()||gg.code().isEmpty())&&System.nanoTime()<end)Thread.sleep(5);
                check(hg.code().matches("[0-9]{6}")&&hg.code().equals(gg.code()),"same linking code");
                hg.decide(true);gg.decide(approve);
            }
            LinkHandshake.Result hr=h.get(7,TimeUnit.SECONDS),gr=g.get(7,TimeUnit.SECONDS);
            check((hr!=null)==shouldPass&&(gr!=null)==shouldPass,"authentication result");
            Exchange x=new Exchange();
            if(shouldPass){
                check(MessageDigest.isEqual(hr.token,gr.token),"resume token agreement");
                x.token=hr.token;x.id=hr.id;
            }
            return x;
        }finally{pool.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        Exchange first=pair(null,null,null,true,true);
        pair(first.token,first.token,first.id,true,true);
        byte[] wrong=first.token.clone();wrong[0]^=1;
        pair(first.token,wrong,first.id,true,false);
        pair(first.token,null,first.id,true,false); // no downgrade to a new pairing
        pair(null,null,null,false,false);
        List<TransportPolicy.Option> routes=Arrays.asList(
            new TransportPolicy.Option("radio",TransportPolicy.Route.RADIO,-1),
            new TransportPolicy.Option("local",TransportPolicy.Route.LOCAL,-1));
        check(TransportPolicy.rank(routes,100).get(0).key.equals("local"),"local preferred");
        routes=Arrays.asList(new TransportPolicy.Option("local",TransportPolicy.Route.LOCAL,100),
            new TransportPolicy.Option("radio",TransportPolicy.Route.RADIO,-1));
        check(TransportPolicy.rank(routes,200).get(0).key.equals("radio"),"fallback after failure");
        check(TransportPolicy.rank(routes,10100).get(0).key.equals("local"),"retry after cooldown");
        System.out.println("PASS nearby code, encrypted frames, authenticated resume, rejection and route policy");
    }
}
