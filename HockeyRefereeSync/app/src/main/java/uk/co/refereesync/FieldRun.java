package uk.co.refereesync;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Local guided field-test evidence. No addresses, linking codes or match IDs. */
final class FieldRun {
    static final String[] TITLES={"Link both phones","Verify goals on both phones",
        "Verify the local route","Force the radio route","Restore the local route",
        "Disconnect both routes","Restore both routes"};
    static final String[] STEPS={
        "Use a disposable test match. Start on one phone, find it on the other, compare the six-digit code and accept on both.",
        "Pause the clock. Record a Home goal on one phone and an Away goal on the other. Check both scores agree on both phones.",
        "With both routes enabled, check the phones are on the same Wi-Fi network. Wait for the report to show the local route ready.",
        "On the joining phone, turn Wi-Fi off in Quick Settings. Leave Bluetooth on. Return here and wait for the radio route to become ready.",
        "On the joining phone, turn Wi-Fi back on, then turn Bluetooth off. Wait for the local route to become ready.",
        "On the joining phone, turn both Wi-Fi and Bluetooth off. Wait at least 5 seconds. Check it shows disconnected; only the last confirmed master should retain control.",
        "Restore Wi-Fi and Bluetooth on the joining phone. Wait for reconnection. Compare scores and check any pending edits are resolved on both phones."
    };
    static final String[] ROUTES={"None","Local network","Nearby radio"};
    static final class Sample {
        final boolean connected,ready,editable,host;
        final int a,b,pending,route;final long revision,confirmed;
        Sample(boolean c,boolean r,boolean e,boolean h,int a,int b,long rev,int p,int route,long ack){
            connected=c;ready=r;editable=e;host=h;this.a=a;this.b=b;revision=rev;pending=p;this.route=route;confirmed=ack;
        }
        String signature(){return "connected="+connected+" ready="+ready+" editable="+editable+
            " role="+(host?"host":"guest")+" route="+ROUTES[route]+" score="+a+":"+b+
            " revision="+revision+" pending="+pending+" peerConfirmed="+confirmed;}
    }
    int step=-1,baseA,baseB,baseRoute;long baseRevision,offlineSince=-1,startedAt;
    boolean offlineObserved;
    private String last="";
    private final String[] results=new String[TITLES.length];
    private final ArrayDeque<String> events=new ArrayDeque<>();
    FieldRun(){Arrays.fill(results,"NOT RUN");}
    boolean active(){return step>=0&&step<TITLES.length;}
    void start(Sample s,long wall){
        step=0;startedAt=wall;Arrays.fill(results,"NOT RUN");events.clear();last="";
        offlineSince=-1;offlineObserved=false;
        baseline(s);event(wall,"START");last=s.signature();event(wall,"step=0 "+last);
    }
    private void baseline(Sample s){baseA=s.a;baseB=s.b;baseRevision=s.revision;baseRoute=s.route;offlineSince=-1;}
    private static String stamp(long wall){
        SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));return f.format(new Date(wall));
    }
    private void event(long wall,String s){events.addLast(stamp(wall)+" "+s);while(events.size()>250)events.removeFirst();}
    boolean sample(Sample s,long wall,long mono){
        if(!active())return false;
        boolean changed=false;String sig=s.signature();
        if(!sig.equals(last)){last=sig;event(wall,"step="+step+" "+sig);changed=true;}
        if(step==5){
            if(!s.connected&&!s.ready){
                if(offlineSince<0)offlineSince=mono;
                if(mono-offlineSince>=5000&&!offlineObserved){
                    offlineObserved=true;event(wall,"Offline for at least 5 seconds");changed=true;
                }
            }else offlineSince=-1;
        }
        return changed;
    }
    boolean canPass(Sample s){
        switch(step){
            case 0:return s.connected&&s.ready&&s.route!=0;
            case 1:return s.connected&&s.ready&&s.pending==0&&s.a>baseA&&s.b>baseB&&
                (!s.host||s.confirmed>=s.revision);
            case 2:return s.connected&&s.ready&&s.route==1;
            case 3:return baseRoute==1&&s.connected&&s.ready&&s.route==2;
            case 4:return baseRoute==2&&s.connected&&s.ready&&s.route==1;
            case 5:return offlineObserved&&!s.connected&&!s.ready;
            case 6:return offlineObserved&&s.connected&&s.ready&&s.pending==0&&s.revision>=baseRevision;
            default:return false;
        }
    }
    boolean advance(Sample s,boolean skip,long wall){
        if(!active()||(!skip&&!canPass(s)))return false;
        results[step]=skip?"NOT VERIFIED":"PASS + OPERATOR CONFIRMATION";
        event(wall,"step="+step+" "+results[step]);step++;
        if(active()){
            baseline(s);last=s.signature();event(wall,"step="+step+" "+last);
        }return true;
    }
    String report(Sample s){
        StringBuilder b=new StringBuilder("# RefereeSync physical test report\n");
        b.append("Version: 1.7 field tests\n");
        if(startedAt>0)b.append("Started UTC: ").append(stamp(startedAt)).append("\n");
        b.append("Route and state are observed locally. Compare reports from both phones.\n");
        b.append("Progress: ").append(step<0?"Not started":Math.min(step,TITLES.length)+"/"+TITLES.length).append("\n");
        for(int i=0;i<TITLES.length;i++)b.append(i+1).append(". ").append(TITLES[i]).append(": ").append(results[i]).append('\n');
        b.append("Current: ").append(s.signature()).append("\n\n# Test timeline (UTC)\n");
        for(String e:events)b.append(e).append('\n');
        return b.toString();
    }
    String encode(){
        try{
            ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(b);
            o.writeInt(2);o.writeLong(startedAt);o.writeInt(step);o.writeInt(baseA);o.writeInt(baseB);o.writeInt(baseRoute);
            o.writeLong(baseRevision);o.writeBoolean(offlineObserved);
            for(String r:results)o.writeUTF(r);
            o.writeInt(events.size());for(String e:events)o.writeUTF(e);
            return Base64.getEncoder().encodeToString(b.toByteArray());
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    void restore(String data){
        if(data==null||data.isEmpty())return;
        try{
            DataInputStream i=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data)));
            if(i.readInt()!=2)throw new IOException();
            long start=i.readLong();int st=i.readInt();if(st<0||st>TITLES.length)throw new IOException();
            int a=i.readInt(),b=i.readInt(),route=i.readInt();long rev=i.readLong();boolean off=i.readBoolean();
            String[] r=new String[TITLES.length];for(int n=0;n<r.length;n++)r[n]=i.readUTF();
            int count=i.readInt();if(count<0||count>250)throw new IOException();
            ArrayDeque<String> e=new ArrayDeque<>();for(int n=0;n<count;n++)e.add(i.readUTF());
            step=st;startedAt=start;baseA=a;baseB=b;baseRoute=route;baseRevision=rev;offlineObserved=off;
            System.arraycopy(r,0,results,0,r.length);events.clear();events.addAll(e);
            last="";offlineSince=-1;
            if(active()){offlineObserved=false;event(System.currentTimeMillis(),"Process restarted; current step must be reverified");}
        }catch(Exception ignored){step=-1;events.clear();Arrays.fill(results,"NOT RUN");}
    }
    static final class View {
        final int step;final boolean pass;final String title,instructions,status;
        View(FieldRun f,Sample s){
            step=f.step;pass=f.canPass(s);
            title=f.active()?TITLES[step]:step<0?"Physical test":"Physical tests complete";
            instructions=f.active()?STEPS[step]:"Share the report from each phone after the test.";
            status="Link: "+(s.connected?(s.ready?"Ready":"Syncing"):"Disconnected")+
                " · "+ROUTES[s.route]+"\nScore "+s.a+":"+s.b+" · revision "+s.revision+
                " · pending "+s.pending;
        }
    }
}
