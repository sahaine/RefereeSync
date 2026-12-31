package uk.co.refereesync;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.os.*;
import java.io.File;
import java.util.*;
import java.util.function.*;
import uk.co.refereesync.integration.MatchSnapshot;

/** Owns the match on one serial worker, independently of the Activity. */
@SuppressLint("MissingPermission")
public final class MatchService extends Service implements MatchTransport.Listener {
    public static final String START="uk.co.refereesync.START",END="uk.co.refereesync.END";
    private static final int NOTIFICATION=71;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private HandlerThread thread;private Handler engine;
    private final LongSupplier now=SystemClock::elapsedRealtime;
    private final IBinder binder=new LocalBinder();
    private volatile Consumer<ViewState> observer;
    private final java.util.concurrent.atomic.AtomicReference<ViewState> latest=new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicBoolean posted=new java.util.concurrent.atomic.AtomicBoolean();
    Session session;BluetoothLink bluetooth;WifiLink wifi;NearbyLink nearby;InternetLink internet;MatchTransport active;
    private Outage outage;private JournalStore journal;private SharedPreferences prefs;
    private final FieldRun fieldRun=new FieldRun();
    private SharedPreferences fieldPrefs;
    private String fatal="",lastHealth="",lastCode="";
    private boolean foreground=false;
    private boolean independentMode=false;
    private volatile boolean taskClosing=false;
    private int retryToken=0;
    private final RetryBudget retryBudget=new RetryBudget();
    private boolean retryScheduled=false;
    private String retryIp="",retryCode="";
    private BluetoothDevice retryDevice;
    public final class LocalBinder extends Binder { MatchService service(){return MatchService.this;} }
    public static final class ViewState {
        public final MatchState state;
        final ConnectionRoute connectionRoute;
        final boolean clockAvailable,canEndShared,independent,canIndependent,recovery,canRecover;
        public final boolean host,connected,ready,frozen,editable,simulation,usingWifi,reconnecting,usingNearby,usingInternet;
        public final int pending,queueDepth;public final long rttMs,queueHighWater,queueMaxAgeMs,peerConfirmedRevision;
        public final String notice,health,transport,code,addresses,review,confirmation,internetCode,actionText,actionId;
        public final long actionAt;
        public final java.util.List<LanDiscovery.Peer> peers;
        public final java.util.List<NearbyLink.Candidate> nearbyPeers;
        ViewState(MatchService s){
            Session m=s.session;state=m==null||m.state==null?null:m.state.copy(s.now);
            actionText=s.actionText;actionId=s.actionId;actionAt=s.actionAt;
            peerConfirmedRevision=m==null?-1:m.peerConfirmedRevision();rttMs=m==null?-1:m.roundTripMs();queueDepth=s.active==null?0:s.active.queueDepth();
            queueHighWater=s.active==null?0:s.active.queueHighWater();queueMaxAgeMs=s.active==null?0:s.active.queueMaxAgeMs();
            review=m==null||m.reviewIntent()==null?"":m.reviewIntent().kind+" · "+MatchState.teamMark(m.reviewIntent().team);
            clockAvailable=m!=null&&m.clockAvailable();canEndShared=m!=null&&m.canEndShared();
            independent=s.independentMode;canIndependent=m!=null&&m.state!=null&&!m.hasUnresolvedWork();
            recovery=m!=null&&m.syncHealth().equals("Recovery required");
            canRecover=m!=null&&m.canRecoverLocal();
            host=m!=null&&m.host;connected=m!=null&&m.connected;ready=m!=null&&m.ready;
            frozen=m==null||m.frozen;editable=m!=null&&m.canEdit()&&m.reviewIntent()==null;pending=m==null?0:m.pendingCount();
            notice=!s.fatal.isEmpty()?s.fatal:m==null?"Starting":m.notice;
            health=m==null?"Starting":m.syncHealth();simulation=s.outage!=null&&s.outage.active();
            usingInternet=s.active==s.internet&&s.internet!=null;internetCode=usingInternet?s.internet.code():"";
            reconnecting=s.retryScheduled;usingNearby=s.active==s.nearby&&s.nearby!=null;usingWifi=s.active==s.wifi;transport=s.active==null?"None":s.active.name();
            String liveRoute=s.active==s.nearby&&s.nearby!=null?s.nearby.route():s.active==null?"None":s.active.name();
            connectionRoute=ConnectionRoute.of(connected&&ready,liveRoute);
            confirmation=usingInternet?s.internet.confirmation():s.active==s.nearby&&s.nearby!=null?s.nearby.confirmation():
                s.wifi==null?"":s.wifi.confirmationCode();
            nearbyPeers=s.nearby==null?java.util.Collections.emptyList():s.nearby.candidates();
            peers=s.wifi==null?java.util.Collections.emptyList():s.wifi.peers();
            code=s.wifi==null?"":s.wifi.pairingCode();addresses=code.isEmpty()?"":WifiLink.localAddresses();
        }
    }
    @Override public void onCreate(){
        super.onCreate();thread=new HandlerThread("match-engine");thread.start();engine=new Handler(thread.getLooper());
        engine.post(()->{try{initialize();publish();engine.post(tick);}catch(RuntimeException e){fatal="Could not restore match safely.";publish();}});
    }
    @Override public IBinder onBind(Intent i){return binder;}
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i!=null&&END.equals(i.getAction())){
            perform(MatchService::end);return START_NOT_STICKY;
        }
        if(!foreground){
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("match","Active match",NotificationManager.IMPORTANCE_LOW));
            PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent end=PendingIntent.getService(this,1,new Intent(this,MatchService.class).setAction(END),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,"match"):new Notification.Builder(this);
            Notification n=b.setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("RefereeSync match active")
                .setContentText("Open match controls or stop the connection").setContentIntent(open)
                .setOngoing(true).addAction(new Notification.Action.Builder(null,"Open match controls",open).build()).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(NOTIFICATION,n);
            foreground=true;
        }
        return START_NOT_STICKY;
    }
    private FieldRun.Sample fieldSample(){
        MatchState m=session==null?null:session.state;
        boolean linked=session!=null&&session.connected,ready=session!=null&&session.ready;
        String route=nearby!=null&&active==nearby?nearby.route():"None";
        int routeId="Local network".equals(route)?1:"Nearby radio".equals(route)?2:0;
        return new FieldRun.Sample(linked,ready,session!=null&&session.canEdit(),session!=null&&session.host,
            m==null?-1:m.score("A"),m==null?-1:m.score("B"),m==null?-1:m.revision,
            session==null?0:session.pendingCount(),routeId,session==null?-1:session.peerConfirmedRevision());
    }
    private void saveField(){if(fieldPrefs!=null)fieldPrefs.edit().putString("state",fieldRun.encode()).apply();}
    public void fieldView(boolean start,boolean restart,Consumer<FieldRun.View> result){
        engine.post(()->{
            FieldRun.Sample sample=fieldSample();
            if(start&&(fieldRun.step<0||restart)){fieldRun.start(sample,System.currentTimeMillis());saveField();}
            FieldRun.View v=new FieldRun.View(fieldRun,sample);ui.post(()->result.accept(v));
        });
    }
    public void fieldAdvance(boolean skip,Consumer<FieldRun.View> result){
        engine.post(()->{
            FieldRun.Sample sample=fieldSample();
            fieldRun.sample(sample,System.currentTimeMillis(),SystemClock.elapsedRealtime());
            if(fieldRun.advance(sample,skip,System.currentTimeMillis()))saveField();
            FieldRun.View v=new FieldRun.View(fieldRun,sample);ui.post(()->result.accept(v));
        });
    }
    public void fieldReport(Consumer<String> result){
        engine.post(()->{
            String report=fieldRun.report(fieldSample());
            ui.post(()->result.accept(report));
        });
    }
    public void metrics(Consumer<String> result){
        engine.post(()->{
            String m="Transport: "+(active==nearby&&nearby!=null?nearby.route():active==null?"None":active.name())+"\nRTT: "+(session==null||session.roundTripMs()<0?"not measured":session.roundTripMs()+" ms")+
                "\nOutgoing queue: "+(active==null?0:active.queueDepth())+
                "\nQueue high-water: "+(active==null?0:active.queueHighWater())+
                "\nMaximum queued age: "+(active==null?0:active.queueMaxAgeMs())+" ms";
            ui.post(()->result.accept(m));
        });
    }
    public void observe(Consumer<ViewState> o){
        observer=o;if(o!=null)ui.post(()->{if(observer==o&&latest.get()!=null)o.accept(latest.get());});
    }
    private String signature(){
        Session m=session;if(m==null)return fatal;
        return fatal+"|"+m.displayFingerprint()+"|"+retryScheduled+"|"+
            (wifi==null?"":wifi.pairingCode()+"|"+wifi.confirmationCode()+"|"+wifi.peers().size())+"|"+
            (nearby==null?"":nearby.confirmation()+"|"+nearby.route()+"|"+nearby.candidateSignature())+"|" +(outage!=null&&outage.active())+"|"+(active==wifi);
    }
    // Optional in-process integration seam. The callback must only enqueue
    // work; never perform network I/O on the serial match engine.
    private Consumer<MatchSnapshot> integrationObserver;
    private String lastProjection="";
    public void observeAuthoritative(Consumer<MatchSnapshot> observer){
        if(engine==null)return;
        engine.post(()->{integrationObserver=observer;lastProjection="";publish();});
    }
    /** Accept only validated, locally authorised watch intents. Session still arbitrates edit locks. */
    public void submitWatchIntent(String kind,String team,String target){
        if(!java.util.Arrays.asList("GOAL","GREEN","YELLOW","RED","REMOVE","SUB").contains(kind)||
           !java.util.Arrays.asList("A","B").contains(team)||target==null||target.length()>80||
           ("REMOVE".equals(kind)&&target.isEmpty()))throw new IllegalArgumentException("Invalid watch intent");
        perform(s->s.session.edit(kind,team,target));
    }
    private void publishProjection(){
        Session m=session;
        if(integrationObserver==null||m==null||!m.host||m.state==null||m.quarantined||
           m.frozen||!fatal.isEmpty())return;
        String key=m.state.session+":"+m.state.epoch+":"+m.state.revision;
        if(key.equals(lastProjection))return;
        try{
            integrationObserver.accept(MatchSnapshot.copyOf(m.state));
            lastProjection=key;
        }catch(RuntimeException e){DiagLog.w("INTEGRATION","snapshot observer failed cause="+e.getClass().getSimpleName());}
    }
    private TimerAlerts timerAlerts;
    private void checkTimerAlerts(){
        if(!getSharedPreferences("ui",MODE_PRIVATE).getBoolean("timerAlerts",true)){timerAlerts=null;return;}
        MatchState m=session==null?null:session.state;
        SharedPreferences store=getSharedPreferences("timer-alerts",MODE_PRIVATE);
        if(timerAlerts==null)timerAlerts=new TimerAlerts(store.getString("match",""),
            store.getStringSet("fired",Collections.emptySet()));
        if(m==null){timerAlerts.observe("",Collections.emptyMap());return;}
        Map<String,Long> left=new LinkedHashMap<>();Map<String,String> labels=new HashMap<>();
        for(MatchState.Edit e:m.incidents().values()){
            long duration=IncidentDetails.penaltyMs(e.target);
            if(duration<=0)continue;
            left.put(e.id,PenaltyDisplay.remaining(e.at,duration,m.elapsed()));
            labels.put(e.id,(e.team.equals("A")?"Home":"Away")+" "+e.kind.toLowerCase(Locale.UK)+" penalty ended");
        }
        MatchState.Edit corner=m.activeCorner();
        if(corner!=null&&CornerDetails.duration(corner.target)>0){
            left.put(corner.id,CornerDetails.remaining(corner.target,System.currentTimeMillis()));
            labels.put(corner.id,(corner.team.equals("A")?"Home":"Away")+" short timer ended");
        }
        List<String> ended=timerAlerts.observe(m.session,left);
        if(!ended.isEmpty()){
            store.edit().putString("match",timerAlerts.match()).putStringSet("fired",timerAlerts.fired()).commit();
            StringJoiner text=new StringJoiner("; ");for(String id:ended)text.add(labels.get(id));
            ui.post(()->timerWarning(text.toString(),74));
        }
    }
    private PeriodAlert periodAlert;
    private void checkPeriodAlert(){
        if(!getSharedPreferences("ui",MODE_PRIVATE).getBoolean("timerAlerts",true))return;
        MatchState m=session==null?null:session.state;
        if(periodAlert==null)periodAlert=new PeriodAlert(getSharedPreferences("period-alert",MODE_PRIVATE).getString("fired",""));
        if(m==null){periodAlert.observe("",0,0,false);return;}
        if(periodAlert.observe(m.session,m.period(),Math.max(0,m.periodEnd()-m.elapsed()),m.running)){
            getSharedPreferences("period-alert",MODE_PRIVATE).edit().putString("fired",periodAlert.lastFired()).apply();
            int period=m.period();ui.post(()->periodWarning(period));
        }
    }
    private void periodWarning(int period){timerWarning("2 minutes left in period "+period,73);}
    private void timerWarning(String text,int notificationId){
        if(MainActivity.visible){
            android.widget.Toast.makeText(this,text,android.widget.Toast.LENGTH_LONG).show();
            try{
                android.os.Vibrator v=(android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
                if(v!=null&&v.hasVibrator())v.vibrate(android.os.VibrationEffect.createOneShot(350,android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            }catch(RuntimeException ignored){}
            try{
                android.media.ToneGenerator tone=new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION,70);
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP,250);
                ui.postDelayed(tone::release,500);
            }catch(RuntimeException ignored){}
        }else{
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("timer-alerts","Timer alerts",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open=PendingIntent.getActivity(this,3,new Intent(this,MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(notificationId,new Notification.Builder(this,"timer-alerts").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("RefereeSync").setContentText(text).setContentIntent(open)
                .setAutoCancel(true).setLocalOnly(true).build());
        }
    }
    private final MatchAlerts alerts=new MatchAlerts();
    private String actionText="",actionId="";
    private long actionAt;
    void undoAction(String id){
        if(session.state==null||id.isEmpty())return;
        MatchState.Edit last=null;for(MatchState.Edit e:session.state.incidents().values())last=e;
        if(last==null||!last.id.equals(id)){session.notice="A newer event exists; use Undo last event";return;}
        session.edit("REMOVE",last.team,last.id);
    }
    private void notifyAction(String message){
        if(message.isEmpty())return;
        ui.post(()->{
            if(MainActivity.visible){
                android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    !=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(
                new NotificationChannel("match-actions","Match actions",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,"match-actions"):new Notification.Builder(this);
            nm.notify(72,b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("RefereeSync")
                .setContentText(message).setContentIntent(open).setAutoCancel(true)
                .setOnlyAlertOnce(false).setVisibility(Notification.VISIBILITY_PRIVATE).build());
        });
    }
    // Optional Wear OS bridge is present in the Gradle companion build only.
    // The standalone phone APK has no dependency on Google Play services.
    private java.lang.reflect.Method wearPublisher;
    private boolean wearChecked=false;
    private String lastWearKey="";
    private long lastWearAt=0;
    private void publishWear(boolean force){
        if(!wearChecked){
            wearChecked=true;
            try{wearPublisher=Class.forName("uk.co.refereesync.WearBridge")
                .getMethod("publish",android.content.Context.class,byte[].class);}
            catch(ReflectiveOperationException ignored){}
        }
        if(wearPublisher==null)return;
        MatchState state=session==null?null:session.state;
        String key=state==null?"empty":state.session+":"+state.revision+":"+state.epoch;
        long t=SystemClock.elapsedRealtime();
        if(!force&&key.equals(lastWearKey)&&(state==null||t-lastWearAt<30000))return;
        try{
            byte[] payload=state==null?new byte[]{0}:WearFrames.copy(state,System.currentTimeMillis()).encode();
            wearPublisher.invoke(null,this,payload);
            lastWearKey=key;lastWearAt=t;
        }catch(ReflectiveOperationException|RuntimeException e){
            DiagLog.w("WEAR","Watch projection unavailable");
        }
    }
    public void refreshWear(){perform(s->s.publishWear(true));}
    /** Watch requests are bound to one match and a stable event ID. Never
     * acknowledge a card until it exists in the phone's match journal. */
    public void submitWearCard(byte[] bytes,Consumer<Integer> reply){
        WearCommand command;
        try{command=WearCommand.decode(bytes);}catch(RuntimeException e){reply.accept(2);return;}
        if(engine==null){reply.accept(3);return;}
        engine.post(()->{
            try{
                if(session==null||session.state==null||!session.state.session.equals(command.match.toString())){
                    reply.accept(2);return;
                }
                String id=command.id.toString();
                if(session.state.contains(id)){reply.accept(1);return;}
                int status=session.intentStatus(id);
                if(status==2){reply.accept(3);return;}
                long age=System.currentTimeMillis()-command.created;
                if(status==0){
                    if(age < -30000 || age > 172800000L || command.at>session.state.elapsed()+5000 || !fatal.isEmpty() || session.hasUnresolvedWork() ||
                       (!session.canEdit()&&(!session.connected||!session.ready||session.frozen))){
                        reply.accept(2);return;
                    }
                    session.editAt(command.kind(),command.team(),command.target(),id,command.at,command.created);
                    publish();
                }
                checkWearCard(command,reply,0);
            }catch(RuntimeException e){reply.accept(3);}
        });
    }
    private void checkWearCard(WearCommand c,Consumer<Integer> reply,int attempt){
        if(session==null||session.state==null||!session.state.session.equals(c.match.toString())){
            reply.accept(2);return;
        }
        String id=c.id.toString();
        if(session.state.contains(id)){reply.accept(1);return;}
        int status=session.intentStatus(id);
        if(status==2||attempt>=40){reply.accept(3);return;}
        if(status==0){reply.accept(2);return;}
        engine.postDelayed(()->checkWearCard(c,reply,attempt+1),300);
    }
    private String lastSignature="";
    private void publish(){
        MatchState st=session==null?null:session.state;
        String alert=alerts.update(st);
        if(!alert.isEmpty()){
            actionText=alert;actionAt=SystemClock.elapsedRealtime();actionId="";
            if(st!=null&&!st.log.isEmpty()){
                MatchState.Edit last=st.log.get(st.log.size()-1);
                if(st.incidents().containsKey(last.id))actionId=last.id;
            }
            if(getSharedPreferences("ui",MODE_PRIVATE).getBoolean("actionNotifications",false))notifyAction(alert);
        }else if(st==null){actionText="";actionId="";actionAt=0;}
        publishProjection();publishWear(false);
        String sig=signature();if(sig.equals(lastSignature))return;lastSignature=sig;
        ViewState v=new ViewState(this);latest.set(v);lastHealth=v.health;lastCode=v.code;
        if(posted.compareAndSet(false,true))ui.post(()->{
            posted.set(false);Consumer<ViewState> o=observer;if(o!=null)o.accept(latest.get());
        });
    }
    /** Commands are serialized with incoming frames, persistence and ownership changes. */
    public void perform(Consumer<MatchService> action){
        if(engine==null)return;
        engine.post(()->{
            try{if(session!=null)action.accept(this);}
            catch(RuntimeException e){DiagLog.e("ENGINE","command failed "+e.getClass().getSimpleName());
                if(session!=null){session.frozen=true;session.quarantined=true;session.notice="Operation failed; review sync state";}
                if(active!=null)active.stop();}
            publish();
        });
    }
    private void initialize(){
        DiagLog.init(this);prefs=getSharedPreferences("match",MODE_PRIVATE);
        fieldPrefs=getSharedPreferences("field-test",MODE_PRIVATE);
        fieldRun.restore(fieldPrefs.getString("state",""));
        // Never delete the durable journal on service creation.
        independentMode=prefs.getBoolean("keepIndependent",false);

        journal=new JournalStore(new File(getFilesDir(),"journal-v1"));
        bluetooth=BluetoothAdapter.getDefaultAdapter()==null?null:new BluetoothLink(BluetoothAdapter.getDefaultAdapter(),this,engine);
        wifi=new WifiLink(this,this,engine);nearby=new NearbyLink(this,engine,this);internet=new InternetLink(engine,this);active=null;
        try{
            JournalStore.Loaded loaded=journal.load();String saved=loaded==null?"":loaded.value;
            boolean fallback=loaded!=null&&loaded.fallback;
            if(loaded==null){
                MatchStore.Loaded legacy=new MatchStore(new File(getFilesDir(),"match-store")).load();
                saved=legacy==null?prefs.getString("session",""):legacy.value;
                fallback=legacy!=null&&legacy.fallback;
            }
            if(saved!=null&&!saved.isEmpty()){
                session=make(Wire.unpack(saved)[0].equals("H"));session.restore(saved);
                if(fallback)session.holdForRecovery();
                else if(session.state!=null&&!independentMode)session.holdForRestart();
                else if(session.state!=null&&session.state.running)session.holdForRestart();
                if(!fallback)journal.save(session.save());
            }
        }catch(Exception e){fatal="Saved match needs manual recovery. Files preserved.";DiagLog.e("STORE","restore failed");}
        if(session==null)session=make(false);
        outage=new Outage(now,s->{if(active!=null)active.send(s);},
            ()->{session.disconnected();session.notice="Simulated connection drop";},
            ()->{session.connected();session.notice="Simulated link restored";},
            ()->{if(active!=null)active.stop();session.disconnected();session.notice="Simulation timed out";},
            s->DiagLog.i("SIM",s));
    }
    private Session make(boolean host){
        return new Session(host,now,s->{if(active!=null)active.send(s);},this::save,s->DiagLog.i("SESSION",s));
    }
    private void save(){
        if(fatal.length()>0)throw new IllegalStateException(fatal);
        try{journal.save(session.save());}
        catch(Exception e){fatal="Storage failure. Editing paused; preserve the match files.";
            session.frozen=true;session.quarantined=true;session.notice=fatal;
            if(active!=null)active.stop();throw new IllegalStateException(fatal,e);}
    }
    private final Runnable tick=new Runnable(){public void run(){
        try{
            if(session!=null&&fatal.isEmpty()){
                if(outage!=null)outage.tick();
                String old=session.notice;
                checkTimerAlerts();
                if(session.checkTimeouts()){
                    if(outage!=null)outage.reset();
                    if(active==nearby&&nearby!=null)nearby.recover();
                    else if(active==internet&&internet!=null)internet.recover();
                    else {if(active!=null)active.stop();closed("Connection timed out");}
                }
                checkPeriodAlert();publishWear(false);
                if(fieldRun.active()&&fieldRun.sample(fieldSample(),System.currentTimeMillis(),SystemClock.elapsedRealtime()))saveField();
                // Persist the offline duration evidence even if the state is otherwise unchanged.
                String code=wifi==null?"":wifi.pairingCode();
                if(!old.equals(session.notice)||!session.syncHealth().equals(lastHealth)||!code.equals(lastCode))publish();
            }
        }catch(RuntimeException e){DiagLog.e("ENGINE","tick failed");publish();}
        engine.postDelayed(this,250);
    }};
    @Override public void opened(String name,String address){
        if(taskClosing){if(active!=null)active.stop();return;}
        retryScheduled=false;retryToken++;
        if(session.connected){try{session.disconnected();}catch(RuntimeException e){fatal="Storage failure; editing paused";publish();return;}}
        if(session.host&&active==bluetooth){
            String peer=prefs.getString("peer","");
            if(!peer.isEmpty()&&!peer.equals(address)){stopLink();session.notice="Different Bluetooth peer rejected";publish();return;}
            prefs.edit().putString("peer",address).apply();
        }
        try{session.connected();session.notice=name+" connected";}catch(RuntimeException e){fatal="Storage failure; editing paused";}
        publish();
    }
    private Session endingSession;
    private void handleSharedEnd(){
        Session current=session;
        int disposition=current==null?0:current.sharedEndDisposition();
        if(disposition==0||endingSession==current)return;
        endingSession=current;
        // Give the ordered transport time to flush the reply before closing it.
        engine.postDelayed(()->{
            if(session!=current||taskClosing)return;
            if(disposition==1){
                independent();
                if(independentMode)session.notice="Other phone ended sharing; this match is independent";
            }else {
                newJoin();session.notice="Shared match ended; other phone continues independently";
            }
            endingSession=null;save();publish();
        },disposition==1?1000:300);
    }
    @Override public void frame(String frame){
        if(taskClosing)return;
        try{if(outage==null||!outage.consume(frame))session.receive(frame);
            handleSharedEnd();
            if(!session.host&&session.ready&&!session.quarantined)retryBudget.reset();
        }
        catch(RuntimeException e){fatal="Storage or protocol failure; editing paused";session.frozen=true;session.quarantined=true;if(active!=null)active.stop();}
        publish();
    }
    @Override public void status(String stage){
        if(session!=null&&!session.connected){session.notice=stage;publish();}
    }
    @Override public void closed(String reason){
        if(taskClosing)return;
        if(session!=null&&session.sharedEndDisposition()!=0){handleSharedEnd();return;}
        if(outage!=null)outage.reset();
        try{session.disconnected();session.notice=reason;}catch(RuntimeException e){fatal="Storage failure; editing paused";}
        if(fatal.isEmpty()&&!session.host&&(retryDevice!=null||!retryIp.isEmpty())&&!retryScheduled){
            long delay=retryBudget.nextDelayMs();
            if(delay<0){session.notice=reason+" · retries exhausted; connect manually";publish();return;}
            retryScheduled=true;int token=retryToken;
            session.notice=reason+" · retry in "+(delay/1000)+"s";
            engine.postDelayed(()->{
                if(token!=retryToken||!retryScheduled)return;
                retryScheduled=false;session.notice="Reconnecting";
                if(active==wifi&&!retryIp.isEmpty())wifi.connect(retryIp,retryCode);
                else if(active==bluetooth&&retryDevice!=null)bluetooth.connect(retryDevice);
                publish();
            },delay);
        }
        publish();
    }
    void stopLink(){
        retryToken++;retryScheduled=false;retryBudget.reset();retryIp="";retryCode="";retryDevice=null;
        if(outage!=null)outage.reset();if(active!=null)active.stop();session.disconnected();
    }
    void newHost(boolean useWifi){
        archiveCurrent();
        independentMode=false;prefs.edit().remove("keepIndependent").commit();
        if(!fatal.isEmpty())return;
        stopLink();session=make(true);prefs.edit().remove("peer").apply();
        active=useWifi?wifi:bluetooth;save();
        if(active==null){session.notice="Bluetooth unavailable";return;}
        session.notice="Listening";if(useWifi)wifi.listen();else bluetooth.listen();
    }
    void newAutoHost(){
        archiveCurrent();
        independentMode=false;prefs.edit().remove("keepIndependent").commit();
        if(!fatal.isEmpty())return;
        stopLink();session=make(true);prefs.edit().remove("peer").apply();
        active=wifi;save();session.notice="Advertising nearby match";wifi.listen(true);
    }
    void discover(){
        if(session.host)return;
        stopLink();active=wifi;session.notice="Searching for nearby matches";wifi.search();
    }
    void joinDiscovered(String ip,String pin){
        if(session.host)return;
        stopLink();active=wifi;session.notice="Connecting to selected match";
        // A fresh confirmation is required on every new connection.
        wifi.connect(ip,pin,true);
    }
    void confirmLink(boolean yes){
        if(active==internet&&internet!=null)internet.confirm(yes);
        else if(active==nearby&&nearby!=null)nearby.confirm(yes);
        else if(wifi!=null)wifi.confirmPair(yes);
    }
    void startNearbyHost(){
        archiveCurrent();
        independentMode=false;prefs.edit().remove("keepIndependent").commit();
        if(!fatal.isEmpty())return;
        stopLink();session=make(true);prefs.edit().remove("peer").apply();
        active=nearby;save();nearby.host();
    }
    void shareInternet(){
        if(independentMode||!fatal.isEmpty()||session.connected||!session.host||session.hasUnresolvedWork())return;
        stopLink();active=internet;session.notice="Creating internet room";internet.host();
    }
    void joinInternet(String code){
        if(independentMode||!fatal.isEmpty()||session.state!=null||!code.matches("[A-F0-9]{32}"))return;
        stopLink();active=internet;session.notice="Connecting to internet room";internet.join(code);
    }
    boolean canSwitchTransport(){
        return !taskClosing&&fatal.isEmpty()&&session!=null&&session.ready&&
            !session.frozen&&!session.hasUnresolvedWork();
    }
    void refreshDiscovery(){
        if(active==nearby&&nearby!=null)nearby.refreshLocation();
    }
    void findNearby(){
        if(session.host)return;
        stopLink();active=nearby;nearby.search();
    }
    void selectNearby(String key){if(active==nearby)nearby.select(key);}
    void listen(boolean useWifi){
        if(independentMode||!session.host)return;stopLink();active=useWifi?wifi:bluetooth;
        if(active==null){session.notice="Bluetooth unavailable";return;}
        session.notice="Listening";if(useWifi)wifi.listen();else bluetooth.listen();
    }
    void joinWifi(String ip,String code){
        if(session.host)return;stopLink();active=wifi;session.notice="Connecting";retryIp=ip;retryCode=code;wifi.connect(ip,code);
    }
    void joinBluetooth(BluetoothDevice d){
        if(session.host||bluetooth==null)return;stopLink();active=bluetooth;session.notice="Connecting";retryDevice=d;bluetooth.connect(d);
    }
    void newJoin(){
        archiveCurrent();
        independentMode=false;prefs.edit().remove("keepIndependent").commit();
        stopLink();session=make(false);prefs.edit().remove("peer").apply();save();
    }
    void end(){
        stopLink();session.notice="Connection stopped";
        ui.post(()->{stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;stopSelf();});
    }
    void simulate(int seconds){if(outage!=null&&session.connected&&session.ready)outage.begin(seconds);}
    private void archiveCurrent(){
        if(session==null||session.state==null)return;
        try{new MatchArchive(new File(getFilesDir(),"match-archive")).save(session.state);}
        catch(Exception e){session.notice="Could not archive match; end cancelled";throw new IllegalStateException(e);}
    }
    void recoverIndependent(){
        if(!session.releaseRecoveryForLocal()){session.notice="Recovery needs review; export the match before continuing";return;}
        independent();
    }
    void independent(){
        if(session.state==null)return;
        if(session.hasUnresolvedWork()){session.notice="Resolve pending changes before working independently";return;}
        MatchState local=session.state.detach(now);
        stopLink();active=null;session=make(true);session.state=local;
        independentMode=true;session.notice="Working independently; current match retained";
        prefs.edit().remove("peer").putBoolean("keepIndependent",true).commit();save();
    }
    /** Removing the app from Recents is an explicit end to this lab link.
     * Merely going Home or locking the screen still keeps the foreground link.
     * Close transports on the serial engine and suppress late reconnect callbacks. */
    @Override public void onTaskRemoved(Intent rootIntent){
        taskClosing=true;
        if(engine!=null)engine.post(()->{
            try{
                if(session!=null){stopLink();session.notice="App closed; connection stopped";save();}
            }catch(RuntimeException e){DiagLog.e("SERVICE","Task removal save failed");}
            ui.post(()->{stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;stopSelf();});
        });
        else {stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
        super.onTaskRemoved(rootIntent);
    }
    @Override public void onDestroy(){
        if(engine!=null)engine.post(()->{
            engine.removeCallbacks(tick);
            if(bluetooth!=null)bluetooth.destroy();if(wifi!=null)wifi.destroy();if(nearby!=null)nearby.destroy();if(internet!=null)internet.destroy();
            try{if(session!=null)session.disconnected();}catch(RuntimeException ignored){}
            thread.quitSafely();
        });
        observer=null;integrationObserver=null;super.onDestroy();
    }
}
