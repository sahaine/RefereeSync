package uk.co.refereesync;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.regex.*;

/** Opt-in live smoke test: creates one ephemeral room on the deployed relay. */
public final class InternetRelayLiveTest {
    static String field(String json,String key){
        Matcher m=Pattern.compile("\""+key+"\"\\s*:\\s*\"([A-F0-9]+)\"").matcher(json);
        if(!m.find())throw new AssertionError("Missing "+key);return m.group(1);
    }
    static String create()throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL("https://refereesync.flaretraining.co.uk"+"/v1/rooms").openConnection();
        c.setRequestMethod("POST");c.setDoOutput(true);c.setFixedLengthStreamingMode(0);
        c.setConnectTimeout(15000);c.setReadTimeout(15000);
        try{
            try(OutputStream o=c.getOutputStream()){}
            if(c.getResponseCode()!=201)throw new IOException("Room creation failed: "+c.getResponseCode());
            try(InputStream in=c.getInputStream()){return new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        }finally{c.disconnect();}
    }
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception{
        String json=create(),room=field(json,"room"),hostKey=field(json,"hostKey");
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);String guestKey=TlsChannel.hex(bytes);
        PairingGate hg=new PairingGate(),cg=new PairingGate();
        ExecutorService pool=Executors.newFixedThreadPool(2);
        byte[] id=LinkHandshake.newId();
        try(RelayWebSocket h=RelayWebSocket.open("https://refereesync.flaretraining.co.uk",room,hostKey,"H");
            RelayWebSocket c=RelayWebSocket.open("https://refereesync.flaretraining.co.uk",room,guestKey,"C")){
            Future<LinkHandshake.Result> hf=pool.submit(()->{
                h.awaitPeer();return LinkHandshake.host(h.input(),new BufferedOutputStream(h.output()),h,id,null,hg,()->{});
            });
            Future<LinkHandshake.Result> cf=pool.submit(()->{
                c.awaitPeer();return LinkHandshake.guest(c.input(),new BufferedOutputStream(c.output()),c,null,null,cg,()->{});
            });
            long until=System.currentTimeMillis()+20000;
            while((hg.code().isEmpty()||cg.code().isEmpty())&&System.currentTimeMillis()<until)Thread.sleep(20);
            check(!hg.code().isEmpty()&&hg.code().equals(cg.code()),"Link codes differ");
            hg.decide(true);cg.decide(true);
            LinkHandshake.Result hr=hf.get(15,TimeUnit.SECONDS),cr=cf.get(15,TimeUnit.SECONDS);
            hr.frames.write(Wire.pack("ERROR","host test"));check(cr.frames.read().equals(Wire.pack("ERROR","host test")),"Host to guest");
            cr.frames.write(Wire.pack("ERROR","guest test"));check(hr.frames.read().equals(Wire.pack("ERROR","guest test")),"Guest to host");
            System.out.println("PASS live relay: TLS, compared pairing codes and encrypted bidirectional frames");
        }finally{pool.shutdownNow();}
    }
}
