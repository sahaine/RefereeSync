package uk.co.refereesync;

import android.os.Handler;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Optional cloud transport. The relay sees opaque bytes; LinkHandshake and
 * SecureFrames provide the same end-to-end authentication as nearby links. */
final class InternetLink implements MatchTransport {
    static final String BASE="https://refereesync.flaretraining.co.uk";
    private final Handler engine;
    private final Listener listener;
    private final PairingGate gate=new PairingGate();
    private final BoundedWriter writes=new BoundedWriter(128);
    private final AtomicInteger generation=new AtomicInteger();
    private volatile RelayWebSocket socket;
    private volatile SecureFrames frames;
    private volatile String room="",key="";
    InternetLink(Handler h,Listener l){engine=h;listener=l;}
    public String name(){return "Internet relay";}
    String code(){return room;}
    String confirmation(){return gate.code();}
    void confirm(boolean yes){gate.decide(yes);}
    public int queueDepth(){return writes.depth();}
    public long queueHighWater(){return writes.highWater();}
    public long queueMaxAgeMs(){return writes.maxAgeMs();}
    private static String secret(){
        byte[] b=new byte[32];new SecureRandom().nextBytes(b);return TlsChannel.hex(b);
    }
    private static JSONObject createRoom()throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(BASE+"/v1/rooms").openConnection();
        c.setRequestMethod("POST");c.setConnectTimeout(12000);c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(false);c.setDoOutput(true);c.setFixedLengthStreamingMode(0);
        try{
            try(OutputStream o=c.getOutputStream()){}
            if(c.getResponseCode()!=201)throw new IOException("Room creation failed");
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){
                byte[] buf=new byte[256];int n;while((n=in.read(buf))!=-1){
                    if(b.size()+n>1024)throw new IOException("Invalid relay response");b.write(buf,0,n);
                }
            }
            return new JSONObject(b.toString("UTF-8"));
        }finally{c.disconnect();}
    }
    private void changed(int g){engine.post(()->{if(g==generation.get())listener.status("Compare the linking code on both phones");});}
    void host(){stop();int g=generation.get();start(g,true,"");}
    void join(String code){
        if(code==null||!code.matches("[A-F0-9]{32}"))throw new IllegalArgumentException("Invalid room code");
        stop();room=code;key=secret();int g=generation.get();start(g,false,code);
    }
    private void start(int g,boolean host,String requested){
        new Thread(()->{
            byte[] id=host?LinkHandshake.newId():null,previous=null;
            int failures=0;
            while(g==generation.get()){
                RelayWebSocket ws=null;
                try{
                    if(host&&room.isEmpty()){
                        JSONObject r=createRoom();String nr=r.getString("room"),nk=r.getString("hostKey");
                        if(!nr.matches("[A-F0-9]{32}")||!nk.matches("[A-F0-9]{64}"))throw new IOException("Invalid room");
                        if(g!=generation.get())return;room=nr;key=nk;
                        engine.post(()->{if(g==generation.get())listener.status("Internet room ready; copy the linking code");});
                    }
                    ws=RelayWebSocket.open(BASE,room,key,host?"H":"C");
                    if(g!=generation.get()){ws.close();return;}socket=ws;
                    ws.awaitPeer();
                    InputStream in=ws.input();
                    OutputStream out=new BufferedOutputStream(ws.output(),4096);
                    LinkHandshake.Result r=host?
                        LinkHandshake.host(in,out,ws,id,previous,gate,()->changed(g)):
                        LinkHandshake.guest(in,out,ws,id,previous,gate,()->changed(g));
                    if(g!=generation.get()){r.frames.close();return;}
                    previous=r.token;id=r.id;frames=r.frames;failures=0;
                    engine.post(()->{if(g==generation.get())listener.opened("Internet relay","relay");});
                    while(g==generation.get()){
                        String f=r.frames.read();
                        engine.post(()->{if(g==generation.get())listener.frame(f);});
                    }
                }catch(Exception e){
                    if(g!=generation.get())return;
                    frames=null;writes.clear();
                    final boolean wasConnected=previous!=null;
                    engine.post(()->{if(g==generation.get()){
                        if(wasConnected)listener.closed("Internet relay disconnected; reconnecting");
                        else listener.status("Internet relay unavailable or linking declined; retrying");
                    }});
                }finally{if(ws!=null)try{ws.close();}catch(IOException ignored){}if(socket==ws)socket=null;}
                if(g!=generation.get())return;
                try{Thread.sleep(Math.min(5000,750L<<Math.min(failures++,3)));}
                catch(InterruptedException e){Thread.currentThread().interrupt();return;}
            }
        },"internet-relay").start();
    }
    void recover(){RelayWebSocket s=socket;if(s!=null)try{s.close();}catch(IOException ignored){}}
    public void send(String frame){
        int g=generation.get();SecureFrames f=frames;if(f==null)return;
        Runnable task=()->{
            if(g!=generation.get()||frames!=f)return;
            try{f.write(frame);}catch(IOException e){try{f.close();}catch(IOException ignored){}}
        };
        boolean latest=frame.startsWith(Wire.pack("TIME")+".");
        if(!(latest?writes.offerLatest(g+":TIME",task):writes.offer(task)))recover();
    }
    public void stop(){
        generation.incrementAndGet();gate.decide(false);
        RelayWebSocket s=socket;socket=null;frames=null;
        if(s!=null)try{s.close();}catch(IOException ignored){}
        writes.clear();room="";key="";
    }
    public void destroy(){stop();writes.close();}
}
