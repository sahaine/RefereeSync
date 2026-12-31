package uk.co.refereesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Private, durable copies made before an explicit local end. No automatic purge. */
final class MatchArchive {
    private final File dir;
    MatchArchive(File dir){this.dir=dir;}
    File[] list(){
        File[] files=dir.listFiles((d,n)->n.endsWith(".match"));
        if(files==null)return new File[0];
        java.util.Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        return files;
    }
    MatchState read(File file,java.util.function.LongSupplier clock)throws IOException{
        if(!file.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())||
           !file.getName().endsWith(".match")||file.length()>4*1024*1024)throw new IOException("Invalid archive");
        try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(file),StandardCharsets.UTF_8))){
            StringBuilder b=new StringBuilder();char[] buf=new char[4096];int n;
            while((n=in.read(buf))!=-1){b.append(buf,0,n);if(b.length()>4*1024*1024)throw new IOException("Archive too large");}
            return MatchState.decode(b.toString(),clock);
        }catch(RuntimeException e){throw new IOException("Invalid archive",e);}
    }
    File save(MatchState state)throws IOException{
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Archive directory unavailable");
        String name=UUID.randomUUID().toString();
        File tmp=new File(dir,name+".tmp"),out=new File(dir,name+".match");
        try{
            try(FileOutputStream f=new FileOutputStream(tmp)){
                f.write(state.encode().getBytes(StandardCharsets.UTF_8));f.getFD().sync();
            }
            if(!tmp.renameTo(out))throw new IOException("Archive commit failed");
            return out;
        }finally{if(tmp.exists())tmp.delete();}
    }
}
