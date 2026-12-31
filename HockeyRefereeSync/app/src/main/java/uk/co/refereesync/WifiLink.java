package uk.co.refereesync;

import android.content.Context;
import android.net.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Local Wi-Fi LAN / hotspot transport using platform TLS and pinned pairing.
 */
public final class WifiLink implements MatchTransport {
    private static final int PORT=38942, TIMEOUT=10000;
    private final Context context;
    private final MatchTransport.Listener listener;
    private final Handler main;
    private final java.util.concurrent.atomic.AtomicInteger inbound=new java.util.concurrent.atomic.AtomicInteger();
    private final BoundedWriter writes=new BoundedWriter(128);
    private final SecureRandom random=new SecureRandom();
    private final StreamGuard streams=new StreamGuard();
    private final PairingGate gate=new PairingGate();
    private final LanDiscovery discovery;
    private volatile int generation;
    private volatile ServerSocket server;
    private volatile Socket socket;
    private volatile TlsChannel output;
    private volatile long streamToken;
    private volatile String code="";
    public WifiLink(Context c,MatchTransport.Listener l){this(c,l,new Handler(Looper.getMainLooper()));}
    public WifiLink(Context c,MatchTransport.Listener l,Handler callback){context=c.getApplicationContext();listener=l;main=callback;
        discovery=new LanDiscovery(context,()->main.post(()->listener.status("Nearby match discovery updated")));}
    public int queueDepth(){return writes.depth();}
    public long queueHighWater(){return writes.highWater();}
    public long queueMaxAgeMs(){return writes.maxAgeMs();}
    public String name(){return "Wi-Fi LAN";}
    public String pairingCode(){return code;}
    String confirmationCode(){return gate.code();}
    void confirmPair(boolean yes){gate.decide(yes);}
    java.util.List<LanDiscovery.Peer> peers(){return discovery.peers();}
    void search(){stop();discovery.search();}
    private void changed(){main.post(()->listener.status("Confirm the linking code on both phones"));}
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    public synchronized void stop(){
        DiagLog.i("WIFI","stop generation="+generation);
        generation++;gate.decide(false);discovery.stop();streams.invalidate();writes.clear();close(socket);close(server);socket=null;server=null;output=null;code="";
    }
    public void destroy(){stop();writes.close();}
    private void post(int g,Runnable r){main.post(()->{if(g==generation)r.run();});}
    private void postStream(int g,long token,Runnable action){
        main.post(()->{if(g==generation&&streams.current(token))action.run();});
    }
    private void dispatchFrame(int g,long token,String frame)throws IOException{
        if(inbound.incrementAndGet()>128){inbound.decrementAndGet();throw new IOException("Inbound queue saturated");}
        if(!main.post(()->{try{if(g==generation&&streams.current(token))listener.frame(frame);}finally{inbound.decrementAndGet();}})){
            inbound.decrementAndGet();throw new IOException("Callback loop stopped");
        }
    }
    // Diagnostic messages must never contain the pairing secret or certificate pin.
    private static String failure(Throwable e){
        StringBuilder b=new StringBuilder();
        for(int n=0;e!=null&&n<5;n++,e=e.getCause()){
            if(n>0)b.append(" <- ");
            b.append(e.getClass().getSimpleName());
            String msg=e.getMessage();
            if(msg!=null){msg=msg.replaceAll("[A-Fa-f0-9]{32,}","[redacted]").replace('\n',' ').replace('\r',' ');
                if(msg.length()>220)msg=msg.substring(0,220);b.append(": ").append(msg);}
        }
        return b.toString();
    }
    public void listen(){listen(false);}
    public synchronized void listen(boolean automatic){
        stop();final String secret=TlsChannel.newCode(random);final int g=generation;
        DiagLog.i("WIFI","LAN listener requested");
        new Thread(()->{
            try{
                TlsIdentity identity=TlsIdentity.open();
                ServerSocket ss=new ServerSocket();
                ss.setReuseAddress(true);ss.bind(new InetSocketAddress(PORT),4);
                synchronized(this){if(g!=generation){close(ss);return;}server=ss;code=secret+identity.pin;}
                if(automatic)discovery.advertise(identity.pin,PORT);
                DiagLog.i("WIFI","LAN listening port="+PORT);
                post(g,()->listener.status("Wi-Fi listening · port "+PORT));
                while(g==generation){
                    Socket s=ss.accept();
                    synchronized(this){if(g!=generation){close(s);break;}socket=s;}
                    try{
                        s.setSoTimeout(TIMEOUT);s.setTcpNoDelay(true);
                        DataInputStream in=new DataInputStream(s.getInputStream());
                        DataOutputStream out=new DataOutputStream(s.getOutputStream());
                        if(automatic)s.setSoTimeout(70000);
                        TlsChannel secure=automatic?AutoTls.server(s,identity.context,identity.pin,gate,this::changed):
                            TlsChannel.server(s,identity.context,secret);
                        s.setSoTimeout(0);
                        DiagLog.i("WIFI","pairing authenticated");
                        runSocket(g,s,secure);
                    }catch(Exception e){
                        DiagLog.w("WIFI","incoming handshake ended cause="+failure(e));
                        post(g,()->listener.status("Incoming TLS/pairing failed ("+e.getClass().getSimpleName()+") · listening"));
                        close(s);
                        synchronized(this){if(socket==s)socket=null;}
                        if(g==generation)try{Thread.sleep(750);}catch(InterruptedException ignored){}
                    }
                }
            }catch(Exception e){
                DiagLog.e("WIFI","listener stopped cause="+e.getClass().getSimpleName());
                post(g,()->listener.closed("Wi-Fi listener failed"));
            }
        },"wifi-listen").start();
    }
    public void connect(String ip,String secret){connect(ip,secret,false);}
    public synchronized void connect(String ip,String secret,boolean automatic){
        stop();final int g=generation;
        DiagLog.i("WIFI","connect requested");
        new Thread(()->{
            long start=SystemClock.elapsedRealtime();Socket s=new Socket();
            String stage="network selection";
            try{
                synchronized(this){if(g!=generation){close(s);return;}socket=s;}
                byte[] addr=LanAuth.parseIPv4(ip);
                ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
                Network wifi=null;
                if(cm!=null)for(Network net:cm.getAllNetworks()){
                    NetworkCapabilities caps=cm.getNetworkCapabilities(net);
                    if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)){wifi=net;break;}
                }
                if(wifi==null)throw new IOException("No Wi-Fi network");
                stage="Wi-Fi socket binding";wifi.bindSocket(s);
                stage="TCP connection";post(g,()->listener.status("Connecting to host over Wi-Fi"));
                s.connect(new InetSocketAddress(InetAddress.getByAddress(addr),PORT),TIMEOUT);
                s.setSoTimeout(TIMEOUT);s.setTcpNoDelay(true);
                DataInputStream in=new DataInputStream(s.getInputStream());
                DataOutputStream out=new DataOutputStream(s.getOutputStream());
                stage="TLS/pairing";post(g,()->listener.status("Authenticating Wi-Fi connection"));
                if(automatic)s.setSoTimeout(70000);
                TlsChannel secure=automatic?AutoTls.client(s,secret,gate,this::changed):TlsChannel.client(s,secret);
                s.setSoTimeout(0);
                DiagLog.i("WIFI","connect authenticated ms="+(SystemClock.elapsedRealtime()-start));
                runSocket(g,s,secure);
            }catch(Exception e){
                close(s);String failedStage=stage;
                DiagLog.e("WIFI","connect failed stage="+failedStage+" cause="+failure(e)+" ms="+(SystemClock.elapsedRealtime()-start));
                String detail="Wi-Fi "+failedStage+" failed ("+e.getClass().getSimpleName()+")";
                post(g,()->listener.closed(detail));
            }
        },"wifi-connect").start();
    }
    private void runSocket(int g,Socket s,TlsChannel secure){
        final long token;
        synchronized(this){if(g!=generation){close(s);return;}socket=s;output=secure;streamToken=token=streams.begin(s);}
        try{
            DiagLog.i("WIFI","stream opened");
            postStream(g,token,()->listener.opened("Wi-Fi LAN","wifi"));
            while(g==generation){
                String frame=secure.read();if(frame.length()>60000)throw new IOException("Oversized");
                DiagLog.i("WIFI","frame received decodedChars="+frame.length());dispatchFrame(g,token,frame);
            }
        }catch(Exception e){
            DiagLog.w("WIFI","stream ended cause="+e.getClass().getSimpleName());
            postStream(g,token,()->listener.closed("Wi-Fi link lost"));
        }finally{
            close(s);streams.clear(token);synchronized(this){if(socket==s){socket=null;output=null;}}
        }
    }
    public void send(String frame){
        final int g=generation;final TlsChannel out=output;final long token=streamToken;if(out==null)return;
        if(frame.length()>60000){post(g,()->listener.closed("Message too large"));return;}
        Runnable write=()->{
            try{
                if(g!=generation||out!=output||!streams.current(token))return;
                long start=SystemClock.elapsedRealtime();int size; synchronized(out){size=out.write(frame);}
                DiagLog.i("WIFI","frame sent bytes="+size+" writeMs="+(SystemClock.elapsedRealtime()-start));
            }catch(Exception e){
                DiagLog.e("WIFI","write failed cause="+e.getClass().getSimpleName());
                if(g!=generation||!streams.current(token))return;
                streams.closeIfCurrent(token);postStream(g,token,()->listener.closed("Wi-Fi send failed"));
            }
        };
        boolean replaceable=frame.startsWith(Wire.pack("TIME")+".");
        boolean accepted=replaceable?writes.offerLatest(g+":TIME",write):writes.offer(write);
        if(!accepted){
            DiagLog.w("LINK","outbound queue saturated");
            if(g==generation)streams.closeIfCurrent(token);
            postStream(g,token,()->listener.closed("Link overloaded; reconnect to reconcile"));
        }
    }
    public static String localAddresses(){
        ArrayList<String> found=new ArrayList<>();
        try{
            Enumeration<NetworkInterface> ns=NetworkInterface.getNetworkInterfaces();
            if(ns!=null)while(ns.hasMoreElements()){
                NetworkInterface n=ns.nextElement();String name=n.getName().toLowerCase(Locale.US);
                if(!n.isUp()||!(name.startsWith("wlan")||name.startsWith("ap")||name.startsWith("swlan")||name.startsWith("wifi")))continue;
                Enumeration<InetAddress> as=n.getInetAddresses();
                while(as.hasMoreElements()){InetAddress a=as.nextElement();if(a instanceof Inet4Address&&!a.isLoopbackAddress())found.add(a.getHostAddress());}
            }
        }catch(Exception ex){DiagLog.w("WIFI","address enumeration failed cause="+ex.getClass().getSimpleName());}
        return found.isEmpty()?"Not detected; check Wi-Fi settings":String.join(", ",found);
    }
}
