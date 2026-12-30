package uk.co.refereesync.test;
import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Test-only instrumentation of the installed production service on each emulator. */
public class PairTest extends Instrumentation {
 Bundle args; Object service; Class<?> sc;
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
 void edit(String team)throws Exception{engine(s->{call(get(s,"session"),"edit",new Class[]{String.class,String.class,String.class},"GOAL",team,"");return null;});}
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
   startActivitySync(launch);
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
   boolean host="host".equals(args.getString("role"));
   if(host){
    engine(s->{call(s,"newHost",new Class[]{boolean.class},true);return null;});
    AtomicReference<String> code=new AtomicReference<>();
    waitFor("pair code",()->{String v=(String)engine(s->call(get(s,"wifi"),"pairingCode",new Class[]{}));if(v!=null&&v.length()==64){code.set(v);return true;}return false;});
    status("pairCode",code.get()); // Captured privately by harness; never print or upload this log.
    waitFor("host ready",()->ready());status("stage","host ready");
    edit("A");waitFor("guest goal",()->score("B")==1);status("stage","host sees guest goal");
   }else{
    String code=args.getString("code"),ip=args.getString("ip");
    if(code==null||code.length()!=64||ip==null)throw new Exception("missing pairing details");
    engine(s->{call(s,"joinWifi",new Class[]{String.class,String.class},ip,code);return null;});
    waitFor("guest ready",()->ready());status("stage","guest ready");
    waitFor("host goal",()->score("A")==1);status("stage","guest sees host goal");
    edit("B");waitFor("guest goal applied",()->score("B")==1);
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
