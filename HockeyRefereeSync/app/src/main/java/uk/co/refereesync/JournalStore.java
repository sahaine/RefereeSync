package uk.co.refereesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;

/** Single-writer, checksummed delta journal. Each record reconstructs the exact
 * persisted session, including lock ownership. Only a synced record may be acked.
 * Compaction atomically replaces the journal with one full checkpoint. */
public final class JournalStore {
    private static final int MAGIC=0x52534a32, MAX=1024*1024, COMPACT=64, LIMIT=256*1024;
    private final File dir,file;
    private byte[] previous=new byte[0];
    private int records=0;
    private boolean opened=false,damaged=false;
    public static final class Loaded {
        public final String value;public final boolean fallback;
        Loaded(String v,boolean f){value=v;fallback=f;}
    }
    public JournalStore(File dir){this.dir=dir;file=new File(dir,"session.journal");}
    private static byte[] hash(byte[] b)throws IOException{
        try{return MessageDigest.getInstance("SHA-256").digest(b);}
        catch(GeneralSecurityException e){throw new IOException(e);}
    }
    private static void text(DataOutputStream o,String s)throws IOException{
        byte[] b=s.getBytes(StandardCharsets.UTF_8);o.writeInt(b.length);o.write(b);
    }
    private static String text(DataInputStream in)throws IOException{
        int n=in.readInt();if(n<0||n>MAX)throw new IOException("Journal field length");
        byte[] b=new byte[n];in.readFully(b);return new String(b,StandardCharsets.UTF_8);
    }
    /** Normalise nested wire strings so appending an incident does not shift
     * base64 alignment across the entire stored match. Unknown values remain raw. */
    private static byte[] flatten(String value)throws IOException{
        try{
            String[] f=Wire.unpack(value);
            if((f.length!=7&&f.length!=8)||f[1].isEmpty())return raw(value);
            String[] m=Wire.unpack(f[1]);int count=Integer.parseInt(m[5]);
            if(count<0||count>MatchState.MAX_EDITS||m.length!=7+count)return raw(value);
            String[] j=f[2].isEmpty()?new String[0]:Wire.unpack(f[2]);
            if(j.length>MatchState.MAX_EDITS)return raw(value);
            ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(b);
            o.writeByte(1);text(o,m[0]);
            for(int i=0;i<count;i++)text(o,m[6+i]);o.writeInt(-1);
            text(o,m[1]);text(o,m[2]);text(o,m[3]);text(o,m[4]);text(o,m[6+count]);
            text(o,f[0]);for(String e:j)text(o,e);o.writeInt(-1);
            for(int i=3;i<7;i++)text(o,f[i]);
            if(f.length==8)text(o,f[7]);o.flush();
            byte[] result=b.toByteArray();
            if(!unflatten(result).equals(value))return raw(value);
            return result;
        }catch(RuntimeException ex){return raw(value);}
    }
    private static byte[] raw(String value)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(b);
        o.writeByte(0);text(o,value);o.flush();return b.toByteArray();
    }
    private static String unflatten(byte[] bytes)throws IOException{
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes));
        int type=in.readUnsignedByte();
        if(type==0)return text(in);
        if(type!=1)throw new IOException("Journal representation");
        String sid=text(in);java.util.ArrayList<String> edits=new java.util.ArrayList<>();
        while(true){
            in.mark(4);int n=in.readInt();if(n==-1)break;in.reset();
            if(edits.size()>=MatchState.MAX_EDITS)throw new IOException("Too many edits");
            edits.add(text(in));
        }
        String owner=text(in),epoch=text(in),elapsed=text(in),running=text(in),revision=text(in),role=text(in);
        java.util.ArrayList<String> journal=new java.util.ArrayList<>();
        while(true){
            in.mark(4);int n=in.readInt();if(n==-1)break;in.reset();
            if(journal.size()>=MatchState.MAX_EDITS)throw new IOException("Too many journal edits");
            journal.add(text(in));
        }
        String[] m=new String[7+edits.size()];
        m[0]=sid;m[1]=owner;m[2]=epoch;m[3]=elapsed;m[4]=running;m[5]=Integer.toString(edits.size());
        for(int i=0;i<edits.size();i++)m[6+i]=edits.get(i);
        m[6+edits.size()]=revision;
        String[] f=new String[8];f[0]=role;f[1]=Wire.pack(m);f[2]=Wire.pack(journal.toArray(new String[0]));
        for(int i=3;i<7;i++)f[i]=text(in);
        if(in.available()>0)f[7]=text(in);
        else f=java.util.Arrays.copyOf(f,7);
        if(in.available()!=0)throw new IOException("Trailing journal data");
        return Wire.pack(f);
    }
    private static byte[] record(byte[] base,byte[] next)throws IOException{
        int prefix=0,suffix=0;
        while(prefix<base.length&&prefix<next.length&&base[prefix]==next[prefix])prefix++;
        while(suffix<base.length-prefix&&suffix<next.length-prefix&&
              base[base.length-1-suffix]==next[next.length-1-suffix])suffix++;
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);
        out.writeInt(MAGIC);out.writeInt(prefix);out.writeInt(suffix);out.writeInt(next.length-prefix-suffix);
        out.write(next,prefix,next.length-prefix-suffix);out.write(hash(next));out.flush();return bytes.toByteArray();
    }
    private static byte[] readRecord(DataInputStream in,byte[] base)throws IOException{
        if(in.readInt()!=MAGIC)throw new IOException("Journal magic");
        int p=in.readInt(),s=in.readInt(),n=in.readInt();
        if(p<0||s<0||n<0||p>base.length||s>base.length-p||n>MAX-p-s)throw new IOException("Journal length");
        byte[] next=new byte[p+n+s];System.arraycopy(base,0,next,0,p);in.readFully(next,p,n);
        System.arraycopy(base,base.length-s,next,p+n,s);
        byte[] digest=new byte[32];in.readFully(digest);
        if(!MessageDigest.isEqual(digest,hash(next)))throw new IOException("Journal checksum");
        return next;
    }
    public synchronized Loaded load()throws IOException{
        previous=new byte[0];records=0;damaged=false;opened=true;
        if(!file.exists())return null;
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))){
            while(in.available()>0){
                try{previous=readRecord(in,previous);records++;}
                catch(IOException ex){damaged=true;break;}
            }
        }
        if(records==0)throw new IOException("No valid journal checkpoint");
        return new Loaded(unflatten(previous),damaged);
    }
    private void replace(byte[] bytes)throws IOException{
        File tmp=new File(dir,"session.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(bytes);out.flush();out.getFD().sync();}
        if(!tmp.renameTo(file))throw new IOException("Journal checkpoint rename");
        // Persist the directory entry where supported by the filesystem.
        try(java.nio.channels.FileChannel ch=java.nio.channels.FileChannel.open(dir.toPath(),java.nio.file.StandardOpenOption.READ)){ch.force(true);}
    }
    public synchronized void save(String value)throws IOException{
        if(!opened)load();
        if(damaged)throw new IOException("Damaged journal requires manual recovery");
        byte[] next=flatten(value);
        if(next.length<1||next.length>MAX)throw new IOException("Journal size");
        if(Arrays.equals(previous,next))return;
        if(!dir.exists()&&!dir.mkdirs())throw new IOException("Journal directory");
        byte[] patch=record(previous,next);
        if(records==0||records>=COMPACT||file.length()+patch.length>LIMIT){
            replace(record(new byte[0],next));records=1;
        }else{
            try(FileOutputStream out=new FileOutputStream(file,true)){out.write(patch);out.flush();out.getFD().sync();}
            catch(IOException ex){damaged=true;throw ex;}
            records++;
        }
        previous=next;
    }
}
