package uk.co.refereesync;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.*;
import android.os.*;
import java.util.*;

/** Discovery only. Device names and SDP records are not authentication. */
@SuppressLint("MissingPermission")
final class NearbyRadio {
    static final UUID SERVICE=UUID.fromString("ef8c4e32-127a-47ae-90cd-3ba8f35c9c41");
    private final Context ctx;private final Handler handler;private final BluetoothAdapter adapter;
    private final Runnable changed;
    private final Map<String,BluetoothDevice> devices=new TreeMap<>();
    private boolean registered,searching;
    NearbyRadio(Context c,Handler h,Runnable changed){
        ctx=c.getApplicationContext();handler=h;this.changed=changed;
        adapter=BluetoothAdapter.getDefaultAdapter();
    }
    BluetoothAdapter adapter(){return adapter;}
    private void inspect(BluetoothDevice d,ParcelUuid[] uuids){
        if(d==null||uuids==null)return;
        for(ParcelUuid u:uuids)if(u!=null&&SERVICE.equals(u.getUuid())){
            devices.put(d.getAddress(),d);changed.run();return;
        }
    }
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            BluetoothDevice d=i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            String a=i.getAction();
            if(BluetoothDevice.ACTION_FOUND.equals(a)&&d!=null){
                try{inspect(d,d.getUuids());d.fetchUuidsWithSdp();}catch(SecurityException ignored){}
            }else if(BluetoothDevice.ACTION_UUID.equals(a)){
                Parcelable[] raw=i.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID);
                if(raw!=null){ArrayList<ParcelUuid> us=new ArrayList<>();
                    for(Parcelable p:raw)if(p instanceof ParcelUuid)us.add((ParcelUuid)p);
                    inspect(d,us.toArray(new ParcelUuid[0]));
                }
            }else if(BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)&&searching){
                handler.removeCallbacks(rescan);handler.postDelayed(rescan,12000);
            }
        }
    };
    private final Runnable rescan=()->scan();
    boolean available(){
        try{return adapter!=null&&adapter.isEnabled();}catch(SecurityException e){return false;}
    }
    void search(){
        stop();if(!available())return;
        try{
            IntentFilter f=new IntentFilter();f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothDevice.ACTION_UUID);f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            if(Build.VERSION.SDK_INT>=33)ctx.registerReceiver(receiver,f,null,handler,Context.RECEIVER_EXPORTED);
            else ctx.registerReceiver(receiver,f,null,handler);
            registered=true;searching=true;
            for(BluetoothDevice d:adapter.getBondedDevices())inspect(d,d.getUuids());
            scan();
        }catch(RuntimeException e){DiagLog.w("NEARBY","Radio discovery unavailable");stop();}
    }
    private void scan(){
        if(!searching||!available())return;
        try{if(!adapter.isDiscovering())adapter.startDiscovery();}catch(SecurityException ignored){}
    }
    List<BluetoothDevice> devices(){return new ArrayList<>(devices.values());}
    void stop(){
        boolean owned=searching;searching=false;handler.removeCallbacks(rescan);
        if(registered){try{ctx.unregisterReceiver(receiver);}catch(RuntimeException ignored){}registered=false;}
        try{if(owned&&adapter!=null&&adapter.isDiscovering())adapter.cancelDiscovery();}catch(SecurityException ignored){}
        devices.clear();
    }
    void cancelScan(){try{if(adapter!=null&&adapter.isDiscovering())adapter.cancelDiscovery();}catch(SecurityException ignored){}}
}
