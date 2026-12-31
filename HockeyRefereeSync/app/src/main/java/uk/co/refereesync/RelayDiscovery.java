package uk.co.refereesync;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import org.json.*;

/** Foreground-only location discovery and bounded HTTPS requests. */
final class RelayDiscovery {
    static final String BASE=InternetLink.BASE;
    static String randomKey(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return TlsChannel.hex(b);}
    static String resumeKey(byte[] token){
        try{
            javax.crypto.Mac mac=javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(token,"HmacSHA256"));
            return TlsChannel.hex(mac.doFinal("RefereeSync relay admission v2".getBytes(StandardCharsets.US_ASCII)));
        }catch(java.security.GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    static JSONObject request(String path,JSONObject body)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(BASE+path).openConnection();
        c.setRequestMethod("POST");c.setConnectTimeout(4000);c.setReadTimeout(4000);
        c.setInstanceFollowRedirects(false);c.setDoOutput(true);
        byte[] data=body.toString().getBytes(StandardCharsets.UTF_8);
        c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(data.length);
        try{
            try(OutputStream o=c.getOutputStream()){o.write(data);}
            int status=c.getResponseCode();if(status<200||status>=300)throw new IOException("Relay request rejected "+status);
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){byte[] buf=new byte[512];int n;
                while((n=in.read(buf))!=-1){if(b.size()+n>32768)throw new IOException("Relay response too large");b.write(buf,0,n);}}
            return new JSONObject(b.toString("UTF-8"));
        }finally{c.disconnect();}
    }
    static JSONObject point(Location fix)throws Exception{
        return new JSONObject().put("lat",Math.round(fix.getLatitude()*10000)/10000d)
            .put("lon",Math.round(fix.getLongitude()*10000)/10000d);
    }
    static boolean usable(Location l){
        return l!=null&&l.hasAccuracy()&&l.getAccuracy()<=150&&
            SystemClock.elapsedRealtimeNanos()-l.getElapsedRealtimeNanos()>=0&&
            SystemClock.elapsedRealtimeNanos()-l.getElapsedRealtimeNanos()<120000000000L;
    }
    @SuppressLint("MissingPermission")
    static Runnable locate(Context context,Handler engine,java.util.function.Consumer<Location> done){
        LocationManager lm=(LocationManager)context.getSystemService(Context.LOCATION_SERVICE);
        if(lm==null){done.accept(null);return ()->{};}
        try{
            for(String p:Arrays.asList(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)){
                Location l=lm.getLastKnownLocation(p);if(usable(l)){done.accept(l);return ()->{};}
            }
            final boolean[] finished={false};
            LocationListener listener=new LocationListener(){
                public void onLocationChanged(Location l){
                    if(!finished[0]&&usable(l)){finished[0]=true;lm.removeUpdates(this);done.accept(l);}
                }
                public void onStatusChanged(String p,int s,Bundle b){}
                public void onProviderEnabled(String p){}
                public void onProviderDisabled(String p){}
            };
            boolean started=false;
            for(String p:Arrays.asList(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER))
                try{if(lm.isProviderEnabled(p)){lm.requestLocationUpdates(p,1000,0,listener,engine.getLooper());started=true;}}catch(RuntimeException ignored){}
            if(!started){done.accept(null);return ()->{};}
            Runnable cancel=()->{if(!finished[0]){finished[0]=true;try{lm.removeUpdates(listener);}catch(RuntimeException ignored){}}};
            engine.postDelayed(()->{if(!finished[0]){cancel.run();done.accept(null);}},12000);
            return cancel;
        }catch(RuntimeException e){done.accept(null);return ()->{};}
    }
}
