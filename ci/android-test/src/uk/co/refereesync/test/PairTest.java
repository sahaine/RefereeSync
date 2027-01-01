package uk.co.refereesync.test;
import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.Map;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Test-only instrumentation of the installed production service on each emulator. */
public class PairTest extends Instrumentation {
 Bundle args; Object service; Class<?> sc; Activity activity; long waitMs=420000;
 final AtomicReference<Object> projection=new AtomicReference<>();
 boolean testedGoalExpiry=false, testedCardPersistence=false;
 public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
 static Field field(Object o,String name)throws Exception{
  Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f;
 }
 static Object get(Object o,String name)throws Exception{return field(o,name).get(o);}
 static Object call(Object o,String name,Class<?>[] types,Object... args)throws Exception{
  Method m=o.getClass().getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(o,args);
 }
 interface Action {Object run(Object s)throws Exception;}
 Object engine(Action action)throws Exception{
  CountDownLatch done=new CountDownLatch(1);AtomicReference<Object> value=new AtomicReference<>();
  AtomicReference<Throwable> error=new AtomicReference<>();
  Consumer<Object> fn=s->{try{value.set(action.run(s));}catch(Throwable e){error.set(e);}finally{done.countDown();}};
  sc.getMethod("perform",Consumer.class).invoke(service,fn);
  if(!done.await(30,TimeUnit.SECONDS))throw new Exception("engine timeout");
  if(error.get()!=null)throw new Exception("engine action",error.get());
  return value.get();
 }
 void status(String key,String value){Bundle b=new Bundle();b.putString(key,value);sendStatus(0,b);}
 boolean ready()throws Exception{return (Boolean)engine(s->get(get(s,"session"),"ready"));}
 boolean connected()throws Exception{return (Boolean)engine(s->get(get(s,"session"),"connected"));}
 int score(String team)throws Exception{return (Integer)engine(s->{Object st=get(get(s,"session"),"state");return st==null?0:call(st,"score",new Class[]{String.class},team);});}
 void checkIndependentScore()throws Exception{
  if(score("A")!=1||score("B")!=1)throw new Exception("Independent match lost score");
 }
 boolean running()throws Exception{return (Boolean)engine(s->{Object st=get(get(s,"session"),"state");return st!=null&&((Boolean)get(st,"running"));});}
 int cards(String kind,String team)throws Exception{return (Integer)engine(s->{
  Object st=get(get(s,"session"),"state");if(st==null)return 0;
  Map<?,?> incidents=(Map<?,?>)call(st,"incidents",new Class[]{});
  int n=0;for(Object e:incidents.values())if(kind.equals(get(e,"kind"))&&team.equals(get(e,"team")))n++;
  return n;
 });}
 int pending()throws Exception{return (Integer)engine(s->call(get(s,"session"),"pendingCount",new Class[]{}));}
 boolean confirmed()throws Exception{return (Boolean)engine(s->{
  Object session=get(s,"session"),state=get(session,"state");
  if(state==null)return false;
  long rev=(Long)get(state,"revision"),ack=(Long)call(session,"peerConfirmedRevision",new Class[]{});
  return ack>=rev;
 });}
 boolean empty()throws Exception{return (Boolean)engine(s->get(get(s,"session"),"state")==null);}
 int failures()throws Exception{
  Class<?> log=Class.forName("uk.co.refereesync.DiagLog",true,getTargetContext().getClassLoader());
  String snapshot=(String)log.getMethod("snapshot").invoke(null);
  return snapshot.split("connect failed stage=TLS/pairing",-1).length-1;
 }
 static boolean hasDescription(View v,String value){
  if(value.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()))return true;
  if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)
   if(hasDescription(((ViewGroup)v).getChildAt(i),value))return true;
  return false;
 }
 static boolean hasText(View v,String text){
  if(v instanceof TextView&&((TextView)v).getText().toString().contains(text))return true;
  if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)
   if(hasText(((ViewGroup)v).getChildAt(i),text))return true;
  return false;
 }
 void cornerVisible(String team)throws Exception{
  AtomicBoolean ok=new AtomicBoolean();
  for(int i=0;i<40&&!ok.get();i++){
   runOnMainSync(()->{try{
    View root=activity.getWindow().getDecorView();
    TextView countdown=(TextView)get(activity,"cornerClock");
    Object state=get(get(activity,"view"),"state");
    Object corner=call(state,"activeCorner",new Class[]{});
    String target=corner==null?"":(String)get(corner,"target");
    // Slow emulator runs can legitimately outlast the 40-second countdown.
    boolean expired=!target.isEmpty()&&System.currentTimeMillis()-Long.parseLong(target.split(":")[1])>=40000;
    boolean correct=countdown!=null&&(expired?countdown.getVisibility()==View.GONE:
        countdown.getVisibility()==View.VISIBLE&&countdown.getText().toString().contains("Short ·"));
    ok.set(correct&&hasText(root,team+" Short awarded")&&hasText(root,"Clock Time")&&hasText(root,"Match Time")&&!hasText(root,"Period Time"));
   }catch(Exception ignored){}});
   if(!ok.get())Thread.sleep(250);
  }
  if(!ok.get())throw new Exception("Corner countdown or chronological log missing");
 }
 void peerConfirmationVisible()throws Exception{
  AtomicBoolean visible=new AtomicBoolean();
  for(int i=0;i<40&&!visible.get();i++){
   runOnMainSync(()->{try{
    Object line=get(activity,"healthLine");
    visible.set(line instanceof TextView&&((TextView)line).getText().toString().contains(" / ")&&
      String.valueOf(((TextView)line).getContentDescription()).contains("other phone confirmed revision"));
   }catch(Exception ignored){}});
   if(!visible.get())Thread.sleep(250);
  }
  if(!visible.get())throw new Exception("Peer confirmation not visible");
 }
 void checkPlayerOptions()throws Exception{
  click("Options");
  for(int seconds:new int[]{0,-1,5}){
   String current=seconds==0?"5":seconds==-1?"0":"-1";
   click("Player details timeout · "+current+"s");
   runOnMainSync(()->{try{
    android.app.AlertDialog d=(android.app.AlertDialog)get(activity,"playerOptionsDialog");
    if(d==null||!d.isShowing())throw new Exception("Options dialog missing");
    EditText input=(EditText)d.getWindow().getDecorView().findViewWithTag("player-prompt-timeout");
    input.setText(Integer.toString(seconds));d.getButton(-1).performClick();
    int saved=activity.getSharedPreferences("ui",android.content.Context.MODE_PRIVATE).getInt("playerPromptSeconds",5);
    if(saved!=seconds)throw new Exception("Timeout not saved");
   }catch(Exception e){throw new RuntimeException(e);}});
  }
  click("Hide options");
 }
 void checkFormatPresets()throws Exception{
  runOnMainSync(()->{
   View v=activity.getWindow().getDecorView().findViewWithTag("match-format-summary");
   int min=Math.round(48*activity.getResources().getDisplayMetrics().density);
   if(!(v instanceof Button)||!v.isEnabled()||!v.isClickable()||v.getMinimumHeight()<min)
    throw new RuntimeException("Format selector must be visible and tappable before start");
  });
  click("Match format · 2x35");
  AtomicBoolean ok=new AtomicBoolean();
  runOnMainSync(()->{try{
   Spinner spinner=(Spinner)get(activity,"formatSpinner");
   android.app.AlertDialog dialog=(android.app.AlertDialog)get(activity,"formatDialog");
   String[] expected={"4x10","4x15","2x20","2x30","2x35"};
   boolean valid=spinner!=null&&spinner.getCount()==expected.length&&"2x35".equals(spinner.getSelectedItem());
   if(valid)for(int i=0;i<expected.length;i++)valid &= expected[i].equals(spinner.getItemAtPosition(i));
   ok.set(valid&&dialog!=null);if(dialog!=null)dialog.dismiss();
  }catch(Exception ignored){}});
  if(!ok.get())throw new Exception("Match format presets missing");
 }
 void checkSafeArea(boolean requireCutout)throws Exception{
  AtomicReference<String> error=new AtomicReference<>();
  runOnMainSync(()->{try{
   View shell=(View)get(activity,"screenShell"),header=(View)get(activity,"top");
   if(shell==null||header==null)throw new Exception("Screen shell missing");
   WindowInsets in=activity.getWindow().getDecorView().getRootWindowInsets();
   if(in==null)throw new Exception("Window insets unavailable");
   int l=0,t=0,r=0,b=0;
   if(android.os.Build.VERSION.SDK_INT>=30){
    android.graphics.Insets safe=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
    l=safe.left;t=safe.top;r=safe.right;b=safe.bottom;
   }else{
    l=in.getSystemWindowInsetLeft();t=in.getSystemWindowInsetTop();
    r=in.getSystemWindowInsetRight();b=in.getSystemWindowInsetBottom();
    if(android.os.Build.VERSION.SDK_INT>=28&&in.getDisplayCutout()!=null){
     android.view.DisplayCutout c=in.getDisplayCutout();
     l=Math.max(l,c.getSafeInsetLeft());t=Math.max(t,c.getSafeInsetTop());
     r=Math.max(r,c.getSafeInsetRight());b=Math.max(b,c.getSafeInsetBottom());
    }
   }
   if(requireCutout&&(android.os.Build.VERSION.SDK_INT<28||in.getDisplayCutout()==null))
    throw new Exception("Emulated display cutout not reported");
   if(shell.getPaddingLeft()<l||shell.getPaddingTop()<t||shell.getPaddingRight()<r||shell.getPaddingBottom()<b)
    throw new Exception("Pinned header shell does not respect system/cutout insets: "+l+","+t+","+r+","+b);
  }catch(Exception e){error.set(e.toString());}});
  if(error.get()!=null)throw new Exception(error.get());
 }
 void checkDoubleTap()throws Exception{
  AtomicReference<String> error=new AtomicReference<>();
  runOnMainSync(()->{try{
   if(!activity.getSharedPreferences("ui",Context.MODE_PRIVATE).getBoolean("requireDoubleTap",true))
     throw new Exception("Double tap default disabled");
   AtomicInteger count=new AtomicInteger();
   Button b=(Button)call(activity,"makeButton",new Class[]{String.class,Runnable.class,boolean.class},
       "Probe",(Runnable)()->count.incrementAndGet(),true);
   b.layout(0,0,100,60);long t=SystemClock.uptimeMillis();
   for(int i=0;i<2;i++){
    long at=t+i*100;
    for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
     MotionEvent e=MotionEvent.obtain(at,at,action,40,25,0);b.dispatchTouchEvent(e);e.recycle();
    }
    if(count.get()!=i)throw new Exception("Double tap did not gate activation");
   }
  }catch(Exception e){error.set(e.toString());}});
  if(error.get()!=null)throw new Exception(error.get());
 }
 void noRoutineStatus()throws Exception{
  AtomicReference<String> found=new AtomicReference<>();
  runOnMainSync(()->{
   View root=activity.getWindow().getDecorView();
   for(String text:new String[]{"Event recorded"})
    if(hasText(root,text))found.set(text);
  });
  if(found.get()!=null)throw new Exception("Routine status visible: "+found.get());
 }
 boolean checkedHtmlExport=false;
 void checkHtmlExport()throws Exception{
  if(checkedHtmlExport)return;checkedHtmlExport=true;
  Context ctx=getTargetContext();
  Class<?> provider=Class.forName("uk.co.refereesync.LogProvider",true,ctx.getClassLoader());
  String sample="<!doctype html><html><body>Home 2 : 1 Away · test</body></html>";
  java.io.File file=(java.io.File)provider.getMethod("writeHtml",Context.class,String.class).invoke(null,ctx,sample);
  try{
   android.net.Uri uri=(android.net.Uri)provider.getMethod("uri",java.io.File.class).invoke(null,file);
   ContentResolver resolver=ctx.getContentResolver();
   if(!"text/html".equals(resolver.getType(uri)))throw new Exception("Wrong HTML MIME type");
   StringBuilder out=new StringBuilder();
   try(java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(
       resolver.openInputStream(uri),java.nio.charset.StandardCharsets.UTF_8))){
    String line;while((line=in.readLine())!=null)out.append(line);
   }
   if(!sample.equals(out.toString()))throw new Exception("HTML export content changed");
  }finally{file.delete();}
 }
 void pairedLayoutAndStableClock()throws Exception{
  checkSafeArea(false);checkDoubleTap();checkHtmlExport();noRoutineStatus();
  int expectedScore=score("A");
  AtomicReference<String> error=new AtomicReference<>();
  AtomicReference<Object> clockRef=new AtomicReference<>();
  runOnMainSync(()->{try{
   View root=activity.getWindow().getDecorView();
   ViewGroup pinned=(ViewGroup)get(activity,"top");
   ViewGroup panel=(ViewGroup)root.findViewWithTag("score-panel");
   ViewGroup board=(ViewGroup)root.findViewWithTag("score-board");
   ViewGroup controls=(ViewGroup)root.findViewWithTag("clock-controls");
   ViewGroup home=(ViewGroup)root.findViewWithTag("team-panel:A");
   ViewGroup away=(ViewGroup)root.findViewWithTag("team-panel:B");
   ViewGroup actions=(ViewGroup)root.findViewWithTag("match-actions");
   ViewGroup exits=(ViewGroup)root.findViewWithTag("match-exit-controls");
   if(pinned==null||panel==null||board==null||controls==null||home==null||away==null||actions==null||exits==null)
     throw new Exception("Redesigned panels missing");
   if(panel.getParent()!=pinned||board.getParent()!=panel||controls.getParent()!=panel||
      controls.getChildCount()!=4||home.getParent()!=actions||away.getParent()!=actions||
      home.getWidth()<=0||Math.abs(home.getWidth()-away.getWidth())>2||home.getLeft()>=away.getLeft())
     throw new Exception("Panel grouping or team symmetry incorrect: widths "+home.getWidth()+"/"+away.getWidth());
   View health=(View)get(activity,"healthLine");
   ViewGroup connection=(ViewGroup)health.getParent();
   View format=root.findViewWithTag("match-format-summary");
   if(connection.getParent()!=pinned||format!=null||
      pinned.indexOfChild(connection)>=pinned.indexOfChild(panel)||
      !hasDescription(connection,"Wi-Fi active match connection"))
     throw new Exception("Connection or format header misplaced");
   TextView score=(TextView)get(activity,"scoreLine"),clock=(TextView)get(activity,"clock"),
      period=(TextView)get(activity,"periodClock"),total=(TextView)get(activity,"totalClock");
   if(score==null||clock==null||period==null||total==null||
      !Integer.toString(expectedScore).contentEquals(score.getText()))
     throw new Exception("Natural-width score or clock missing");
   float periodSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,11,activity.getResources().getDisplayMetrics());
   float totalSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,10,activity.getResources().getDisplayMetrics());
   if(hasText(root,"MATCH CLOCK")||Math.abs(period.getTextSize()-periodSize)>1||Math.abs(total.getTextSize()-totalSize)>1)
     throw new Exception("Clock caption or secondary typography incorrect");
   View scoreSide=(View)score.getParent(),scoreRow=(View)scoreSide.getParent(),
      periodRow=(View)period.getParent(),clockColumn=(View)clock.getParent();
   if(period.getParent()!=total.getParent()||scoreRow.getParent()!=board||periodRow.getParent()!=board||
      clockColumn.getParent()!=board||board.indexOfChild(scoreRow)>=board.indexOfChild(periodRow)||
      board.indexOfChild(periodRow)>=board.indexOfChild(clockColumn))
     throw new Exception("Score, period and clock order incorrect");
   if(!hasText(home,"HOME")||!hasText(away,"AWAY")||
      !hasText(scoreRow,"HOME")||!hasText(scoreRow,"AWAY"))
     throw new Exception("Team headings missing");
   for(String team:new String[]{"Home","Away"}){
    ViewGroup teamPanel=team.equals("Home")?home:away;
    Button goal=button(root,"GOAL · "+team),corner=button(root,"SHORT · "+team);
    if(goal==null||goal.getParent()!=teamPanel||corner==null||corner.getParent()!=teamPanel||
       !(goal.getBackground() instanceof android.graphics.drawable.GradientDrawable)||
       ((android.graphics.drawable.GradientDrawable)goal.getBackground()).getColor().getDefaultColor()!=0xff1764ba)
      throw new Exception("Goal or short corner missing for "+team);
    ViewGroup group=null;
    String[] kinds={"GREEN","YELLOW","RED"},shapes={"triangle","square","circle"};
    for(int i=0;i<3;i++){
     Button card=button(root,kinds[i]+" · "+team);
     if(card==null||!("card-shape:"+shapes[i]).equals(card.getTag())||card.getText().length()!=0)
       throw new Exception("Card shape missing");
     if(group==null)group=(ViewGroup)card.getParent();
     if(card.getParent()!=group||group.getParent()!=teamPanel)
       throw new Exception("Cards not in team panel");
    }
   }
   if(button(root,"Undo last event")==null||button(root,"Pause timer")==null||
      button(root,"Add time")==null||button(root,"Remove time")==null)
     throw new Exception("Clock actions missing");
   Button end=button(root,"End shared match");if(end==null)end=button(root,"End on this phone");
   Button work=button(root,"Work independently"),share=button(root,"Share match log");
   if(end==null||work==null||share==null||end.getParent()!=exits||work.getParent()!=exits||
      exits.getParent()!=actions.getParent()||share.getParent()!=actions.getParent()||
      ((ViewGroup)exits.getParent()).indexOfChild(exits)>=((ViewGroup)share.getParent()).indexOfChild(share))
     throw new Exception("Secondary controls must precede log");
   clockRef.set(clock);
  }catch(Exception e){error.set(e.toString());}});
  if(error.get()!=null)throw new Exception(error.get());
  Thread.sleep(2200);
  AtomicBoolean same=new AtomicBoolean();
  runOnMainSync(()->{try{same.set(clockRef.get()==get(activity,"clock"));}catch(Exception ignored){}});
  if(!same.get())throw new Exception("Clock view recreated during ordinary ticking");
 }
 void noStartControls()throws Exception{
  peerConfirmationVisible();
  AtomicBoolean clear=new AtomicBoolean();
  runOnMainSync(()->{
   View root=activity.getWindow().getDecorView();
   clear.set(button(root,"Start match")==null&&button(root,"Find nearby matches")==null);
  });
  if(!clear.get())throw new Exception("Match creation controls visible during active match");
 }
 void badge(String description)throws Exception{
  AtomicBoolean found=new AtomicBoolean();
  for(int i=0;i<40&&!found.get();i++){
   runOnMainSync(()->found.set(hasDescription(activity.getWindow().getDecorView(),description)));
   if(!found.get())Thread.sleep(250);
  }
  if(!found.get())throw new Exception("Missing badge: "+description);
 }
 static Button button(View v,String label){
  if(v instanceof Button&&(label.contentEquals(((Button)v).getText())||
      label.contentEquals(String.valueOf(v.getContentDescription()))))return (Button)v;
  if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){
   Button b=button(((ViewGroup)v).getChildAt(i),label);if(b!=null)return b;
  }
  return null;
 }
 int timeAdjustments()throws Exception{return (Integer)engine(s->{
  Object state=get(get(s,"session"),"state");if(state==null)return 0;
  int count=0;for(Object e:(java.util.List<?>)get(state,"log"))if("ADJUST".equals(get(e,"kind")))count++;
  return count;
 });}
 void chooseTime(boolean add)throws Exception{
  click(add?"Add time":"Remove time");
  AtomicBoolean selected=new AtomicBoolean();
  for(int i=0;i<30&&!selected.get();i++){
   runOnMainSync(()->{try{
    android.app.AlertDialog d=(android.app.AlertDialog)get(activity,"timeAdjustmentDialog");
    if(d==null||!d.isShowing()||d.getListView()==null)return;
    android.widget.ListView list=d.getListView();int n=list.getCount();
    if(!add){
     String[] expected={"30 seconds","1 minute","2 minutes","5 minutes"};
     if(n!=expected.length)throw new Exception("Unexpected remove-time choices: "+n);
     for(int j=0;j<n;j++)if(!expected[j].equals(String.valueOf(list.getItemAtPosition(j))))
      throw new Exception("Wrong time choice at "+j);
    }
    if(n>0&&"30 seconds".equals(String.valueOf(list.getItemAtPosition(0))))
     selected.set(list.performItemClick(null,0,list.getItemIdAtPosition(0)));
   }catch(Exception e){throw new RuntimeException(e);}});
   if(!selected.get())Thread.sleep(200);
  }
  if(!selected.get())throw new Exception("Time selector did not accept a duration");
 }
 void click(String label)throws Exception{
  status("stage","click "+label);
  AtomicBoolean clicked=new AtomicBoolean(false);
  boolean cardLabel=label.startsWith("GREEN · ")||label.startsWith("YELLOW · ")||label.startsWith("RED · ");
  for(int i=0;i<30&&!clicked.get();i++){
   runOnMainSync(()->{
    try{
     View root=activity.getWindow().getDecorView();
     Button b=button(root,label);if(b!=null&&b.isEnabled())clicked.set(b.performClick());
    }catch(Exception e){throw new RuntimeException(e);}
   });
   if(!clicked.get())Thread.sleep(300);
  }
  if(!clicked.get())throw new Exception("UI button unavailable: "+label);
  if(label.startsWith("GOAL · "))completePlayerPrompt(true,false);
  if(label.startsWith("GREEN · ")||label.startsWith("YELLOW · ")||label.startsWith("RED · "))
   completePlayerPrompt(false,label.startsWith("GREEN")||label.startsWith("YELLOW"));
  if(label.startsWith("Sub · "))completeSubstitution();
 }
 void completeSubstitution()throws Exception{
  AtomicReference<Object> ref=new AtomicReference<>();
  for(int i=0;i<60&&ref.get()==null;i++){
   runOnMainSync(()->{try{ref.set(get(activity,"subDialog"));}catch(Exception ignored){}});
   if(ref.get()==null)Thread.sleep(250);
  }
  if(ref.get()==null)throw new Exception("Substitution dialog missing");
  android.app.AlertDialog d=(android.app.AlertDialog)ref.get();
  runOnMainSync(()->{try{
   ((EditText)get(activity,"subOff")).setText("12");((EditText)get(activity,"subOn")).setText("15");
   d.getButton(-1).performClick();
  }catch(Exception e){throw new RuntimeException(e);}});
 }
 Object prompt()throws Exception{
  AtomicReference<Object> ref=new AtomicReference<>();
  runOnMainSync(()->{try{ref.set(get(activity,"scorerDialog"));}catch(Exception ignored){}});return ref.get();
 }
 void completePlayerPrompt(boolean goal,boolean timed)throws Exception{
  Object d=null;
  for(int i=0;i<60&&d==null;i++){d=prompt();if(d==null)Thread.sleep(250);}
  if(d==null)throw new Exception("Player prompt did not appear");
  if(goal&&!testedGoalExpiry){
   testedGoalExpiry=true;Thread.sleep(5600);
   if(prompt()!=null)throw new Exception("Goal prompt did not expire");return;
  }
  // A valid number must not cause a card prompt to auto-submit at the goal timeout.
  if(!goal&&!testedCardPersistence){
   testedCardPersistence=true;
   runOnMainSync(()->{try{((EditText)get(activity,"scorerNumber")).setText("12");}
    catch(Exception e){throw new RuntimeException(e);}});
   Thread.sleep(5600);
   if(prompt()!=d)throw new Exception("Card prompt closed before explicit save");
  }
  // Cards require a player, including red cards. Goals remain optional.
  final android.app.AlertDialog dialog=(android.app.AlertDialog)d;
  runOnMainSync(()->{
   try{
    if(goal)dialog.getButton(-2).performClick();
    else {
     EditText player=(EditText)get(activity,"scorerNumber");
     player.setText("");dialog.getButton(-1).performClick();
     if(!dialog.isShowing()||player.getError()==null)throw new Exception("Blank card player accepted");
     player.setText("12");
     View duration=dialog.getWindow().getDecorView().findViewWithTag("card-duration");
     if(timed&&duration==null)throw new Exception("Timed card duration missing");
     if(!timed&&duration!=null)throw new Exception("Unexpected red-card duration");
     if(timed){
      String expected=String.valueOf(((EditText)duration).getText());
      if(!expected.equals("2")&&!expected.equals("5"))throw new Exception("Card duration not in minutes");
      ((EditText)duration).setText("3");
     }
     Spinner reason=(Spinner)dialog.getWindow().getDecorView().findViewWithTag("card-reason");
     if(reason==null)throw new Exception("Card reason missing");
     reason.setSelection(2);
     dialog.getButton(-1).performClick();
    }
   }catch(Exception e){throw new RuntimeException(e);}
  });
 }
 void join(String ip,String code)throws Exception{
  engine(s->{call(s,"joinWifi",new Class[]{String.class,String.class},ip,code);return null;});
 }
 interface Check {boolean ok()throws Exception;}
 void waitFor(String what,Check check)throws Exception{
  long end=SystemClock.elapsedRealtime()+waitMs;
  while(SystemClock.elapsedRealtime()<end){if(check.ok())return;Thread.sleep(1000);}
  String notice=(String)engine(s->get(get(s,"session"),"notice"));
  throw new Exception("timeout "+what+"; status="+notice);
 }
 public void onStart(){
  Bundle result=new Bundle();
  try{
   Context c=getTargetContext();sc=Class.forName("uk.co.refereesync.MatchService",true,c.getClassLoader());
   // A clean-start check needs the service, not an Activity or permission UI.
   // Binding directly avoids waiting on a previous guide/permission dialog.
   if("reset".equals(args.getString("role"))){
    CountDownLatch bound=new CountDownLatch(1);
    ServiceConnection conn=new ServiceConnection(){
     public void onServiceConnected(ComponentName n,IBinder b){
      try{service=call(b,"service",new Class[]{});}catch(Exception e){status("bindError",e.getClass().getSimpleName());}
      finally{bound.countDown();}
     }
     public void onServiceDisconnected(ComponentName n){}
    };
    Intent svc=new Intent().setClassName(c.getPackageName(),"uk.co.refereesync.MatchService");
    if(!c.bindService(svc,conn,Context.BIND_AUTO_CREATE)||!bound.await(20,TimeUnit.SECONDS)||service==null)
      throw new Exception("cold service bind failed");
    waitMs=15000;waitFor("cold start preserves match",()->!empty());
    c.unbindService(conn);
    result.putString("result","PASS reset");finish(Activity.RESULT_OK,result);return;
   }
   String requestedRole=args.getString("role");
   if(!"field".equals(requestedRole))c.getSharedPreferences("ui",Context.MODE_PRIVATE)
       .edit().putBoolean("showSubs",!"preview".equals(requestedRole)).commit();
   Intent launch=new Intent().setClassName(c.getPackageName(),"uk.co.refereesync.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
   activity=startActivitySync(launch);
   Intent svc=new Intent().setClassName(c.getPackageName(),"uk.co.refereesync.MatchService").setAction("uk.co.refereesync.START");
   c.startForegroundService(svc);
   CountDownLatch bound=new CountDownLatch(1);
   ServiceConnection conn=new ServiceConnection(){
    public void onServiceConnected(ComponentName n,IBinder b){
     try{service=call(b,"service",new Class[]{});}catch(Exception e){status("bindError",e.getClass().getSimpleName());}finally{bound.countDown();}
    }
    public void onServiceDisconnected(ComponentName n){}
   };
   c.bindService(svc,conn,Context.BIND_AUTO_CREATE);
   if(!bound.await(60,TimeUnit.SECONDS)||service==null)throw new Exception("bind failed");
   String role=args.getString("role");
   if("reset".equals(role)){
    waitFor("cold start preserves match",()->!empty());
    result.putString("result","PASS reset");finish(Activity.RESULT_OK,result);return;
   }
   if("preview".equals(role)){
    boolean active="true".equals(args.getString("active"));
    engine(s->{call(s,"startNearbyHost",new Class[]{});Object session=get(s,"session");
     if(active){
      call(session,"edit",new Class[]{String.class,String.class,String.class},"GOAL","A","");
      call(session,"edit",new Class[]{String.class,String.class,String.class},"GOAL","B","");
      call(session,"edit",new Class[]{String.class,String.class,String.class},"GREEN","A","p:5:120000");
      call(session,"edit",new Class[]{String.class,String.class,String.class},"YELLOW","B","p:12:300000");
      call(session,"edit",new Class[]{String.class,String.class,String.class},"SHORT_CORNER","A","");
      call(session,"toggleClock",new Class[]{});
     }return null;});
    waitMs=30000;
    waitFor("preview rendered",()->{
     AtomicBoolean ok=new AtomicBoolean();
     runOnMainSync(()->{try{
      View root=activity.getWindow().getDecorView();
      ok.set(activity.hasWindowFocus()&&root.findViewWithTag("score-panel")!=null&&
        (!active||((TextView)get(activity,"homePenalty")).length()>0));
     }catch(Exception ignored){}});
     return ok.get();
    });
    if(active)waitFor("preview clock running",()->running()&&score("A")==1&&score("B")==1);
    // Wait for the final layout and the next timer tick, not just the first view.
    Thread.sleep(3500);
    AtomicReference<String> layoutError=new AtomicReference<>();
    runOnMainSync(()->{
     View root=activity.getWindow().getDecorView();
     for(String tag:new String[]{"score-panel","clock-controls","team-panel:A","team-panel:B"}){
      View v=root.findViewWithTag(tag);
      if(v==null||v.getWidth()<=0||v.getHeight()<=0)layoutError.set("Unmeasured "+tag);
     }
    });
    runOnMainSync(()->{
     View root=activity.getWindow().getDecorView(),controls=root.findViewWithTag("clock-controls");
     android.graphics.Rect rect=new android.graphics.Rect();
     if(controls==null||!controls.getGlobalVisibleRect(rect)||rect.height()<1)
      layoutError.set("Clock controls not visible");
     View spacer=root.findViewWithTag("corner-spacer");
     if(active&&spacer!=null&&spacer.getHeight()>2)
      layoutError.set("Corner spacer expanded");
    });
    if(layoutError.get()!=null)throw new Exception(layoutError.get());
    checkSafeArea(false);status("previewReady",active?"active":"idle");
    Thread.sleep(20000);
    result.putString("result","PASS preview");finish(Activity.RESULT_OK,result);return;
   }
   if("seed-recovery".equals(role)){
    engine(s->{call(s,"startNearbyHost",new Class[]{});Object session=get(s,"session");
      call(session,"edit",new Class[]{String.class,String.class,String.class},"GOAL","A","");return null;});
    waitFor("seed goal",()->score("A")==1);
    result.putString("result","PASS seed-recovery");finish(Activity.RESULT_OK,result);return;
   }
   if("safearea".equals(role)){
    waitMs=30000;
    waitFor("safe area screen ready",()->{
     AtomicBoolean ok=new AtomicBoolean();
     runOnMainSync(()->{try{ok.set(get(activity,"screenShell")!=null&&activity.hasWindowFocus());}catch(Exception ignored){}});
     return ok.get();
    });
    checkSafeArea("true".equals(args.getString("requireCutout")));
    result.putString("result","PASS safearea");finish(Activity.RESULT_OK,result);return;
   }
   if("field".equals(role)){
    waitMs=30000;
    waitFor("diagnostics hidden",()->{
     AtomicBoolean ok=new AtomicBoolean();
     runOnMainSync(()->{
      View root=activity.getWindow().getDecorView();
      ok.set(activity.hasWindowFocus()&&button(root,"Start match")!=null&&
       button(root,"Run tests: physical guide")==null&&button(root,"Run automated scenarios")==null&&
       button(root,"Simulate connection drop")==null&&button(root,"Open live diagnostics")==null&&
       button(root,"Transfer metrics")==null&&button(root,"Share physical test report")==null&&
       button(root,"Copy physical test report")==null&&button(root,"Clear diagnostic history")==null);
     });return ok.get();
    });
    click("Advanced connection options");
    runOnMainSync(()->{
     View root=activity.getWindow().getDecorView();
     if(button(root,"Run automated scenarios")!=null||button(root,"Open live diagnostics")!=null)
       throw new RuntimeException("Diagnostics leaked into advanced controls");
    });
    checkPlayerOptions();
    click("Show diagnostics");
    runOnMainSync(()->{
     View root=activity.getWindow().getDecorView();
     if(button(root,"Run automated scenarios")==null||button(root,"Open live diagnostics")==null)
       throw new RuntimeException("Diagnostics toggle did not reveal controls");
    });
    click("Hide diagnostics");
    runOnMainSync(()->{
     if(button(activity.getWindow().getDecorView(),"Run automated scenarios")!=null)
       throw new RuntimeException("Diagnostics toggle did not hide controls");
    });
    result.putString("result","PASS field");finish(Activity.RESULT_OK,result);return;
   }
   boolean nearHost="nearhost".equals(role),nearGuest="nearguest".equals(role);
   if(nearHost||nearGuest){
    waitMs=45000;status("fieldStage","nearby start");
    if(nearHost){
     engine(s->{call(s,"startNearbyHost",new Class[]{});return null;});
     AtomicReference<String> id=new AtomicReference<>();
     waitFor("nearby listener",()->{
      byte[] v=(byte[])engine(s->{Object n=get(s,"nearby");return get(n,"server")==null?null:get(n,"id");});
      if(v==null)return false;
      StringBuilder h=new StringBuilder();for(byte b:v)h.append(String.format(java.util.Locale.US,"%02X",b&255));
      id.set(h.toString());return true;
     });
     status("nearId",id.get());status("fieldStage","host listening");
    }else{
     String id=args.getString("id"),ip=args.getString("ip");
     if(id==null||ip==null)throw new Exception("missing nearby endpoint");
     engine(s->{call(s,"findNearby",new Class[]{});return null;});
     ClassLoader loader=getTargetContext().getClassLoader();
     Class<?> route=Class.forName("uk.co.refereesync.TransportPolicy$Route",true,loader);
     Object local=java.lang.Enum.valueOf((Class)route,"LOCAL");
     Class<?> cand=Class.forName("uk.co.refereesync.NearbyLink$Candidate",true,loader);
     Constructor<?> ctor=cand.getDeclaredConstructor(String.class,String.class,String.class,String.class,
         android.bluetooth.BluetoothDevice.class,route);ctor.setAccessible(true);
     Object endpoint=ctor.newInstance("W:"+id,"Test match",ip,id,null,local);
     engine(s->{call(get(s,"nearby"),"join",new Class[]{cand},endpoint);return null;});
     status("fieldStage","guest connecting");
    }
    AtomicReference<String> code=new AtomicReference<>();
    waitFor("nearby code",()->{
     String v=(String)engine(s->call(get(s,"nearby"),"confirmation",new Class[]{}));
     if(v==null||!v.matches("[0-9]{6}"))return false;code.set(v);return true;
    });
    status("nearCode",code.get());status("fieldStage","code observed");
    engine(s->{call(s,"confirmLink",new Class[]{boolean.class},true);return null;});
    waitFor("nearby ready",()->ready());status("fieldStage","linked");
    if(nearHost){click("GOAL · Home");waitFor("guest score",()->score("B")==1);}
    else{waitFor("host score",()->score("A")==1);click("GOAL · Away");waitFor("guest score",()->score("B")==1&&pending()==0);}
    waitFor("both scores",()->score("A")==1&&score("B")==1);
    status("fieldStage","both scores observed");
    waitFor("automatic authenticated Cloudflare route",()->"Internet relay".equals(
      engine(s->call(get(s,"nearby"),"route",new Class[]{}))));
    waitFor("scores retained after cloud switch",()->score("A")==1&&score("B")==1&&ready());
    status("fieldStage","cloud route confirmed");
    Thread.sleep(3000);
    result.putString("result","PASS "+role);finish(Activity.RESULT_OK,result);return;
   }
   boolean autoHost="autohost".equals(role),autoGuest="autoguest".equals(role);
   if(autoHost||autoGuest){
    if(autoHost){
     engine(s->{call(s,"newAutoHost",new Class[]{});return null;});
     AtomicReference<String> pin=new AtomicReference<>();
     waitFor("automatic host ready",()->{
      String v=(String)engine(s->call(get(s,"wifi"),"pairingCode",new Class[]{}));
      if(v!=null&&v.length()==64){pin.set(v.substring(32));return true;}return false;
     });
     status("publicPin",pin.get());
    }else{
     String pin=args.getString("pin"),ip=args.getString("ip");
     if(pin==null||ip==null)throw new Exception("missing discovered endpoint");
     engine(s->{call(s,"joinDiscovered",new Class[]{String.class,String.class},ip,pin);return null;});
    }
    AtomicReference<String> code=new AtomicReference<>();
    waitFor("linking prompt",()->{
     String v=(String)engine(s->call(get(s,"wifi"),"confirmationCode",new Class[]{}));
     if(v!=null&&v.matches("[0-9]{6}")){code.set(v);return true;}return false;
    });
    status("linkCode",code.get());
    engine(s->{call(s,"confirmLink",new Class[]{boolean.class},true);return null;});
    waitFor("mutual approval",()->ready());
    String originalMatch=(String)engine(s->get(get(get(s,"session"),"state"),"session"));
    if(autoHost){
     click("GOAL · Home");waitFor("guest goal",()->score("B")==1);
    noRoutineStatus();
    badge("Slave, does not hold event edit control");
    }else{
     waitFor("host goal",()->score("A")==1);click("GOAL · Away");
     waitFor("guest goal committed",()->score("B")==1&&pending()==0);
    }
    waitFor("both goals",()->score("A")==1&&score("B")==1);
    if(autoGuest){
     waitFor("shared end available",()->(Boolean)engine(s->call(get(s,"session"),"canEndShared",new Class[]{})));
     engine(s->{call(get(s,"session"),"requestSharedEnd",new Class[]{});return null;});
     waitMs=20000;waitFor("ending phone cleared",()->empty());
    }else{
     waitMs=20000;waitFor("peer continues independently",()->(Boolean)engine(s->{
      Object session=get(s,"session"),state=get(session,"state");
      return state!=null&&originalMatch.equals(get(state,"session"))&&
        (Boolean)get(s,"independentMode")&&(Boolean)get(session,"host")&&!(Boolean)get(session,"connected");
     }));
     checkIndependentScore();
    }
    result.putString("result","PASS "+role);finish(Activity.RESULT_OK,result);return;
   }
   boolean host="host".equals(role);
   if(host){
    engine(s->{call(s,"newHost",new Class[]{boolean.class},true);return null;});
    AtomicReference<String> code=new AtomicReference<>();
    waitFor("pair code",()->{String v=(String)engine(s->call(get(s,"wifi"),"pairingCode",new Class[]{}));if(v!=null&&v.length()==64){code.set(v);return true;}return false;});
    status("pairCode",code.get()); // Captured privately by harness; never print or upload.
    Consumer<Object> observer=projection::set;
    sc.getMethod("observeAuthoritative",Consumer.class).invoke(service,observer);
    waitFor("host ready",()->ready());badge("Wi-Fi active match connection");
    badge("Master, holds event edit control");noStartControls();status("stage","host ready");
    checkFormatPresets();
    click("Start timer");waitFor("clock started",()->running());
    waitFor("clock confirmed",()->confirmed());
    pairedLayoutAndStableClock();
    chooseTime(false);waitFor("removed time confirmed",()->timeAdjustments()==1&&confirmed());
    chooseTime(true);waitFor("added time confirmed",()->timeAdjustments()==2&&confirmed());
    pairedLayoutAndStableClock();
    click("GOAL · Home");waitFor("guest goal",()->score("B")==1);
    badge("Slave, does not hold event edit control");
    waitFor("yellow card",()->cards("YELLOW","B")==1);
    waitFor("guest clock paused on host",()->!running());
    waitFor("card undone",()->cards("YELLOW","B")==0);
    click("GOAL · Home");waitFor("second goal",()->score("A")==2);
    click("Sub · Home");waitFor("home substitution",()->cards("SUB","A")==1);
    waitFor("peer confirmation",()->confirmed());
    waitFor("integration projection",()->{
     Object snap=projection.get();if(snap==null)return false;
     int goals=0;for(Object event:(java.util.List<?>)get(snap,"events"))
      if("GOAL".equals(get(event,"kind"))&&"A".equals(get(event,"team")))goals++;
     return goals==2;
    });
    waitFor("guest short corner",()->cards("SHORT_CORNER","B")==1);
    click("SHORT · Home");
    waitMs=30000;
    waitFor("home short corner",()->cards("SHORT_CORNER","A")==1&&confirmed());
    cornerVisible("Home");
    // The runner force-stops the guest process after its instrumentation ends.
    // This is a real Android process death, not a simulated transport drop.
    long stopWatch=SystemClock.elapsedRealtime();waitMs=15000;
    waitFor("force-stopped peer disconnected",()->!connected());
    badge("Wi-Fi not carrying match");
    status("stage","peer disconnected within "+(SystemClock.elapsedRealtime()-stopWatch)+"ms");
    status("stage","host confirmed final score, card removal and integration projection");
   }else{
    String code=args.getString("code"),ip=args.getString("ip");
    if(code==null||code.length()!=64||ip==null)throw new Exception("missing pairing details");
    // Both the independent secret and the certificate pin must be rejected if altered.
    String badSecret=(code.charAt(0)=='0'?"1":"0")+code.substring(1);
    join(ip,badSecret);waitFor("wrong secret rejected",()->failures()>=1);
    String badPin=code.substring(0,32)+(code.charAt(32)=='0'?"1":"0")+code.substring(33);
    join(ip,badPin);waitFor("wrong pin rejected",()->failures()>=2);
    join(ip,code);waitFor("guest ready",()->ready());badge("Wi-Fi active match connection");
    badge("Slave, does not hold event edit control");noStartControls();status("stage","guest ready; bad credentials rejected");
    waitFor("host clock started",()->running());
    waitFor("host goal",()->score("A")==1);
    waitFor("both time changes received",()->timeAdjustments()==2);
    badge("Wi-Fi active match connection");
    click("Pause timer");waitFor("guest clock paused",()->!running());
    badge("Master, holds event edit control");
    click("GOAL · Away");waitFor("guest goal",()->score("B")==1);
    click("YELLOW · Away");waitFor("yellow confirmed",()->cards("YELLOW","B")==1&&pending()==0);
    // Disconnect the actual transport, preserving match state; rejoin the same host.
    engine(s->{call(s,"stopLink",new Class[]{});return null;});
    join(ip,code);waitFor("guest reconnected",()->ready());
    waitFor("reconnected state",()->score("A")==1&&score("B")==1&&cards("YELLOW","B")==1);
    waitFor("host clock paused",()->!running());
    click("Undo last event");waitFor("undo confirmed",()->cards("YELLOW","B")==0&&pending()==0);
    waitFor("final host goal",()->score("A")==2);
    click("SHORT · Away");
    waitFor("away short corner",()->cards("SHORT_CORNER","B")==1&&pending()==0);
    waitFor("home short corner synced",()->cards("SHORT_CORNER","A")==1);
    cornerVisible("Home");
    // Keep the guest service alive long enough for the host to observe the
    // final durable ACK before the runner force-stops this app.
    Thread.sleep(6000);
    status("stage","guest confirmed reconnect, clock and card undo");
   }
   result.putString("result","PASS "+(host?"host":"guest")+" score "+score("A")+":"+score("B"));
   finish(Activity.RESULT_OK,result);
  }catch(Throwable e){
   result.putString("result","FAIL "+e.getClass().getSimpleName()+" "+e.getMessage());
   try{
    Class<?> log=Class.forName("uk.co.refereesync.DiagLog",true,getTargetContext().getClassLoader());
    String snapshot=(String)log.getMethod("snapshot").invoke(null);
    String[] lines=snapshot.split("\n");StringBuilder safe=new StringBuilder();
    int count=0;
    for(int i=lines.length-1;i>=0&&count<20;i--){
     if(lines[i].contains(" WIFI ")||lines[i].contains(" QR ")){safe.insert(0,lines[i]+"\n");count++;}
    }
    result.putString("wifiDiagnostics",safe.toString());
   }catch(Throwable ignored){}
   finish(Activity.RESULT_CANCELED,result);
  }
 }
}

