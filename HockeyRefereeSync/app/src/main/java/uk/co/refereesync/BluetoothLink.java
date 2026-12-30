package uk.co.refereesync;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;

/** Secure, paired Bluetooth Classic RFCOMM. Foreground prototype only. */
@SuppressLint("MissingPermission")
public final class BluetoothLink implements MatchTransport {
    public static final UUID SERVICE=UUID.fromString("89d1b785-9500-48f0-88d9-ef288da31540");
    private final BluetoothAdapter adapter;
    private final MatchTransport.Listener listener;
    private final Handler main;
    private final java.util.concurrent.atomic.AtomicInteger inbound=new java.util.concurrent.atomic.AtomicInteger();
    private final BoundedWriter writes=new BoundedWriter(128);
    private final StreamGuard streams=new StreamGuard();
    private volatile int generation=0;
    private volatile BluetoothServerSocket server;
    private volatile BluetoothSocket socket;
    private volatile DataOutputStream output;
    private volatile CompactFrames frames;
    private volatile long streamToken;
    public BluetoothLink(BluetoothAdapter adapter,MatchTransport.Listener listener){
        this(adapter,listener,new Handler(Looper.getMainLooper()));
    }
    public BluetoothLink(BluetoothAdapter adapter,MatchTransport.Listener listener,Handler callback){
        this.adapter=adapter;this.listener=listener;main=callback;
    }
    public int queueDepth(){return writes.depth();}
    public long queueHighWater(){return writes.highWater();}
    public long queueMaxAgeMs(){return writes.maxAgeMs();}
    public String name(){return "Bluetooth";}
    public synchronized void stop(){
        DiagLog.i("BT","stop generation="+generation);
        generation++;streams.invalidate();writes.clear();
        close(socket);close(server);socket=null;server=null;output=null;frames=null;
    }
    public void destroy(){stop();writes.close();}
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    private void post(int g,Runnable action){main.post(()->{if(g==generation)action.run();});}
    private void postStream(int g,long token,Runnable action){
        main.post(()->{if(g==generation&&streams.current(token))action.run();});
    }
    private void dispatchFrame(int g,long token,String frame)throws IOException{
        if(inbound.incrementAndGet()>128){inbound.decrementAndGet();throw new IOException("Inbound queue saturated");}
        if(!main.post(()->{try{if(g==generation&&streams.current(token))listener.frame(frame);}finally{inbound.decrementAndGet();}})){
            inbound.decrementAndGet();throw new IOException("Callback loop stopped");
        }
    }
    public synchronized void listen(){
        DiagLog.i("BT","listen requested");stop();final int g=generation;
        new Thread(()->{
            try{
                DiagLog.i("BT","RFCOMM listener starting");
                BluetoothServerSocket ss=adapter.listenUsingRfcommWithServiceRecord("Referee Sync Lab",SERVICE);
                synchronized(this){if(g!=generation){close(ss);return;}server=ss;}
                DiagLog.i("BT","RFCOMM listening");
                while(g==generation){
                    BluetoothSocket s=ss.accept();
                    DiagLog.i("BT","incoming socket accepted");
                    if(g!=generation){close(s);break;}
                    runSocket(g,s);
                }
            }catch(Exception e){DiagLog.e("BT","listen failed cause="+e.getClass().getSimpleName());post(g,()->listener.closed("Listen stopped: "+message(e)));}
        },"rfcomm-listen").start();
    }
    public synchronized void connect(BluetoothDevice device){
        DiagLog.i("BT","connect requested");stop();final int g=generation;
        new Thread(()->{
            long start=android.os.SystemClock.elapsedRealtime();
            BluetoothSocket s=null;
            try{
                s=device.createRfcommSocketToServiceRecord(SERVICE);
                synchronized(this){if(g!=generation){close(s);return;}socket=s;}
                s.connect();DiagLog.i("BT","connect completed ms="+(android.os.SystemClock.elapsedRealtime()-start));if(g!=generation){close(s);return;}runSocket(g,s);
            }catch(Exception e){DiagLog.e("BT","connect failed cause="+e.getClass().getSimpleName()+" ms="+(android.os.SystemClock.elapsedRealtime()-start));close(s);post(g,()->listener.closed("Connection failed: "+message(e)));}
        },"rfcomm-connect").start();
    }
    private void runSocket(int g,BluetoothSocket s){
        final long token;
        synchronized(this){if(g!=generation){close(s);return;}socket=s;streamToken=token=streams.begin(s);}
        try{
            DataInputStream in=new DataInputStream(s.getInputStream());
            DataOutputStream out=new DataOutputStream(s.getOutputStream());
            CompactFrames codec=new CompactFrames();
            synchronized(this){if(g!=generation||!streams.current(token)){close(s);return;}output=out;frames=codec;}
            BluetoothDevice d=s.getRemoteDevice();
            String name=d.getName()==null?d.getAddress():d.getName(), address=d.getAddress();
            DiagLog.i("BT","stream opened");
            postStream(g,token,()->listener.opened(name,address));
            while(g==generation){
                String msg=codec.read(in);
                if(msg.length()>60000)throw new IOException("Frame too large");
                DiagLog.i("BT","frame received decodedChars="+msg.length());
                dispatchFrame(g,token,msg);
            }
        }catch(Exception e){
            DiagLog.w("BT","stream ended cause="+e.getClass().getSimpleName());
            postStream(g,token,()->listener.closed("Link lost: "+message(e)));
        }finally{
            close(s);streams.clear(token);
            synchronized(this){if(socket==s){socket=null;output=null;frames=null;}}
        }
    }
    public void send(String frame){
        final int g=generation; final DataOutputStream out=output;final CompactFrames codec=frames;final long token=streamToken;
        if(out==null||codec==null)return;
        if(frame.length()>60000){post(g,()->listener.closed("Message too large"));return;}
        Runnable write=()->{
            try{
                if(g!=generation||out!=output||!streams.current(token))return;
                long start=android.os.SystemClock.elapsedRealtime();
                int size; synchronized(out){size=codec.write(out,frame);}
                DiagLog.i("BT","frame sent bytes="+size+" writeMs="+(android.os.SystemClock.elapsedRealtime()-start));
            }catch(Exception e){
                DiagLog.e("BT","write failed cause="+e.getClass().getSimpleName());
                if(g!=generation||!streams.current(token))return;
                streams.closeIfCurrent(token);postStream(g,token,()->listener.closed("Send failed: "+message(e)));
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
    private static String message(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
}
