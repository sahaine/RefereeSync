package uk.co.refereesync.wear;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.net.Uri;
import android.view.WindowManager;
import android.widget.*;
import com.google.android.gms.wearable.*;
import uk.co.refereesync.*;
import java.util.*;

/** Offline-capable match view. Queued events remain provisional until confirmed. */
public final class MatchWatchActivity extends Activity implements DataClient.OnDataChangedListener,
        SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String PATH="/refsync/v1/match";
    private MatchFace face;
    private WearFrame frame;
    private PeriodAlert periodAlert;
    private TimerAlerts timerAlerts;
    private String alertText="";
    private boolean linked,started;
    private int ticks;
    private long alertUntil;
    private String notice="";
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){
        if(!started)return;
        ticks++;if(ticks%15==0)refreshNodes(false);
        if(ticks%5==0)WatchSync.flush(MatchWatchActivity.this,false);
        update();handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        periodAlert=new PeriodAlert(WatchStore.periodAlert(this));
        timerAlerts=WatchStore.timerAlerts(this);
        frame=WatchStore.frame(this);
        face=new MatchFace(this,this::chooseAction,this::chooseCardForSide);face.setOnLongClickListener(v->{menu();return true;});
        setContentView(face);update();
    }
    @Override protected void onStart(){
        super.onStart();started=true;
        WatchStore.preferences(this).registerOnSharedPreferenceChangeListener(this);
        Wearable.getDataClient(this).addListener(this);
        Wearable.getDataClient(this).getDataItems(Uri.parse("wear://*"+PATH),DataClient.FILTER_LITERAL)
            .addOnSuccessListener(items->{
                try{for(DataItem item:items)if(PATH.equals(item.getUri().getPath()))WatchStore.frame(this,item.getData());}
                finally{items.release();}
            });
        refreshNodes(true);WatchSync.schedule(this);handler.post(tick);
    }
    private void refreshNodes(boolean request){
        Wearable.getNodeClient(this).getConnectedNodes().addOnSuccessListener(nodes->{
            if(!started)return;linked=!nodes.isEmpty();
            if(request)for(Node n:nodes)Wearable.getMessageClient(this)
                .sendMessage(n.getId(),"/refsync/v1/request",new byte[0]);
            if(linked)WatchSync.flush(this,true);update();
        }).addOnFailureListener(e->{if(started){linked=false;update();}});
    }
    @Override protected void onStop(){
        started=false;handler.removeCallbacks(tick);
        WatchStore.preferences(this).unregisterOnSharedPreferenceChangeListener(this);
        Wearable.getDataClient(this).removeListener(this);super.onStop();
    }
    @Override public void onDataChanged(DataEventBuffer events){
        for(DataEvent e:events)if(PATH.equals(e.getDataItem().getUri().getPath())){
            if(e.getType()==DataEvent.TYPE_DELETED)WatchStore.frame(this,new byte[]{0});
            else WatchStore.frame(this,e.getDataItem().getData());
        }
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String key){
        if("frame".equals(key)||"outbox".equals(key)){frame=WatchStore.frame(this);update();}
    }
    private boolean live(){
        long now=System.currentTimeMillis();
        return linked&&frame!=null&&now>=frame.wall-5000&&now-frame.wall<75000;
    }
    private void update(){
        if(face==null)return;
        long now=System.currentTimeMillis();
        if(frame!=null&&periodAlert.observe(frame.matchId.toString(),frame.period,
                Math.max(0,frame.periodEnd-frame.elapsedAt(now)),frame.running)){
            WatchStore.periodAlert(this,periodAlert.lastFired());alertText="2 MIN LEFT";alertUntil=now+5000;
            try{
                android.os.Vibrator v=(android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
                if(v!=null&&v.hasVibrator())v.vibrate(android.os.VibrationEffect.createOneShot(350,
                    android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            }catch(RuntimeException ignored){}
        }else if(frame==null)periodAlert.observe("",0,0,false);
        WearOutbox q=WatchStore.queue(this);
        WearFrame projected=q.project(frame,now);
        if(projected!=null){
            Map<String,Long> left=new HashMap<>();
            for(WearFrame.Penalty p:projected.penalties)
                left.put(p.side+":"+p.kind+":"+p.end,projected.remaining(p,now));
            if(!timerAlerts.observe(projected.matchId.toString(),left).isEmpty()){
                WatchStore.saveTimerAlerts(this,timerAlerts);alertText="PENALTY ENDED";alertUntil=now+5000;
                try{
                    android.os.Vibrator v=(android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
                    if(v!=null&&v.hasVibrator())v.vibrate(android.os.VibrationEffect.createOneShot(350,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                }catch(RuntimeException ignored){}
            }
        }else timerAlerts.observe("",Collections.emptyMap());
        int review=0;for(WearOutbox.Entry e:q.entries)if(e.status==WearOutbox.REVIEW)review++;
        String message=now<alertUntil?alertText:review>0?"REVIEW · "+review:
            !q.entries.isEmpty()?"QUEUED · "+q.entries.size():!live()&&frame!=null?"OFFLINE · EST.":notice;
        face.setFrame(projected,live(),message);
    }
    private void chooseAction(){
        if(frame==null){
            new AlertDialog.Builder(this).setMessage("Open a match on the phone once to load it here.")
                .setPositiveButton("OK",null).show();return;
        }
        UUID match=frame.matchId;
        new AlertDialog.Builder(this).setTitle(live()?"Add event":"Add event · offline estimate")
            .setItems(new String[]{"Goal","Card"},(d,choice)->chooseTeam(match,choice==0)).show();
    }
    private void chooseCardForSide(int side){
        if(frame==null){chooseAction();return;}
        UUID match=frame.matchId;
        new AlertDialog.Builder(this).setTitle(side==0?"Home · Add card":"Away · Add card")
            .setItems(new String[]{"Green","Yellow","Red"},(d,k)->
                new AlertDialog.Builder(this).setTitle("Reason (optional)")
                    .setItems(IncidentDetails.reasonLabels(),(x,r)->enter(match,side,k+1,r)).show()).show();
    }
    private void chooseTeam(UUID match,boolean goal){
        new AlertDialog.Builder(this).setTitle(goal?"Goal · team":"Card · team")
            .setItems(new String[]{"Home","Away"},(d,side)->{
                if(goal)enter(match,side,4,0);
                else new AlertDialog.Builder(this).setTitle("Card colour")
                    .setItems(new String[]{"Green","Yellow","Red"},(x,k)->
                        new AlertDialog.Builder(this).setTitle("Reason (optional)")
                        .setItems(IncidentDetails.reasonLabels(),(y,r)->enter(match,side,k+1,r)).show()).show();
            }).show();
    }
    private void enter(UUID match,int side,int kind,int reason){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        EditText player=new EditText(this);player.setHint(kind==4?"Player (optional)":"Player number");
        player.setSingleLine(true);player.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);box.addView(player);
        EditText duration=new EditText(this);duration.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        if(kind==1||kind==2){duration.setHint("Seconds");duration.setText(kind==1?"120":"300");box.addView(duration);}
        AlertDialog d=new AlertDialog.Builder(this).setTitle(kind==4?"Goal details":"Card details")
            .setView(box).setPositiveButton("Record",null).setNegativeButton("Cancel",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            try{
                if(frame==null||!frame.matchId.equals(match)){player.setError("Match changed");return;}
                String raw=player.getText().toString().trim();
                int number=kind==4&&raw.isEmpty()?-1:Integer.parseInt(raw);
                int seconds=kind==1||kind==2?Integer.parseInt(duration.getText().toString()):0;
                long wall=System.currentTimeMillis(),at=frame.elapsedAt(wall);
                WatchStore.add(this,new WearCommand(match,UUID.randomUUID(),kind,side,number,seconds,reason,wall,at));
                notice="";d.dismiss();WatchSync.schedule(this);WatchSync.flush(this,true);update();
            }catch(RuntimeException e){player.setError("Check player, duration or queue capacity");}
        }));d.show();
    }
    private void menu(){
        new AlertDialog.Builder(this).setTitle("Match")
            .setItems(new String[]{"Penalties","Queued events"},(d,i)->{if(i==0)showPenalties();else showQueue();}).show();
    }
    private void showPenalties(){
        WearFrame shown=WatchStore.queue(this).project(frame,System.currentTimeMillis());if(shown==null)return;
        long now=System.currentTimeMillis();StringBuilder text=new StringBuilder();
        for(int side=0;side<2;side++){
            text.append(side==0?"HOME\n":"AWAY\n");boolean any=false;
            for(WearFrame.Penalty p:shown.penalties)if(p.side==side&&shown.visible(p,now)){
                any=true;text.append(p.kind==1?"Green":p.kind==2?"Yellow":"Red")
                    .append(" · ");
                long left=shown.signedRemaining(p,now);
                if(left<=0)text.append("-").append(MatchFace.time(-left));
                else text.append(MatchFace.time(left));
                text.append("\n");
            }
            if(!any)text.append("None\n");text.append("\n");
        }
        new AlertDialog.Builder(this).setTitle("Penalties").setMessage(text.toString().trim())
            .setPositiveButton("Close",null).show();
    }
    private void showQueue(){
        WearOutbox q=WatchStore.queue(this);
        if(q.entries.isEmpty()){
            new AlertDialog.Builder(this).setMessage("No queued events").setPositiveButton("OK",null).show();return;
        }
        String[] labels=new String[q.entries.size()];
        for(int i=0;i<labels.length;i++){
            WearOutbox.Entry e=q.entries.get(i);WearCommand c=e.command;
            labels[i]=(c.side==0?"Home ":"Away ")+(c.kind==4?"Goal":c.kind==1?"Green":c.kind==2?"Yellow":"Red")+
                (e.status==WearOutbox.REVIEW?" · Review":e.status==WearOutbox.ACKED?" · Confirmed":" · Queued");
        }
        new AlertDialog.Builder(this).setTitle("Queued events").setItems(labels,(d,i)->{
            WearOutbox.Entry e=q.entries.get(i);UUID id=e.command.id;
            new AlertDialog.Builder(this).setMessage("Check the phone before discarding; it may already have been recorded.")
                .setPositiveButton("Retry",(x,y)->{WatchStore.retry(this,id);WatchSync.schedule(this);WatchSync.flush(this,true);update();})
                .setNegativeButton("Close",null).setNeutralButton("Discard",(x,y)->
                    new AlertDialog.Builder(this).setMessage("Discard this local entry?")
                        .setPositiveButton("Discard",(a,b)->{WatchStore.discard(this,id);update();})
                        .setNegativeButton("Cancel",null).show()).show();
        }).show();
    }
}
