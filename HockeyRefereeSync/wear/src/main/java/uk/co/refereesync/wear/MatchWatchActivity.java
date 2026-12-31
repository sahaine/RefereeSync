package uk.co.refereesync.wear;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.net.Uri;
import android.view.WindowManager;
import android.widget.*;
import com.google.android.gms.wearable.*;
import uk.co.refereesync.*;
import java.util.*;

/** Phone-authoritative match screen. Card commands are acknowledged and deduplicated. */
public final class MatchWatchActivity extends Activity implements DataClient.OnDataChangedListener,
        MessageClient.OnMessageReceivedListener {
    private static final String PATH="/refsync/v1/match";
    private MatchFace face;
    private WearFrame frame;
    private WearCommand pending;
    private boolean linked,started;
    private int ticks;
    private PeriodAlert periodAlert;
    private long alertUntil;
    private String notice="";
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){
        if(!started)return;
        ticks++;
        if(ticks%15==0)refreshNodes(false);
        if(pending!=null&&ticks%5==0&&System.currentTimeMillis()-pending.created<60000)sendCard();
        update();handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        periodAlert=new PeriodAlert(getSharedPreferences("watch",MODE_PRIVATE).getString("periodAlert",""));
        face=new MatchFace(this,this::addCard);face.setOnLongClickListener(v->{showPenalties();return true;});
        setContentView(face);
        String saved=getSharedPreferences("watch",MODE_PRIVATE).getString("pending","");
        if(!saved.isEmpty())try{pending=WearCommand.decode(android.util.Base64.decode(saved,android.util.Base64.NO_WRAP));}
        catch(RuntimeException ignored){clearPending();}
    }
    @Override protected void onStart(){
        super.onStart();started=true;
        Wearable.getDataClient(this).addListener(this);
        Wearable.getMessageClient(this).addListener(this);
        Wearable.getDataClient(this).getDataItems(Uri.parse("wear://*"+PATH),DataClient.FILTER_LITERAL)
            .addOnSuccessListener(items->{
                try{for(DataItem item:items)if(PATH.equals(item.getUri().getPath()))accept(item.getData());}
                finally{items.release();}
            });
        refreshNodes(true);handler.post(tick);
    }
    private void refreshNodes(boolean request){
        Wearable.getNodeClient(this).getConnectedNodes().addOnSuccessListener(nodes->{
            if(!started)return;
            linked=!nodes.isEmpty();
            if(request)for(Node node:nodes)Wearable.getMessageClient(this)
                .sendMessage(node.getId(),"/refsync/v1/request",new byte[0]);
            if(request&&pending!=null)sendCard();
            update();
        }).addOnFailureListener(e->{if(started){linked=false;update();}});
    }
    private void update(){
        long now=System.currentTimeMillis();
        if(live()){
            long remaining=Math.max(0,frame.periodEnd-frame.elapsedAt(now));
            if(periodAlert.observe(frame.matchId.toString(),frame.period,remaining,frame.running)){
                getSharedPreferences("watch",MODE_PRIVATE).edit().putString("periodAlert",periodAlert.lastFired()).apply();
                alertUntil=now+5000;
                try{
                    android.os.Vibrator v=(android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
                    if(v!=null&&v.hasVibrator())v.vibrate(android.os.VibrationEffect.createOneShot(350,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                }catch(RuntimeException ignored){}
            }
        }else periodAlert.observe("",0,0,false);
        String message=now<alertUntil?"2 MIN LEFT":notice;
        if(pending!=null&&message.isEmpty())message=System.currentTimeMillis()-pending.created<60000?
            "Awaiting phone":"Check phone / retry";
        face.setFrame(frame,linked,message);
    }
    @Override protected void onStop(){
        started=false;handler.removeCallbacks(tick);
        Wearable.getDataClient(this).removeListener(this);
        Wearable.getMessageClient(this).removeListener(this);super.onStop();
    }
    @Override public void onDataChanged(DataEventBuffer events){
        for(DataEvent e:events)if(PATH.equals(e.getDataItem().getUri().getPath())){
            if(e.getType()==DataEvent.TYPE_DELETED){frame=null;update();}
            else accept(e.getDataItem().getData());
        }
    }
    private void accept(byte[] bytes){
        if(bytes==null||!started)return;
        if(bytes.length==1&&bytes[0]==0){frame=null;update();return;}
        try{
            WearFrame next=WearFrame.decode(bytes);
            if(frame!=null&&next.wall<frame.wall)return;
            frame=next;update();
        }catch(IllegalArgumentException ignored){}
    }
    @Override public void onMessageReceived(MessageEvent event){
        if(!"/refsync/v1/card-ack".equals(event.getPath()))return;
        try{
            byte[] data=event.getData();UUID id=WearCommand.ackId(data);
            if(pending==null||!pending.id.equals(id))return;
            int status=WearCommand.ackStatus(data);
            if(status==1){clearPending();notice="Card recorded";}
            else if(status==2){clearPending();notice="Card not accepted";}
            else notice="Check phone / retry";
            update();
        }catch(IllegalArgumentException ignored){}
    }
    private boolean live(){
        long now=System.currentTimeMillis();
        return linked&&frame!=null&&now>=frame.wall-5000&&now-frame.wall<75000;
    }
    private void clearPending(){
        pending=null;getSharedPreferences("watch",MODE_PRIVATE).edit().remove("pending").commit();
    }
    private void sendCard(){
        if(pending==null||!started)return;
        WearCommand c=pending;
        if(System.currentTimeMillis()-c.created>120000){notice="Check phone / retry";update();return;}
        Wearable.getNodeClient(this).getConnectedNodes().addOnSuccessListener(nodes->{
            if(!started||pending!=c)return;
            for(Node node:nodes)Wearable.getMessageClient(this)
                .sendMessage(node.getId(),"/refsync/v1/card",c.encode());
            notice=nodes.isEmpty()?"Check phone / retry":"Awaiting phone";update();
        }).addOnFailureListener(e->{notice="Check phone / retry";update();});
    }
    private void addCard(){
        if(pending!=null){
            new AlertDialog.Builder(this).setTitle("Card not confirmed")
                .setMessage("Check the phone before discarding. Retrying uses the same card ID.")
                .setPositiveButton("Retry",(d,w)->sendCard())
                .setNegativeButton("Close",null)
                .setNeutralButton("Discard",(d,w)->new AlertDialog.Builder(this)
                    .setMessage("Discard this pending request? It may already be on the phone.")
                    .setPositiveButton("Discard",(x,y)->{clearPending();notice="";update();})
                    .setNegativeButton("Cancel",null).show()).show();return;
        }
        if(!live()){
            new AlertDialog.Builder(this).setMessage("Open the match on the connected phone first.")
                .setPositiveButton("OK",null).show();return;
        }
        final UUID match=frame.matchId;
        new AlertDialog.Builder(this).setTitle("Card · team")
            .setItems(new String[]{"Home","Away"},(d,side)->new AlertDialog.Builder(this)
                .setTitle("Card colour").setItems(new String[]{"Green","Yellow","Red"},
                (x,k)->new AlertDialog.Builder(this).setTitle("Reason")
                    .setItems(IncidentDetails.reasonLabels(),(y,r)->enterPlayer(match,side,k+1,r)).show()).show()).show();
    }
    private void enterPlayer(UUID match,int side,int kind,int reason){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        EditText player=new EditText(this);player.setHint("Player number");player.setSingleLine(true);
        player.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);box.addView(player);
        EditText duration=new EditText(this);duration.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        if(kind!=3){duration.setHint("Seconds");duration.setText(kind==1?"120":"300");box.addView(duration);}
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Card details").setView(box)
            .setPositiveButton("Record",null).setNegativeButton("Cancel",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            try{
                if(!live()||!frame.matchId.equals(match)){player.setError("Match changed or phone disconnected");return;}
                int number=Integer.parseInt(player.getText().toString());
                int seconds=kind==3?0:Integer.parseInt(duration.getText().toString());
                pending=new WearCommand(match,UUID.randomUUID(),kind,side,number,seconds,reason,System.currentTimeMillis());
                String encoded=android.util.Base64.encodeToString(pending.encode(),android.util.Base64.NO_WRAP);
                if(!getSharedPreferences("watch",MODE_PRIVATE).edit().putString("pending",encoded).commit()){
                    pending=null;player.setError("Could not save request");return;
                }
                notice="Awaiting phone";d.dismiss();sendCard();update();
            }catch(RuntimeException e){player.setError("Enter a player and valid duration");}
        }));d.show();
    }
    private void showPenalties(){
        if(frame==null)return;
        long now=System.currentTimeMillis();StringBuilder text=new StringBuilder();
        for(int side=0;side<2;side++){
            text.append(side==0?"HOME\n":"AWAY\n");boolean any=false;
            for(WearFrame.Penalty p:frame.penalties)if(p.side==side&&frame.visible(p,now)){
                any=true;text.append(p.kind==1?"Green":p.kind==2?"Yellow":"Red")
                    .append(" · ").append(MatchFace.time(frame.remaining(p,now))).append("\n");
            }
            if(!any)text.append("None\n");text.append("\n");
        }
        new AlertDialog.Builder(this).setTitle("Penalties").setMessage(text.toString().trim())
            .setPositiveButton("Close",null).show();
    }
}
