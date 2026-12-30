import uk.co.refereesync.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class ArchitectureTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void journal()throws Exception{
        Path dir=Files.createTempDirectory("referee-journal");
        try{
            JournalStore s=new JournalStore(dir.toFile());check(s.load()==null,"empty");
            String value="initial";s.save(value);
            for(int i=0;i<150;i++){
                value+=" event"+i+" 🔥";s.save(value);
                JournalStore.Loaded r=new JournalStore(dir.toFile()).load();
                check(!r.fallback&&r.value.equals(value),"roundtrip "+i);
            }
            Session match=new Session(true,()->1234L,x->{},()->{});
            for(int i=0;i<30;i++){
                match.edit(i%2==0?"GOAL":"GREEN","A","");
                String saved=match.save();s.save(saved);
                check(new JournalStore(dir.toFile()).load().value.equals(saved),"structured session roundtrip "+i);
            }
            value=match.save();s.save(value);
            Path f=dir.resolve("session.journal");byte[] good=Files.readAllBytes(f);
            Files.write(f,Arrays.copyOf(good,good.length-1));
            JournalStore broken=new JournalStore(dir.toFile());JournalStore.Loaded old=broken.load();
            check(old.fallback&&!old.value.equals(value),"partial tail quarantined");
            try{broken.save("unsafe");throw new AssertionError("overwrote damaged journal");}catch(IOException expected){}
            Files.write(f,good);
            byte[] changed=good.clone();changed[changed.length-1]^=1;Files.write(f,changed);
            check(new JournalStore(dir.toFile()).load().fallback,"checksum");
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir)){paths.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});}}
    }
    static void queue()throws Exception{
        BoundedWriter w=new BoundedWriter(2);CountDownLatch start=new CountDownLatch(1),release=new CountDownLatch(1),done=new CountDownLatch(2);
        List<String> seen=Collections.synchronizedList(new ArrayList<>());
        try{
            check(w.offer(()->{start.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}),"start");
            check(start.await(2,TimeUnit.SECONDS),"worker");
            check(w.offerLatest("clock",()->seen.add("old")),"clock queued");
            check(w.offerLatest("clock",()->{seen.add("new");done.countDown();}),"coalesced");
            check(w.offer(()->{seen.add("goal");done.countDown();}),"goal queued");
            check(!w.offer(()->seen.add("lost")),"overflow must fail");
            release.countDown();check(done.await(2,TimeUnit.SECONDS),"drain");
            check(seen.equals(Arrays.asList("new","goal")),"FIFO/coalescing "+seen);
            check(w.highWater()<=2,"bound");
        }finally{release.countDown();w.close();}
    }
    public static void main(String[] a)throws Exception{
        journal();queue();System.out.println("PASS: journal checkpoint/compaction, torn tail, checksum, bounded queue, FIFO and clock coalescing");
    }
}
