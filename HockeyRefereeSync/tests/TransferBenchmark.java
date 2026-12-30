import uk.co.refereesync.*;
import java.util.*;
import java.util.function.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

public class TransferBenchmark {
    static class Pair {
        ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
        Session h=new Session(true,()->1000L,hc::add,()->{}),c=new Session(false,()->1000L,ch::add,()->{});
        void pump(){
            int n=0;while(!hc.isEmpty()||!ch.isEmpty()){
                if(++n>1000)throw new AssertionError("loop");
                if(!hc.isEmpty())c.receive(hc.remove());
                if(!ch.isEmpty())h.receive(ch.remove());
            }
        }
    }
    public static void main(String[] args)throws Exception{
        Pair p=new Pair();p.h.connected();p.c.connected();p.pump();
        for(int i=0;i<99;i++){p.h.edit("GREEN","A","");p.pump();}
        p.h.disconnected();p.c.disconnected();p.h.edit("GOAL","B","");
        int full=PacketCodec.encode(Wire.pack("STATE",p.h.state.encode())).length+2;
        p.h.connected();p.c.connected();String hello=p.ch.remove();p.h.receive(hello);
        String patch=p.hc.remove();if(!Wire.unpack(patch)[0].equals("PATCH"))throw new AssertionError("no patch");
        int delta=PacketCodec.encode(patch).length+2,request=PacketCodec.encode(hello).length+2;
        p.c.receive(patch);
        if(p.c.state.score("B")!=1)throw new AssertionError("patch lost goal");
        System.out.println("Reconnect with 100 incidents, 1 missing: full STATE="+full+" bytes; PATCH="+delta+
            " bytes; HELLO="+request+" bytes. Application frames only, excludes TLS/radio overhead.");
        Path dir=Files.createTempDirectory("referee-bench");
        try{
            JournalStore store=new JournalStore(dir.toFile());long fullBytes=0,journalBytes=0,last=0;
            Session s=new Session(true,()->1000L,x->{},()->{});
            for(int i=0;i<=100;i++){
                if(i>0)s.edit("GREEN","A","");
                String value=s.save();fullBytes+=value.getBytes(StandardCharsets.UTF_8).length;store.save(value);
                long size=Files.size(dir.resolve("session.journal"));
                journalBytes+=size>=last?size-last:size;last=size;
            }
            System.out.println("101 paused-clock saves: full serialized bytes="+fullBytes+
                "; journal/checkpoint bytes written="+journalBytes+" (excludes filesystem overhead/fsync).");
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){paths.sorted(Comparator.reverseOrder()).forEach(x->{try{Files.delete(x);}catch(Exception ignored){}});}}
    }
}
