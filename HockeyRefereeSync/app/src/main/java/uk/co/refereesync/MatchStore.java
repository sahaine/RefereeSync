package uk.co.refereesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;

/** Two alternating checksummed snapshots. Never overwrite the last valid slot
 * until a new complete file has been synced and renamed. Single process only. */
public final class MatchStore {
    private static final int MAGIC=0x52534a31, MAX=1024*1024;
    private final File dir;
    public static final class Loaded {
        public final String value;public final boolean fallback;
        Loaded(String v,boolean f){value=v;fallback=f;}
    }
    private static final class Slot {
        long generation;String value;boolean exists,valid;
    }
    public MatchStore(File dir){this.dir=dir;}
    private File file(int n){return new File(dir,"match-"+n+".bin");}
    private static byte[] hash(byte[] b)throws IOException{
        try{return MessageDigest.getInstance("SHA-256").digest(b);}
        catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private Slot read(int n){
        Slot s=new Slot();File f=file(n);s.exists=f.exists();if(!s.exists)return s;
        try(DataInputStream i=new DataInputStream(new FileInputStream(f))){
            if(i.readInt()!=MAGIC)return s;
            long generation=i.readLong();int len=i.readInt();
            if(generation<1||len<1||len>MAX)return s;
            byte[] data=new byte[len],digest=new byte[32];i.readFully(data);i.readFully(digest);
            if(i.read()!=-1||!MessageDigest.isEqual(digest,hash(envelope(generation,data))))return s;
            s.generation=generation;s.value=new String(data,StandardCharsets.UTF_8);s.valid=true;
        }catch(IOException ignored){}
        return s;
    }
    private static byte[] envelope(long gen,byte[] data)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(b);
        o.writeInt(MAGIC);o.writeLong(gen);o.writeInt(data.length);o.write(data);o.flush();return b.toByteArray();
    }
    public synchronized Loaded load()throws IOException{
        Slot a=read(0),b=read(1);
        if(!a.valid&&!b.valid){
            if(a.exists||b.exists)throw new IOException("Both match snapshots are damaged");
            return null;
        }
        Slot best=!b.valid||(a.valid&&a.generation>=b.generation)?a:b;
        return new Loaded(best.value,(a.exists&&!a.valid)||(b.exists&&!b.valid));
    }
    public synchronized void save(String value)throws IOException{
        Slot a=read(0),b=read(1);
        if(!a.valid&&!b.valid&&(a.exists||b.exists))throw new IOException("Match snapshots damaged");
        long gen=Math.max(a.generation,b.generation)+1;
        if(gen<1)throw new IOException("Generation exhausted");
        int target=!a.valid?0:!b.valid?1:a.generation<=b.generation?0:1;
        byte[] data=value.getBytes(StandardCharsets.UTF_8);
        if(data.length<1||data.length>MAX)throw new IOException("Snapshot size");
        if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create match directory");
        byte[] body=envelope(gen,data);File tmp=new File(dir,"match.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){
            out.write(body);out.write(hash(body));out.flush();out.getFD().sync();
        }
        if(!tmp.renameTo(file(target)))throw new IOException("Cannot commit match snapshot");
    }
}
