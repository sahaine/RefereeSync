package uk.co.refereesync;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Transport-independent nearby link. All control methods and listener callbacks
 * run on the match engine handler; blocking I/O runs on worker threads. */
@SuppressLint("MissingPermission")
final class NearbyLink implements MatchTransport {
    private static final int PORT=38943;
    private final Context context;private final Handler engine;private final Listener listener;
    private final LanDiscovery lan;private final NearbyRadio radio;
    private final PairingGate gate=new PairingGate();
    private final BoundedWriter writes=new BoundedWriter(128);
    private final Map<String,Long> failures=new HashMap<>();
    private final Map<String,BluetoothDevice> knownRadio=new TreeMap<>();
    // Cache only authenticated local endpoints for fast reconnect.
    private final Map<String,Candidate> knownLocal=new HashMap<>();
    private final AtomicBoolean accepting=new AtomicBoolean();
    private volatile int generation;
    private volatile boolean hosting,searching,joining;
    private volatile byte[] token,id;
    private volatile Channel current;
    private volatile Closeable pending;
    private volatile RelayWebSocket relayWaiting,relayProbe;
    private boolean relayAttempt; // engine thread only
    private volatile android.location.Location location;
    private Runnable cancelLocation=()->{};
    private boolean locating,locationRetryScheduled;
    private int locationFailures;
    private volatile String relayHostKey="";
    private final String initialGuestKey=RelayDiscovery.randomKey();
    private final Map<String,Candidate> online=new HashMap<>();
    private ServerSocket server;private BluetoothServerSocket btServer;
    private boolean adapterReceiverRegistered,radioListening;
    private int retry;
    private BroadcastReceiver adapterReceiver;
    private void watchAdapter(int g){
        if(adapterReceiverRegistered)return;
        adapterReceiver=new BroadcastReceiver(){
            @Override public void onReceive(Context c,Intent i){
                if(g!=generation||!BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction()))return;
                int state=i.getIntExtra(BluetoothAdapter.EXTRA_STATE,BluetoothAdapter.ERROR);
                if(state==BluetoothAdapter.STATE_OFF||state==BluetoothAdapter.STATE_TURNING_OFF){
                    DiagLog.i("NEARBY","Bluetooth off; preserving match pairing");
                    close(btServer);btServer=null;
                    Closeable p=pending;if(p instanceof BluetoothSocket)close(p);
                    Channel link=current;
                    if(link!=null&&"Nearby radio".equals(link.route)){
                        close(link.frames);lost(g,link);
                    }
                }else if(state==BluetoothAdapter.STATE_ON){
                    DiagLog.i("NEARBY","Bluetooth on; restoring radio discovery");
                    TransportPolicy.clearRadioFailures(failures);
                    Channel link=current;
                    TransportPolicy.RadioAction action=TransportPolicy.radioRestored(hosting,link!=null,
                        link!=null&&"Local network".equals(link.route));
                    switch(action){
                        case LISTEN:startRadioHost(g);break;
                        case SEARCH:
                            searching=true;radio.search();discoveryChanged();
                            if(token!=null){resume(g);scheduleResume(g);}break;
                        case CACHE:radio.search();scheduleRadioStop(g);break;
                        default:break;
                    }
                }
            }
        };
        try{
            IntentFilter f=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            if(Build.VERSION.SDK_INT>=33)context.registerReceiver(adapterReceiver,f,null,engine,Context.RECEIVER_EXPORTED);
            else context.registerReceiver(adapterReceiver,f,null,engine);
            adapterReceiverRegistered=true;
        }catch(RuntimeException e){DiagLog.w("NEARBY","Bluetooth state monitoring unavailable");}
    }
    private void unwatchAdapter(){
        if(adapterReceiverRegistered)try{context.unregisterReceiver(adapterReceiver);}catch(RuntimeException ignored){}
        adapterReceiverRegistered=false;adapterReceiver=null;
    }
    /** Android closes RFCOMM listeners when Bluetooth is switched off. Recreate
     * them after STATE_ON rather than relying on the dead server socket. */
    private void startRadioHost(int g){
        if(g!=generation||!hosting||radioListening||!radio.available())return;
        radioListening=true;
        new Thread(()->{
            BluetoothServerSocket ss=null;
            try{
                BluetoothAdapter a=radio.adapter();if(a==null||!a.isEnabled())return;
                ss=a.listenUsingInsecureRfcommWithServiceRecord(
                    "RefereeSync "+TlsChannel.hex(id).substring(0,4),NearbyRadio.SERVICE);
                synchronized(this){if(g!=generation){close(ss);return;}btServer=ss;}
                while(g==generation&&hosting){
                    BluetoothSocket socket=ss.accept();
                    incoming(g,socket,socket.getInputStream(),socket.getOutputStream(),"Nearby radio");
                }
            }catch(Exception e){if(g==generation&&radio.available())DiagLog.w("NEARBY","Radio listener unavailable");}
            finally{
                close(ss);final BluetoothServerSocket ended=ss;
                engine.post(()->{
                    if(g!=generation)return;
                    if(btServer==ended)btServer=null;
                    radioListening=false;
                    if(hosting&&radio.available())engine.postDelayed(()->startRadioHost(g),750);
                });
            }
        },"nearby-radio-host").start();
    }
    static final class Candidate {
        final String key,label,ip,publicId;final BluetoothDevice device;
        final TransportPolicy.Route route;
        Candidate(String key,String label,String ip,String id,BluetoothDevice d,TransportPolicy.Route route){
            this.key=key;this.label=label;this.ip=ip;publicId=id;device=d;this.route=route;
        }
    }
    private static final class Channel {
        final SecureFrames frames;final String route,key;
        Channel(SecureFrames f,String r,String k){frames=f;route=r;key=k;}
    }
    NearbyLink(Context c,Handler h,Listener l){
        context=c.getApplicationContext();engine=h;listener=l;
        lan=new LanDiscovery(context,()->engine.post(this::discoveryChanged));
        radio=new NearbyRadio(context,engine,this::discoveryChanged);
    }
    public String name(){return "Nearby";}
    String route(){Channel c=current;return c==null?"None":c.route;}
    String confirmation(){return gate.code();}
    void confirm(boolean yes){gate.decide(yes);}
    public int queueDepth(){return writes.depth();}
    public long queueHighWater(){return writes.highWater();}
    public long queueMaxAgeMs(){return writes.maxAgeMs();}
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    private static byte[] unhex(String s){try{return TlsChannel.unhex(s);}catch(IOException e){return null;}}
    private static long now(){return SystemClock.elapsedRealtime();}
    public void stop(){
        synchronized(this){
            generation++;hosting=false;searching=false;joining=false;retry++;
            gate.decide(false);close(pending);pending=null;
            close(relayWaiting);relayWaiting=null;close(relayProbe);relayProbe=null;relayAttempt=false;
            relayHostKey="";location=null;online.clear();
            cancelLocation.run();cancelLocation=()->{};
            locating=false;locationRetryScheduled=false;locationFailures=0;
            Channel c=current;current=null;if(c!=null)close(c.frames);
            close(server);server=null;close(btServer);btServer=null;
            token=null;id=null;failures.clear();knownRadio.clear();knownLocal.clear();writes.clear();
        }
        unwatchAdapter();radioListening=false;lan.stop();radio.stop();
    }
    public void destroy(){stop();writes.close();}
    void host(){
        stop();hosting=true;id=LinkHandshake.newId();final int g=generation;
        final String publicId=TlsChannel.hex(id);
        listener.status("Ready for a nearby link");
        new Thread(()->{
            try{
                ServerSocket ss=new ServerSocket();ss.setReuseAddress(true);ss.bind(new InetSocketAddress(PORT),4);
                synchronized(this){if(g!=generation){close(ss);return;}server=ss;}
                engine.post(()->{if(g==generation&&hosting)lan.advertise(publicId,PORT);});
                while(g==generation){Socket s=ss.accept();s.setSoTimeout(70000);incoming(g,s,s.getInputStream(),s.getOutputStream(),"Local network");}
            }catch(Exception e){if(g==generation)DiagLog.w("NEARBY","Local listener unavailable");}
        },"nearby-local-host").start();
        watchAdapter(g);startRadioHost(g);
        relayHostKey=RelayDiscovery.randomKey();
        startRelayHost(g,publicId,relayHostKey);
        refreshLocation();
    }
    /** Discovery is automatic. Never prompt for permission from a background retry. */
    void refreshLocation(){
        if(locating||(!hosting&&!searching)||token!=null)return;
        final int g=generation;
        locating=true;
        cancelLocation=RelayDiscovery.locate(context,engine,fix->{
            if(g!=generation)return;
            locating=false;location=fix;
            if(fix==null){
                scheduleLocationRetry(g);
                return;
            }
            locationFailures=0;
            if(hosting)announce(g);else if(searching)searchRelay(g);
        });
    }
    private void scheduleLocationRetry(int g){
        if(locationRetryScheduled||g!=generation||token!=null)return;
        locationRetryScheduled=true;
        long delay=Math.min(60000L,15000L<<Math.min(locationFailures++,2));
        engine.postDelayed(()->{
            if(g!=generation)return;
            locationRetryScheduled=false;
            if((hosting||searching)&&token==null&&!RelayDiscovery.usable(location))refreshLocation();
        },delay);
    }
    private void announce(int g){
        if(g!=generation||!hosting||token!=null)return;
        if(!RelayDiscovery.usable(location)){
            refreshLocation();
            return;
        }
        final android.location.Location fix=location;final String room=TlsChannel.hex(id),key=relayHostKey;
        new Thread(()->{
            long delay=45000;
            try{org.json.JSONObject body=RelayDiscovery.point(fix).put("room",room).put("key",key);
                RelayDiscovery.request("/v2/announce",body);
            }catch(Exception ignored){delay=5000;}
            engine.postDelayed(()->announce(g),delay);
        },"relay-announce").start();
    }
    private void startRelayHost(int g,String room,String key){
        new Thread(()->{
            boolean created=false;int misses=0;
            while(g==generation&&hosting){
                RelayWebSocket ws=null;
                try{
                    if(!created){RelayDiscovery.request("/v2/create",new org.json.JSONObject().put("room",room).put("key",key));created=true;}
                    if(g!=generation)return;
                    byte[] proof=token;
                    if(proof!=null)RelayDiscovery.request("/v2/lock",new org.json.JSONObject().put("room",room)
                        .put("key",key).put("guestKey",RelayDiscovery.resumeKey(proof)));
                    ws=RelayWebSocket.open(RelayDiscovery.BASE,room,key,"H");
                    synchronized(this){if(g!=generation){close(ws);return;}relayWaiting=ws;}
                    ws.awaitPeer();misses=0;
                    synchronized(this){if(relayWaiting==ws)relayWaiting=null;}
                    if(g!=generation){close(ws);return;}
                    // The same end-to-end handshake authenticates local and internet streams.
                    incoming(g,ws,ws.input(),new BufferedOutputStream(ws.output(),4096),"Internet relay");
                    ws=null; // ownership transferred
                    // Wait for this relay connection/handshake to finish before opening another.
                    while(g==generation&&(accepting.get()||(current!=null&&"Internet relay".equals(current.route))))
                        Thread.sleep(500);
                }catch(Exception ignored){close(ws);}
                finally{synchronized(this){if(relayWaiting==ws)relayWaiting=null;}}
                if(g!=generation)return;
                try{Thread.sleep(Math.min(10000,1000L<<Math.min(misses++,4)));}catch(InterruptedException e){return;}
            }
        },"relay-host").start();
    }
    private void searchRelay(int g){
        if(g!=generation||hosting||!searching||token!=null)return;
        if(!RelayDiscovery.usable(location)){refreshLocation();return;}
        final android.location.Location fix=location;
        new Thread(()->{
            ArrayList<Candidate> found=new ArrayList<>();
            try{
                org.json.JSONArray rooms=RelayDiscovery.request("/v2/find",RelayDiscovery.point(fix)).getJSONArray("rooms");
                for(int i=0;i<rooms.length()&&i<30;i++){
                    String room=rooms.getString(i);
                    if(room.matches("[A-F0-9]{32}"))found.add(new Candidate("I:"+room,"Match "+room.substring(0,4),
                        null,room,null,TransportPolicy.Route.INTERNET));
                }
            }catch(Exception ignored){}
            engine.post(()->{
                if(g!=generation||!searching||token!=null)return;
                online.clear();for(Candidate c:found)online.put(c.publicId,c);
                discoveryChanged();engine.postDelayed(()->searchRelay(g),5000);
            });
        },"relay-discovery").start();
    }
    private void incoming(int g,Closeable socket,InputStream in,OutputStream out,String route){
        if(g!=generation||!accepting.compareAndSet(false,true)){close(socket);return;}
        final byte[] previous=token,hostId=id;
        synchronized(this){if(g!=generation){accepting.set(false);close(socket);return;}pending=socket;}
        watchdog(g,socket);
        new Thread(()->{
            try{
                LinkHandshake.Result r=LinkHandshake.host(in,out,socket,hostId,previous,gate,this::changed);
                install(g,socket,r,previous,route,null);
            }catch(Exception e){close(socket);DiagLog.w("NEARBY","Incoming link not established");
                synchronized(this){if(pending==socket)pending=null;}accepting.set(false);}
        },"nearby-host-handshake").start();
    }
    private void watchdog(int g,Closeable socket){
        engine.postDelayed(()->{synchronized(this){if(g==generation&&pending==socket){close(socket);gate.decide(false);}}},token==null?75000:3500);
    }
    private void changed(){engine.post(()->listener.status("Compare the linking code on both phones"));}
    private void scheduleRadioStop(int g){
        // A fast Wi-Fi handshake can finish before Bluetooth inquiry/SDP has
        // reported the host. Keep a bounded discovery window to cache candidates
        // for later authenticated fallback, rather than stopping after 15 seconds.
        engine.postDelayed(()->{
            if(g==generation&&current!=null){discoveryChanged();radio.stop();}
        },60000);
    }
    void search(){
        stop();searching=true;final int g=generation;watchAdapter(g);
        listener.status("Finding nearby matches");startSearch(g);
        refreshLocation();
    }
    private void startSearch(int g){
        if(g!=generation||hosting||current!=null)return;
        searching=true;lan.search(PORT);radio.search();discoveryChanged();
    }
    private List<Candidate> all(){
        ArrayList<Candidate> out=new ArrayList<>();
        Map<String,Candidate> local=new TreeMap<>();
        for(LanDiscovery.Peer p:lan.peers())
            local.put(p.pin,new Candidate("W:"+p.pin,"Match "+p.pin.substring(0,4),p.ip,p.pin,null,TransportPolicy.Route.LOCAL));
        if(token!=null&&id!=null){
            String peer=TlsChannel.hex(id);
            Candidate saved=knownLocal.get(peer);if(saved!=null&&!local.containsKey(peer))local.put(peer,saved);
        }
        out.addAll(local.values());
        if(token!=null&&id!=null){
            String match=TlsChannel.hex(id);
            out.add(new Candidate("I:"+match,"Match "+match.substring(0,4),null,match,null,TransportPolicy.Route.INTERNET));
        }else for(Candidate c:online.values())if(!local.containsKey(c.publicId)||
            failures.containsKey("W:"+c.publicId))out.add(c);
        if(!radio.available())return out;
        Map<String,BluetoothDevice> radios=new TreeMap<>(knownRadio);
        for(BluetoothDevice d:radio.devices())try{radios.put(d.getAddress(),d);}catch(SecurityException ignored){}
        for(BluetoothDevice d:radios.values())try{
            String name=d.getName();if(name==null||name.isEmpty())name="Nearby match";
            out.add(new Candidate("B:"+d.getAddress(),name,null,null,d,TransportPolicy.Route.RADIO));
        }catch(SecurityException ignored){}
        return out;
    }
    List<Candidate> candidates(){
        if(!searching||token!=null)return Collections.emptyList();
        List<Candidate> all=all();all.sort(Comparator.comparing((Candidate c)->c.route).thenComparing(c->c.key));
        return all;
    }
    private void discoveryChanged(){
        for(BluetoothDevice d:radio.devices())try{knownRadio.put(d.getAddress(),d);}catch(SecurityException ignored){}
        if(token!=null&&id!=null){
            String peer=TlsChannel.hex(id);
            for(LanDiscovery.Peer p:lan.peers())if(peer.equalsIgnoreCase(p.pin))
                knownLocal.put(peer,new Candidate("W:"+p.pin,p.name,p.ip,p.pin,null,TransportPolicy.Route.LOCAL));
        }
        if(!searching)return;
        listener.status("Nearby matches updated");
        final int g=generation;
        // Give both discovery mechanisms time to report. A unique candidate
        // can be linked without another selection; the code still needs approval.
        engine.postDelayed(()->{
            if(g!=generation||!searching||joining||current!=null)return;
            if(token!=null){resume(g);return;}
            List<Candidate> c=candidates();
            ArrayList<TransportPolicy.Option> options=new ArrayList<>();
            for(Candidate x:c)options.add(new TransportPolicy.Option(x.key,x.route,failures.getOrDefault(x.key,-1L)));
            List<TransportPolicy.Option> ranked=TransportPolicy.rank(options,now());
            boolean local=false;int localCount=0;
            for(Candidate x:c)if(x.route==TransportPolicy.Route.LOCAL){local=true;localCount++;}
            if(local&&localCount>1)return;
            if(!local&&c.size()>1)return;
            if(!ranked.isEmpty())for(Candidate x:c)if(x.key.equals(ranked.get(0).key)){join(x);return;}
        },1500);
    }
    String candidateSignature(){
        StringBuilder b=new StringBuilder();for(Candidate c:candidates())b.append(c.key).append('|');return b.toString();
    }
    void select(String key){for(Candidate c:candidates())if(c.key.equals(key)){join(c);return;}}
    void join(Candidate c){
        if(hosting||joining||current!=null)return;
        if(token==null&&!searching)return;
        joining=true;final int g=generation;final byte[] previous=token;
        final byte[] expected=c.publicId==null?id:unhex(c.publicId);
        listener.status(previous==null?"Preparing link":"Reconnecting");
        new Thread(()->{
            Closeable socket=null;boolean handshakeStarted=false;
            try{
                InputStream in;OutputStream out;
                if(c.route==TransportPolicy.Route.LOCAL){
                    Socket s=new Socket();socket=s;
                    synchronized(this){if(g!=generation){close(s);return;}pending=s;}
                    ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
                    Network wifi=null;
                    if(cm!=null)for(Network n:cm.getAllNetworks()){
                        NetworkCapabilities caps=cm.getNetworkCapabilities(n);
                        if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)){wifi=n;break;}
                    }
                    if(wifi==null)throw new IOException("Local route unavailable");
                    wifi.bindSocket(s);s.connect(new InetSocketAddress(InetAddress.getByAddress(LanAuth.parseIPv4(c.ip)),PORT),2000);
                    s.setSoTimeout(70000);s.setTcpNoDelay(true);in=s.getInputStream();out=s.getOutputStream();
                }else if(c.route==TransportPolicy.Route.INTERNET){
                    String room=c.publicId;
                    RelayWebSocket ws=RelayWebSocket.open(RelayDiscovery.BASE,room,
                        previous==null?initialGuestKey:RelayDiscovery.resumeKey(previous),"C");
                    socket=ws;synchronized(this){if(g!=generation){close(ws);return;}pending=ws;}
                    watchdog(g,ws);ws.awaitPeer(4500);in=ws.input();out=new BufferedOutputStream(ws.output(),4096);
                }else{
                    BluetoothAdapter a=radio.adapter();if(a==null||!radio.available())throw new IOException("Radio unavailable");
                    radio.cancelScan();
                    BluetoothSocket s=c.device.createInsecureRfcommSocketToServiceRecord(NearbyRadio.SERVICE);
                    socket=s;synchronized(this){if(g!=generation){close(s);return;}pending=s;}
                    watchdog(g,s);s.connect();in=s.getInputStream();out=s.getOutputStream();
                }
                watchdog(g,socket);
                handshakeStarted=true;
                LinkHandshake.Result r=LinkHandshake.guest(in,out,socket,expected,previous,gate,this::changed);
                if(c.route==TransportPolicy.Route.LOCAL)engine.post(()->{
                    if(g==generation)knownLocal.put(TlsChannel.hex(r.id),c);
                });
                install(g,socket,r,previous,c.route==TransportPolicy.Route.LOCAL?"Local network":
                    c.route==TransportPolicy.Route.INTERNET?"Internet relay":"Nearby radio",c.key);
            }catch(Exception e){
                close(socket);DiagLog.w("NEARBY","Route attempt failed");
                final boolean reachedPeer=handshakeStarted;
                engine.post(()->{
                    if(g!=generation)return;joining=false;failures.put(c.key,now());
                    if(token==null&&reachedPeer){searching=false;lan.stop();radio.stop();listener.status("Link not confirmed. Find nearby matches to try again.");}
                    else if(token==null){listener.status("Trying another available route");discoveryChanged();}
                    else{listener.status("Reconnecting");resume(g);}
                });
            }finally{
                final Closeable done=socket;synchronized(this){if(pending==done)pending=null;}
            }
        },"nearby-connect").start();
    }
    /** Try the authenticated cloud route even when a direct link is working.
     * Never discard the working link merely because an Internet attempt failed. */
    private void tryInternet(int g,Channel direct,int attempt){
        if(g!=generation||hosting||token==null||current!=direct||direct==null||
           "Internet relay".equals(direct.route)||relayAttempt||joining)return;
        // Do not interrupt an in-flight edit or ownership handover.
        if(listener instanceof MatchService&&!((MatchService)listener).canSwitchTransport()){
            engine.postDelayed(()->tryInternet(g,direct,attempt),1500);return;
        }
        final byte[] previous=token,expected=id;
        relayAttempt=true;joining=true;
        new Thread(()->{
            RelayWebSocket ws=null;
            try{
                ws=RelayWebSocket.open(RelayDiscovery.BASE,TlsChannel.hex(expected),
                    RelayDiscovery.resumeKey(previous),"C");
                final RelayWebSocket candidate=ws;
                synchronized(this){
                    if(g!=generation||current!=direct){close(ws);return;}
                    relayProbe=ws;
                }
                engine.postDelayed(()->{if(g==generation&&relayProbe==candidate)close(candidate);},10000);
                ws.awaitPeer(4500);
                LinkHandshake.Result r=LinkHandshake.guest(ws.input(),new BufferedOutputStream(ws.output(),4096),
                    ws,expected,previous,gate,this::changed);
                synchronized(this){
                    if(g!=generation||(current!=direct&&current!=null)){close(ws);return;}
                    relayProbe=null;
                }
                DiagLog.i("NEARBY","Authenticated Internet relay available; switching route");
                install(g,ws,r,previous,"Internet relay","I:"+TlsChannel.hex(expected));
                ws=null;
            }catch(Exception e){
                DiagLog.i("NEARBY","Internet relay unavailable; keeping direct link");
            }finally{
                close(ws);
                engine.post(()->{
                    if(g!=generation)return;
                    relayProbe=null;relayAttempt=false;joining=false;
                    if(current==direct)engine.postDelayed(()->tryInternet(g,direct,attempt+1),
                        TransportPolicy.relayRetryDelay(attempt));
                    else if(current==null&&token!=null){resume(g);scheduleResume(g);}
                });
            }
        },"nearby-internet-attempt").start();
    }
    private void install(int g,Closeable socket,LinkHandshake.Result r,byte[] previous,String route,String key){
        Channel c=new Channel(r.frames,route,key),old;
        synchronized(this){
            if(g!=generation||!Arrays.equals(previous,token)){close(c.frames);return;}
            old=current;current=c;token=r.token;id=r.id;joining=false;searching=false;
            if(pending==socket)pending=null;if(hosting)accepting.set(false);
            if(socket instanceof Socket)try{((Socket)socket).setSoTimeout(0);}catch(SocketException ignored){}
        }
        if(old!=null)close(old.frames);
        if(hosting){
            final String room=TlsChannel.hex(r.id),keyValue=relayHostKey,guest=RelayDiscovery.resumeKey(r.token);
            new Thread(()->{try{RelayDiscovery.request("/v2/lock",new org.json.JSONObject()
                .put("room",room).put("key",keyValue).put("guestKey",guest));}catch(Exception ignored){}},
                "relay-lock").start();
        }
        engine.post(()->{
            if(g!=generation||current!=c)return;
            if(old!=null)listener.closed("Link switched");
            if(!hosting){
                lan.stop();
                scheduleRadioStop(g);
                if(!"Internet relay".equals(c.route))
                    engine.postDelayed(()->tryInternet(g,c,0),1500);
            }
            listener.opened("Nearby link","nearby");
        });
        try{
            while(g==generation&&current==c){
                String frame=c.frames.read();
                engine.post(()->{if(g==generation&&current==c)listener.frame(frame);});
            }
        }catch(Exception ignored){}
        finally{close(c.frames);engine.post(()->lost(g,c));}
    }
    private void lost(int g,Channel c){
        synchronized(this){if(g!=generation||current!=c)return;current=null;}
        if(!hosting&&c.key!=null)failures.put(c.key,now());
        writes.clear();listener.closed("Link lost; reconnecting");
        if(!hosting){searching=true;startSearch(g);resume(g);scheduleResume(g);}
    }
    private void scheduleResume(int g){
        int r=++retry;engine.postDelayed(()->{if(g==generation&&r==retry&&current==null&&token!=null){resume(g);if(current==null)scheduleResume(g);}},750);
    }
    private void resume(int g){
        if(g!=generation||hosting||token==null||current!=null||joining)return;
        List<Candidate> cs=all();String target=TlsChannel.hex(id);
        cs.removeIf(c->c.publicId!=null&&!c.publicId.equalsIgnoreCase(target));
        ArrayList<TransportPolicy.Option> opts=new ArrayList<>();
        for(Candidate c:cs)opts.add(new TransportPolicy.Option(c.key,c.route,failures.getOrDefault(c.key,-1L)));
        List<TransportPolicy.Option> ranked=TransportPolicy.rank(opts,now());
        if(ranked.isEmpty())return;
        String key=ranked.get(0).key;for(Candidate c:cs)if(c.key.equals(key)){join(c);return;}
    }
    /** Timeout recovery without discarding the authenticated match identity. */
    void recover(){
        Channel c=current;if(c!=null){close(c.frames);lost(generation,c);}
        else if(!hosting&&token!=null){searching=true;startSearch(generation);scheduleResume(generation);}
    }
    public void send(String frame){
        Channel c=current;int g=generation;if(c==null)return;
        Runnable task=()->{
            if(g!=generation||current!=c)return;
            try{c.frames.write(frame);}catch(IOException e){close(c.frames);engine.post(()->lost(g,c));}
        };
        boolean replace=frame.startsWith(Wire.pack("TIME")+".");
        if(!(replace?writes.offerLatest(g+":TIME",task):writes.offer(task))){
            close(c.frames);engine.post(()->lost(g,c));
        }
    }
}
