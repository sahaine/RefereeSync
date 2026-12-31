import uk.co.refereesync.*;
import java.util.*;
public final class TimelineCornerTest {
 static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
 public static void main(String[] args)throws Exception{
  check(Arrays.equals(MatchState.formatPresets(),new String[]{"4x10","4x15","2x20","2x30","2x35"}),"format presets");
  check(MatchState.teamMark("A").equals("H")&&MatchState.teamMark("B").equals("A"),"home/away display marks");
  long[] mono={1000},wall={1700000000000L};
  ArrayDeque<String> hc=new ArrayDeque<>(),ch=new ArrayDeque<>();
  Session h=new Session(true,()->mono[0],hc::add,()->{},s->{},()->wall[0]);
  Session c=new Session(false,()->mono[0],ch::add,()->{},s->{},()->wall[0]);
  h.connected();c.connected();ClockHistoryTest.pump(h,c,hc,ch);
  h.toggleClock();ClockHistoryTest.pump(h,c,hc,ch);
  mono[0]+=12000;wall[0]+=12000;
  h.edit("SHORT_CORNER","A","");ClockHistoryTest.pump(h,c,hc,ch);
  MatchState.Edit corner=h.state.activeCorner();
  check(corner!=null&&CornerDetails.remaining(corner.target,wall[0])==40000,"award starts");
  check(c.state.activeCorner()!=null&&CornerDetails.remaining(c.state.activeCorner().target,wall[0]+15000)==25000,"peer countdown");
  h.toggleClock();ClockHistoryTest.pump(h,c,hc,ch);
  wall[0]+=10000;mono[0]+=10000;
  check(CornerDetails.remaining(corner.target,wall[0])==30000,"continues during pause");
  c.edit("CORNER_END","A",corner.id);ClockHistoryTest.pump(h,c,hc,ch);
  check(h.state.activeCorner()==null&&c.state.activeCorner()==null,"taken on both");
  wall[0]+=1000;h.edit("SHORT_CORNER","B","reaward");ClockHistoryTest.pump(h,c,hc,ch);
  check(CornerDetails.duration(h.state.activeCorner().target)==0,"reaward has no new timer");
  List<MatchLogExport.Entry> entries=MatchLogExport.timeline(h.state);
  check(entries.size()==5,"all events in timeline");
  check(entries.get(0).action.equals("Clock started")&&entries.get(1).action.contains("Home Short corner awarded")&&
        entries.get(2).action.equals("Clock paused")&&entries.get(3).action.contains("Short corner taken")&&
        entries.get(4).action.contains("re-awarded"),"chronological order including paused clock");
  check(entries.get(1).wall==1700000012000L&&entries.get(1).match==12000&&entries.get(1).periodTime==12000,"three clocks");
  MatchState decoded=MatchState.decode(Wire.unpack(PacketCodec.decode(PacketCodec.encode(Wire.pack("STATE",h.state.encode()))))[1],()->mono[0]);
  check(MatchLogExport.timeline(decoded).get(1).wall==entries.get(1).wall,"snapshot wall time");
  check(MatchLogExport.text(decoded,"Synced",0).contains("Clock Time | Match Time | Period Time | Action"),"shared columns");
  h.edit("REMOVE","B",h.state.activeCorner().id);ClockHistoryTest.pump(h,c,hc,ch);
  check(h.state.activeCorner()==null,"undo does not restart ended corner");
  check(CornerDetails.remaining(corner.target,wall[0]+60000)==0,"countdown clamps");
  MatchState periods=new MatchState(()->0L);
  periods.apply(new MatchState.Edit(UUID.randomUUID().toString(),"FORMAT","A","2x1",0,1700000000000L));
  periods.apply(new MatchState.Edit(UUID.randomUUID().toString(),"PERIOD","A","2",60000,1700000060000L));
  periods.apply(new MatchState.Edit(UUID.randomUUID().toString(),"GOAL","B","",75000,1700000075000L));
  List<MatchLogExport.Entry> pe=MatchLogExport.timeline(periods);
  check(pe.get(2).period==2&&pe.get(2).periodTime==15000,"period-relative time");
  System.out.println("PASS chronological clocks, corner countdown, taken/re-award, undo and snapshot sync");
 }
}
