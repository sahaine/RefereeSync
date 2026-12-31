import uk.co.refereesync.*;
import java.util.*;
import java.util.function.*;

public class ProtocolTest {
    static long time=1000;
    static final LongSupplier NOW=()->time;
    static class Pair {
        ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
        Session h=new Session(true,NOW,hc::add,()->{});
        Session c=new Session(false,NOW,ch::add,()->{});
        void connect(){h.connected();c.connected();pump();}
        void pump(){
            for(int n=0;n<1000;n++){
                if(!hc.isEmpty())c.receive(hc.remove());
                else if(!ch.isEmpty())h.receive(ch.remove());
                else {check(!(h.canEdit()&&c.canEdit()),"dual owner");return;}
                check(!(h.canEdit()&&c.canEdit()),"dual owner during transfer");
            }
            throw new AssertionError("Protocol did not settle");
        }
        void drop(){hc.clear();ch.clear();h.disconnected();c.disconnected();}
    }
    static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    public static void main(String[] args){
        check(Arrays.equals(Wire.unpack(Wire.pack("","x","","end","")),new String[]{"","x","","end",""}),"wire empty fields");
        Pair p=new Pair();p.connect();
        check(p.h.canEdit()&&!p.c.canEdit(),"initial host");
        p.h.toggleClock();time+=5000;p.h.edit("GOAL","A","");p.pump();
        check(p.h.state.score("A")==1&&p.c.state.score("A")==1,"host goal sync");
        p.c.edit("YELLOW","B","");p.pump();
        check(p.c.canEdit()&&!p.h.canEdit(),"guest acquisition");
        check(p.h.state.incidents().size()==2&&p.c.state.incidents().size()==2,"guest edit sync");
        p.drop();
        p.c.edit("GOAL","B","");
        check(p.c.canEdit()&&!p.h.canEdit()&&p.c.pendingCount()==1,"offline guest owner");
        p.connect();
        check(p.h.state.score("B")==1&&p.c.pendingCount()==0,"offline replay");
        p.h.edit("GREEN","A","");p.pump();
        check(p.h.canEdit()&&!p.c.canEdit(),"host reacquisition");
        check(p.h.state.incidents().size()==4&&p.c.state.incidents().size()==4,"revoke and edit");
        String last="";for(MatchState.Edit e:p.h.state.incidents().values())last=e.id;
        p.c.edit("REMOVE","A",last);p.pump();
        check(p.c.canEdit()&&p.h.state.incidents().size()==3,"undo transfer");
        check(p.h.state.elapsed()>=5000,"clock elapsed");
        p.c.toggleClock();p.pump();check(!p.h.state.running&&!p.c.state.running,"guest clock pause");
        p.c.toggleClock();p.pump();check(p.h.state.running&&p.c.state.running,"guest clock start");
        p.h.toggleClock();p.pump();check(!p.h.state.running&&!p.c.state.running,"host clock pause");

        Pair q=new Pair();q.connect();
        q.c.edit("GOAL","A","");
        q.h.receive(q.ch.remove()); // OFFER queued, not delivered
        q.drop();
        check(q.h.canEdit()&&!q.c.canEdit(),"lost offer retains host");
        q.connect();check(q.h.canEdit()&&!q.c.canEdit(),"reconnect after offer");

        Pair r=new Pair();r.connect();
        r.c.edit("GOAL","A","");
        r.h.receive(r.ch.remove());r.c.receive(r.hc.remove());r.h.receive(r.ch.remove());
        // Host committed but final STATE is lost.
        r.drop();check(!r.h.canEdit()&&!r.c.canEdit(),"lost grant no dual owner");
        r.connect();check(!r.h.canEdit()&&r.c.canEdit(),"recover committed grant");
        check(r.c.reviewIntent()!=null,"interrupted tap retained");r.c.discardReview();
        r.drop();r.c.edit("GOAL","B","");
        String saved=r.c.save();
        Session restored=new Session(false,NOW,r.ch::add,()->{});restored.restore(saved);
        r.c=restored;check(r.c.canEdit()&&r.c.pendingCount()==1,"restore pending journal");
        r.connect();check(r.h.state.score("B")==1&&r.c.pendingCount()==0,"restore replay");

        r.h.edit("RED","A",""); // REVOKE
        r.c.receive(r.hc.remove()); // RELEASED lost
        r.drop();check(!r.h.canEdit()&&!r.c.canEdit(),"lost release freezes both");
        r.connect();check(r.h.canEdit()&&!r.c.canEdit(),"recover release");
        System.out.println("PASS: codec, sync, exclusive transfer, offline replay, undo, clock, lost messages, restore");
    }
}
