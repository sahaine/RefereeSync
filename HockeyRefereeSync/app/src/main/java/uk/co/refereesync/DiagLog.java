package uk.co.refereesync;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Bounded local diagnostics. Never log payloads, Bluetooth addresses, names or credentials. */
public final class DiagLog {
    private static final int MAX=256*1024, FILES=4;
    private static File dir;
    private static final java.util.concurrent.ThreadPoolExecutor writer=new java.util.concurrent.ThreadPoolExecutor(
        1,1,0,java.util.concurrent.TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<Runnable>(256),
        r->{Thread t=new Thread(r,"diagnostic-writer");t.setDaemon(true);return t;});
    private static final java.util.concurrent.atomic.AtomicLong dropped=new java.util.concurrent.atomic.AtomicLong();
    private static String device="unknown", run=UUID.randomUUID().toString().substring(0,8);
    private static long seq=0, started=SystemClock.elapsedRealtime();
    private static final SimpleDateFormat UTC=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",Locale.US);
    static { UTC.setTimeZone(TimeZone.getTimeZone("UTC")); }
    private DiagLog(){}
    public static synchronized void init(Context c){
        if(dir!=null)return;
        dir=new File(c.getApplicationContext().getFilesDir(),"diagnostics");
        if(!dir.exists()&&!dir.mkdirs()){dir=null;return;}
        android.content.SharedPreferences p=c.getSharedPreferences("diagnostic-id",Context.MODE_PRIVATE);
        device=p.getString("id","");
        if(device.isEmpty()){device=UUID.randomUUID().toString().substring(0,8);p.edit().putString("id",device).commit();}
        i("APP","start version=1.7-field-tests sdk="+Build.VERSION.SDK_INT+" model="+safe(Build.MANUFACTURER)+"-"+safe(Build.MODEL));
    }
    private static String safe(String s){return s==null?"-":s.replaceAll("[^A-Za-z0-9_.-]","_").substring(0,Math.min(64,s.length()));}
    private static File file(int n){return new File(dir,"trace-"+n+".log");}
    public static void i(String area,String message){write("INFO",area,message);}
    public static void w(String area,String message){write("WARN",area,message);}
    public static void e(String area,String message){write("ERROR",area,message);}
    private static void write(String level,String area,String message){
        try{writer.execute(()->writeNow(level,area,message));}
        catch(java.util.concurrent.RejectedExecutionException e){dropped.incrementAndGet();}
    }
    private static void flush(){
        java.util.concurrent.FutureTask<Void> barrier=new java.util.concurrent.FutureTask<>(()->null);
        try{
            writer.prestartCoreThread();
            if(writer.getQueue().offer(barrier,2,java.util.concurrent.TimeUnit.SECONDS))
                barrier.get(2,java.util.concurrent.TimeUnit.SECONDS);
        }catch(Exception ignored){}
    }
    private static synchronized void writeNow(String level,String area,String message){
        if(dir==null)return;
        String msg=message==null?"-":message.replace('\n',' ').replace('\r',' ').replace('\t',' ');
        if(msg.length()>1200)msg=msg.substring(0,1200)+"…";
        String line=UTC.format(new Date())+" dev="+device+" run="+run+" seq="+(++seq)
            +" monoMs="+(SystemClock.elapsedRealtime()-started)+" "+level+" "+safe(area)+" "+msg+"\n";
        byte[] bytes=line.getBytes(StandardCharsets.UTF_8);
        try{
            File current=file(0);
            if(current.length()+bytes.length>MAX){
                if(file(FILES-1).exists())file(FILES-1).delete();
                for(int n=FILES-2;n>=0;n--)if(file(n).exists())file(n).renameTo(file(n+1));
            }
            try(FileOutputStream out=new FileOutputStream(current,true)){out.write(bytes);}
        }catch(IOException ignored){android.util.Log.w("RefereeSync","Diagnostic file unavailable");}
    }
    public static String snapshot(){
        flush();return snapshotNow();
    }
    private static synchronized String snapshotNow(){
        StringBuilder b=new StringBuilder("# Referee Sync Lab 1.7-field-tests diagnostics\n# Device "+device+
            " | Android API "+Build.VERSION.SDK_INT+" | "+safe(Build.MANUFACTURER)+" "+safe(Build.MODEL)+
            "\n# UTC timestamps; monoMs is per process, not comparable between phones.\n");
        b.append("# Dropped log entries: ").append(dropped.get()).append('\n');
        if(dir==null)return b.append("# Log storage unavailable\n").toString();
        for(int n=FILES-1;n>=0;n--){
            File f=file(n);if(!f.exists())continue;
            try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))){
                String line;while((line=in.readLine())!=null)b.append(line).append('\n');
            }catch(IOException ex){b.append("# Unable to read segment ").append(n).append('\n');}
        }
        return b.toString();
    }
    public static String recent(boolean warningsOnly){
        String[] lines=snapshot().split("\n");ArrayDeque<String> q=new ArrayDeque<>();
        for(String l:lines){
            if(warningsOnly&&!l.contains(" WARN ")&&!l.contains(" ERROR "))continue;
            q.add(l);if(q.size()>350)q.remove();
        }
        StringBuilder b=new StringBuilder();for(String l:q)b.append(l).append('\n');
        return b.length()==0?"No matching log entries.":b.toString();
    }
    public static void clear(){
        flush();clearNow();
    }
    private static synchronized void clearNow(){
        if(dir==null)return;for(int n=0;n<FILES;n++)file(n).delete();
        i("LOG","cleared by user");
    }
    /** A bounded diagnostic excerpt for an explicitly shared field report.
     * Only protocol/nearby events are included, not raw transport exceptions. */
    public static String fieldExcerpt(String report){
        ArrayDeque<String> lines=new ArrayDeque<>();
        String marker="Started UTC: ";int at=report.indexOf(marker);
        if(at<0)return "\n# No field-test start time; protocol logs omitted.\n";
        String since=report.substring(at+marker.length(),at+marker.length()+24);
        for(String line:snapshot().split("\n")){
            if(line.length()<24||line.substring(0,24).compareTo(since)<0)continue;
            if(!(line.contains(" SESSION ")||line.contains(" NEARBY ")))continue;
            line=line.replaceAll("dev=[a-z0-9]+ run=[a-z0-9]+","device/run redacted")
                .replaceAll("(?i)\\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\\b","[redacted]")
                .replaceAll("\\b(?:[0-9]{1,3}\\.){3}[0-9]{1,3}\\b","[redacted]")
                .replaceAll("(?i)\\b[0-9a-f]{12,}\\b","[redacted]")
                .replaceAll("(?i)id=[a-z0-9-]+","id=[redacted]");
            lines.addLast(line);if(lines.size()>150)lines.removeFirst();
        }
        StringBuilder b=new StringBuilder("\n# Recent protocol and nearby events (redacted)\n");
        for(String l:lines)b.append(l).append('\n');return b.toString();
    }
    public static File exportText(Context c,String content)throws IOException{
        File outDir=new File(c.getCacheDir(),"log-exports");
        if(!outDir.exists()&&!outDir.mkdirs())throw new IOException("Cannot create export");
        File[] old=outDir.listFiles();if(old!=null)for(File f:old)if(System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();
        File f=new File(outDir,"referee-sync-"+UUID.randomUUID()+".txt");
        try(FileOutputStream out=new FileOutputStream(f)){out.write(content.getBytes(StandardCharsets.UTF_8));}
        return f;
    }
    public static File exportFile(Context c)throws IOException{
        File outDir=new File(c.getCacheDir(),"log-exports");if(!outDir.exists()&&!outDir.mkdirs())throw new IOException("Cannot create export");
        File[] old=outDir.listFiles();if(old!=null)for(File f:old)if(System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();
        File f=new File(outDir,"referee-sync-"+UUID.randomUUID()+".txt");
        try(FileOutputStream out=new FileOutputStream(f)){out.write(snapshot().getBytes(StandardCharsets.UTF_8));}
        return f;
    }
}
