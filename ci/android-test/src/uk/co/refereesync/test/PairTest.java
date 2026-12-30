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
 Bundle args; Object service; Class<?> sc; Activity activity;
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
 int score(String team)throws Exception{return (Integer)engine(s->{Object st=get(get(s,"session"),"state");return st==null?0:call(st,"score",new Class[]{String.class},team);});}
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
 static Button button(View v,String label){
  if(v instanceof Button&&label.contentEquals(((Button)v).getText()))return (Button)v;
  if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){
   Button b=button(((ViewGroup)v).getChildAt(i),label);if(b!=null)return b;
  }
  return null;
 }
 void click(String label)throws Exception{
  AtomicBoolean clicked=new AtomicBoolean(false);
  for(int i=0;i<30&&!clicked.get();i++){
   runOnMainSync(()->{
    Button b=button(activity.getWindow().getDecorView(),label);
    if(b!=null&&b.isEnabled())clicked.set(b.performClick());
   });
   if(!clicked.get())Thread.sleep(300);
  }
  if(!clicked.get())throw new Exception("UI button unavailable: "+label);
 }
 void join(String ip,String code)throws Exception{
  engine(s->{call(s,"joinWifi",new Class[]{String.class,String.class},ip,code);return null;});
 }
 interface Check {boolean ok()throws Exception;}
 void waitFor(String what,Check check)throws Exception{
  long end=SystemClock.elapsedRealtime()+120000;
  while(SystemClock.elapsedRealtime()<end){if(check.ok())return;Thread.sleep(1000);}
  String notice=(String)engine(s->get(get(s,"session"),"notice"));
  throw new Exception("timeout "+what+"; status="+notice);
 }
 public void onStart(){
  Bundle result=new Bundle();
  try{
   Context c=getTargetContext();sc=Class.forName("uk.co.refereesync.MatchService",true,c.getClassLoader());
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
    waitFor("cold start empty",()->empty());
    result.putString("result","PASS reset");finish(Activity.RESULT_OK,result);return;
   }
   boolean host="host".equals(role);
   if(host){
    engine(s->{call(s,"newHost",new Class[]{boolean.class},true);return null;});
    AtomicReference<String> code=new AtomicReference<>();
    waitFor("pair code",()->{String v=(String)engine(s->call(get(s,"wifi"),"pairingCode",new Class[]{}));if(v!=null&&v.length()==64){code.set(v);return true;}return false;});
    status("pairCode",code.get()); // Captured privately by harness; never print or upload.
    waitFor("host ready",()->ready());status("stage","host ready");
    click("Start / pause clock");waitFor("clock started",()->running());
    click("GOAL · Home");waitFor("guest goal",()->score("B")==1);
    waitFor("yellow card",()->cards("YELLOW","B")==1);
    click("Start / pause clock");waitFor("clock paused",()->!running());
    waitFor("card undone",()->cards("YELLOW","B")==0);
    click("GOAL · Home");waitFor("second goal",()->score("A")==2);
    waitFor("peer confirmation",()->confirmed());status("stage","host confirmed final score and card removal");
   }else{
    String code=args.getString("code"),ip=args.getString("ip");
    if(code==null||code.length()!=64||ip==null)throw new Exception("missing pairing details");
    // Both the independent secret and the certificate pin must be rejected if altered.
    String badSecret=(code.charAt(0)=='0'?"1":"0")+code.substring(1);
    join(ip,badSecret);waitFor("wrong secret rejected",()->failures()>=1);
    String badPin=code.substring(0,32)+(code.charAt(32)=='0'?"1":"0")+code.substring(33);
    join(ip,badPin);waitFor("wrong pin rejected",()->failures()>=2);
    join(ip,code);waitFor("guest ready",()->ready());status("stage","guest ready; bad credentials rejected");
    waitFor("host clock started",()->running());
    waitFor("host goal",()->score("A")==1);
    click("GOAL · Away");waitFor("guest goal",()->score("B")==1);
    click("YELLOW · Away");waitFor("yellow confirmed",()->cards("YELLOW","B")==1&&pending()==0);
    // Disconnect the actual transport, preserving match state; rejoin the same host.
    engine(s->{call(s,"stopLink",new Class[]{});return null;});
    join(ip,code);waitFor("guest reconnected",()->ready());
    waitFor("reconnected state",()->score("A")==1&&score("B")==1&&cards("YELLOW","B")==1);
    waitFor("host clock paused",()->!running());
    click("Undo last incident");waitFor("undo confirmed",()->cards("YELLOW","B")==0&&pending()==0);
    waitFor("final host goal",()->score("A")==2);
    Thread.sleep(6000);status("stage","guest confirmed reconnect, clock and card undo");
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
     if(lines[i].contains(" WIFI ")){safe.insert(0,lines[i]+"\n");count++;}
    }
    result.putString("wifiDiagnostics",safe.toString());
   }catch(Throwable ignored){}
   finish(Activity.RESULT_CANCELED,result);
  }
 }
}
