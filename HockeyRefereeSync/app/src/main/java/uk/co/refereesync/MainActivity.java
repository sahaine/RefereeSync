package uk.co.refereesync;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import uk.co.refereesync.MatchState.Edit;

@SuppressLint("MissingPermission")
public final class MainActivity extends Activity {
    static volatile boolean visible;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private MatchService service;
    private MatchService.ViewState view;
    private LinearLayout body,top,screenShell;
    private TextView scoreLine,clock,periodClock,penaltyClock,totalClock,breakClock,cornerClock,healthLine,linkLine;
    private LinearLayout teamLabels;
    private TextView homePenalty,awayPenalty;
    private LinearLayout penaltyRow;
    private Button cornerTaken;
    private String penaltyStyle="";
    private String renderedKey="";
    private final LinkedHashMap<String,String[]> pendingPrompts=new LinkedHashMap<>();
    private AlertDialog scorerDialog;
    private EditText scorerNumber;
    private String[] scorerActive;
    private boolean uiStarted=false;
    private final Set<String> pendingCards=new HashSet<>(),submittedCards=new HashSet<>();
    private void savePendingCards(){
        getSharedPreferences("ui",MODE_PRIVATE).edit().putStringSet("pendingCards",new HashSet<>(pendingCards)).apply();
    }
    private ScrollView scroll;
    private boolean wantWifiDetails=false,testsRunning=false,advanced=false;
    // Lab diagnostics remain in source, hidden from operators.
    private boolean showDiagnostics=false,optionsOpen=false;
    private int playerPromptSeconds(){return getSharedPreferences("ui",MODE_PRIVATE)
        .getInt("playerPromptSeconds",PlayerPromptPolicy.DEFAULT);}
    private AlertDialog playerOptionsDialog;
    private void configurePlayerPrompt(){
        EditText input=new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setTag("player-prompt-timeout");
        input.setText(Integer.toString(playerPromptSeconds()));input.setSelectAllOnFocus(true);
        LinearLayout box=form();box.addView(label("Goal prompt: 0 keeps open, -1 disables. Cards always require a player.",14,muted,false));box.addView(input);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Player details timeout").setView(box)
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        playerOptionsDialog=d;d.setOnDismissListener(x->playerOptionsDialog=null);
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            try{int seconds=PlayerPromptPolicy.validate(Integer.parseInt(input.getText().toString().trim()));
                getSharedPreferences("ui",MODE_PRIVATE).edit().putInt("playerPromptSeconds",seconds).apply();
                if(seconds==-1){
                    pendingPrompts.entrySet().removeIf(e->e.getValue()[1].equals("GOAL"));
                    if(scorerDialog!=null&&scorerActive!=null&&scorerActive[1].equals("GOAL"))scorerDialog.dismiss();
                }
                d.dismiss();render();
            }catch(RuntimeException e){input.setError("Enter -1 to 3600");}
        }));d.show();
    }
    private Runnable afterPermission,nearbyAction;
    private boolean nearbyHost;
    private static final int NEARBY_PERMISSION=31,DISCOVERABLE=32,ENABLE_NEARBY=33,LOCATION_PERMISSION=34;
    private String shownCode="";
    private String shownConfirmation="";
    private AlertDialog pairingDialog;
    private String[] pendingQr;
    private String pendingInternet;
    private static final int PERMISSION=10,ENABLE=11,NOTIFICATIONS=12;
    private final int navy=0xff14232f,orange=0xfff47a20,muted=0xff506474;
    private final Consumer<MatchService.ViewState> observer=v->{
        view=v;
        if(!uiKey(v).equals(renderedKey))render();else updateLiveLabels();
        showPendingScorer();
        if(v.confirmation.isEmpty()){
            shownConfirmation="";
            if(pairingDialog!=null){pairingDialog.dismiss();pairingDialog=null;}
        }else if(!v.confirmation.equals(shownConfirmation)){
            if(pairingDialog!=null)pairingDialog.dismiss();
            shownConfirmation=v.confirmation;
            pairingDialog=new AlertDialog.Builder(this).setTitle("Confirm linking code")
                .setMessage("Linking code: "+v.confirmation+"\n\nOnly confirm if this exact code is shown on the other operator's phone.")
                .setPositiveButton("Codes match",(d,w)->run(s->s.confirmLink(true),false))
                .setNegativeButton("Reject",(d,w)->run(s->s.confirmLink(false),false))
                .setOnCancelListener(d->run(s->s.confirmLink(false),false)).show();
        }
        if(wantWifiDetails&&!v.code.isEmpty()&&!v.code.equals(shownCode)){
            wantWifiDetails=false;shownCode=v.code;showWifi(v);
        }
    };
    private final ServiceConnection binding=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){
            service=((MatchService.LocalBinder)b).service();service.observe(observer);
            if(pendingInternet!=null){String code=pendingInternet;pendingInternet=null;run(s->s.joinInternet(code),true);}
            if(pendingQr!=null){String[] p=pendingQr;pendingQr=null;run(s->s.joinWifi(p[0],p[1]),true);}
        }
        public void onServiceDisconnected(ComponentName n){service=null;view=null;render();}
    };
    private final Runnable tick=new Runnable(){public void run(){
        if(clock!=null&&view!=null&&view.state!=null){
            updateLiveLabels();
        }
        ui.postDelayed(this,250);
    }};
    // Match controls must not accidentally exit on an Android Back gesture.
    // Dialogs retain their own Back/Cancel handling.
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        // Keep the pinned scoreboard inside the usable display, including notches.
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(0xfff1f4f6);
        int bars=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if(Build.VERSION.SDK_INT>=26)bars|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(
            getWindow().getDecorView().getSystemUiVisibility()|bars);
        if(Build.VERSION.SDK_INT>=28){
            WindowManager.LayoutParams attrs=getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attrs);
        }
        pendingCards.addAll(getSharedPreferences("ui",MODE_PRIVATE).getStringSet("pendingCards",Collections.emptySet()));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        render();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;uiStarted=true;bindService(new Intent(this,MatchService.class),binding,BIND_AUTO_CREATE);ui.post(tick);
        if(fieldOpen)startFieldPoll();
    }
    @Override protected void onStop(){
        visible=false;uiStarted=false;
        if(scorerDialog!=null){
            if(scorerActive!=null&&!scorerActive[1].equals("GOAL"))pendingPrompts.put(scorerActive[0],scorerActive);
            scorerDialog.dismiss();
        }
        if(service!=null)service.observe(null);
        if(pairingDialog!=null){pairingDialog.dismiss();pairingDialog=null;}shownConfirmation="";
        if(fieldPoll!=null)ui.removeCallbacks(fieldPoll);
        unbindService(binding);service=null;ui.removeCallbacks(tick);super.onStop();
    }
    private void run(Consumer<MatchService> action,boolean start){
        if(service==null){alert("Match service is not ready.");return;}
        if(start){
            try{startForegroundService(new Intent(this,MatchService.class).setAction(MatchService.START));}
            catch(RuntimeException e){alert("Android could not start the match service: "+e.getMessage());return;}
        }
        service.perform(action);
        if(start&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED&&
           !getSharedPreferences("ui",MODE_PRIVATE).getBoolean("askedNotifications",false)){
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("askedNotifications",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATIONS);
        }
    }
    private void bluetooth(Runnable r){
        BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();
        if(a==null){alert("Bluetooth unavailable.");return;}
        if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
            afterPermission=r;requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},PERMISSION);return;
        }
        if(!a.isEnabled()){
            afterPermission=r;startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),ENABLE);return;
        }
        r.run();
    }
    // Android may require an OS permission/discoverability prompt. The app
    // never asks operators to choose a transport or type an address.
    private void nearbyReady(){
        Runnable r=nearbyAction;nearbyAction=null;if(r==null)return;
        if(service!=null){r.run();return;}
        ui.postDelayed(()->{if(!isFinishing()&&!isDestroyed()){
            if(service!=null)r.run();else alert("Match service is not ready. Try again.");
        }},700);
    }
    private void nearbyPermissionReady(){
        BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();
        try{
            if(a!=null&&nearbyHost){
                Intent i=new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,300);
                startActivityForResult(i,DISCOVERABLE);return;
            }
            if(a!=null&&!a.isEnabled()){
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE),ENABLE_NEARBY);return;
            }
        }catch(RuntimeException ignored){}
        nearbyReady();
    }
    private void prepareNearby(boolean host,Runnable action){
        nearbyHost=host;nearbyAction=action;
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&
           !getSharedPreferences("ui",MODE_PRIVATE).getBoolean("askedDiscoveryLocation",false)){
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("askedDiscoveryLocation",true).apply();
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},LOCATION_PERMISSION);
            return;
        }
        prepareNearbyRadios();
    }
    private void prepareNearbyRadios(){
        boolean host=nearbyHost;
        if(BluetoothAdapter.getDefaultAdapter()==null){nearbyReady();return;}
        ArrayList<String> perms=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31){
            for(String p:new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE})
                if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)perms.add(p);
        }else if(!host&&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if(!perms.isEmpty())requestPermissions(perms.toArray(new String[0]),NEARBY_PERMISSION);
        else nearbyPermissionReady();
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] g){
        super.onRequestPermissionsResult(code,p,g);
        if(code==LOCATION_PERMISSION){prepareNearbyRadios();return;}
        if(code==NEARBY_PERMISSION){
            boolean granted=g.length>0;for(int x:g)granted&=x==PackageManager.PERMISSION_GRANTED;
            if(granted)nearbyPermissionReady();else nearbyReady();return;
        }
        if(code==PERMISSION){Runnable r=afterPermission;afterPermission=null;
            if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&r!=null)bluetooth(r);else alert("Nearby devices permission is required.");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==DISCOVERABLE||code==ENABLE_NEARBY){nearbyReady();return;}
        if(code==LogViewer.SAVE_REQUEST){LogViewer.saveResult(this,result,data);return;}
        if(code==QR_SCAN){finishQrScan(result);return;}
        if(code==ENABLE){Runnable r=afterPermission;afterPermission=null;if(result==RESULT_OK&&r!=null)bluetooth(r);}
    }
    private void joinBluetooth(){
        bluetooth(()->{
            ArrayList<BluetoothDevice> ds=new ArrayList<>(BluetoothAdapter.getDefaultAdapter().getBondedDevices());
            ds.sort(Comparator.comparing(d->d.getName()==null?d.getAddress():d.getName()));
            if(ds.isEmpty()){alert("Pair the phones in Android Bluetooth settings first.");return;}
            String[] names=new String[ds.size()];
            for(int i=0;i<ds.size();i++)names[i]=(ds.get(i).getName()==null?"Unknown":ds.get(i).getName())+"\n"+ds.get(i).getAddress();
            new AlertDialog.Builder(this).setTitle("Choose host").setItems(names,(d,i)->run(s->s.joinBluetooth(ds.get(i)),true)).setNegativeButton("Cancel",null).show();
        });
    }
    private void joinWifi(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        EditText ip=new EditText(this);ip.setHint("Host IPv4");
        ip.setSingleLine(true);ip.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(ip);
        EditText code=new EditText(this);code.setHint("64-character pairing code");
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD|
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);box.addView(code);
        TextView status=new TextView(this);status.setText("Spaces and line breaks in the code are accepted.");box.addView(status);
        Button paste=new Button(this);paste.setText("Paste pairing details");box.addView(paste);
        paste.setOnClickListener(v->{
            android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            try{
                if(cm==null||!cm.hasPrimaryClip())throw new IllegalArgumentException();
                String raw=cm.getPrimaryClip().getItemAt(0).coerceToText(this).toString().trim();
                String[] pair=PairingQr.parse(raw);ip.setText(pair[0]);code.setText(pair[1]);status.setText("Details pasted.");
            }catch(Exception e){status.setText("Clipboard does not contain copied RefereeSync pairing details.");}
        });
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connect over Wi-Fi").setView(box)
            .setPositiveButton("Connect",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String[] pair=PairingInput.validate(ip.getText().toString(),code.getText().toString());
                dialog.dismiss();run(s->s.joinWifi(pair[0],pair[1]),true);
            }catch(java.io.IOException e){status.setText(e.getMessage());}
        }));
        dialog.show();
    }
    private void joinInternet(){
        EditText code=new EditText(this);code.setSingleLine(true);code.setHint("Paste the room code");
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Link using internet code").setView(code)
          .setPositiveButton("Link",null).setNegativeButton("Cancel",null).create();
        d.setOnShowListener(x->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=code.getText().toString().replaceAll("\\s","").toUpperCase(Locale.ROOT);
            if(!value.matches("[A-F0-9]{32}")){code.setError("Enter the 32-character room code");return;}
            d.dismiss();run(s->s.joinInternet(value),true);
        }));d.show();
    }
    private void copyInternetCode(){
        if(view==null||view.internetCode.isEmpty())return;
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("RefereeSync room code",view.internetCode));
        Toast.makeText(this,"Room code copied",Toast.LENGTH_SHORT).show();
    }
    private static final int QR_SCAN=72;
    private boolean qrDecoding=false;
    private static final java.util.concurrent.ExecutorService QR_WORKER=
        java.util.concurrent.Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"qr-decoder");t.setDaemon(true);return t;});
    private void scanQr(){
        if(qrDecoding){alert("QR decoding is still in progress.");return;}
        DiagLog.i("QR","camera launch requested");
        java.io.File f=PairingPhotoProvider.file(this);
        if(f.exists()&&!f.delete()){alert("Cannot prepare camera.");return;}
        Intent camera=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        camera.putExtra(android.provider.MediaStore.EXTRA_OUTPUT,PairingPhotoProvider.URI);
        camera.setClipData(ClipData.newRawUri("Pairing QR",PairingPhotoProvider.URI));
        camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try{startActivityForResult(camera,QR_SCAN);}catch(ActivityNotFoundException e){alert("No camera app is available.");}
    }
    private void finishQrScan(int result){
        DiagLog.i("QR","camera returned result="+result);
        revokeUriPermission(PairingPhotoProvider.URI,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        java.io.File f=PairingPhotoProvider.file(this);
        if(result!=RESULT_OK){f.delete();return;}
        qrDecoding=true;
        QR_WORKER.execute(()->{
        try{
            android.graphics.BitmapFactory.Options opt=new android.graphics.BitmapFactory.Options();
            opt.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeFile(f.getPath(),opt);
            if(opt.outWidth<=0||opt.outHeight<=0)throw new java.io.IOException();
            opt.inSampleSize=1;while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>2200)opt.inSampleSize*=2;
            DiagLog.i("QR","image bounds="+opt.outWidth+"x"+opt.outHeight);
            opt.inJustDecodeBounds=false;
            android.graphics.Bitmap b=android.graphics.BitmapFactory.decodeFile(f.getPath(),opt);
            if(b==null)throw new java.io.IOException();
            int w=b.getWidth(),h=b.getHeight();int[] pixels=new int[w*h];b.getPixels(pixels,0,w,0,0,w,h);
            int dark=0,light=0,samples=0;
            for(int y=0;y<h;y+=8)for(int x=0;x<w;x+=8){
                int c=pixels[y*w+x],lum=(((c>>16)&255)+((c>>8)&255)+(c&255))/3;
                if(lum<64)dark++;if(lum>192)light++;samples++;
            }
            DiagLog.i("QR","sampled dark="+dark+" light="+light+" total="+samples);
            b.recycle();
            String payload=PairingQr.decode(pixels,w,h);
            if(payload.startsWith("refereesync:internet:1:")){
                String code=PairingQr.parseInternet(payload);
                ui.post(()->{qrDecoding=false;if(isFinishing()||isDestroyed())return;
                    if(service==null)pendingInternet=code;else run(s->s.joinInternet(code),true);});
                return;
            }
            String[] pair=PairingQr.parse(payload);
            DiagLog.i("QR","decoded and validated");
            ui.post(()->{
                qrDecoding=false;
                if(isFinishing()||isDestroyed())return;
                if(service==null)pendingQr=pair;
                else run(s->s.joinWifi(pair[0],pair[1]),true);
            });
        }catch(Exception e){DiagLog.w("QR","decode failed cause="+e.getClass().getSimpleName());
            ui.post(()->{qrDecoding=false;if(!isFinishing()&&!isDestroyed())
                alert("QR code could not be read. Try again with the full code in focus.");});}
        finally{f.delete();}
        });
    }
    private void showQr(String addresses,String code){
        try{showPayloadQr(PairingQr.encode(addresses.split(", ")[0],code));}
        catch(Exception e){alert("No usable Wi-Fi address yet.");}
    }
    private void showInternetQr(){
        try{showPayloadQr(PairingQr.internet(view.internetCode));}
        catch(Exception e){alert("Internet room is not ready.");}
    }
    private void showPayloadQr(String payload){
        try{
            com.google.zxing.common.BitMatrix m=PairingQr.matrix(payload);
            int w=m.getWidth(),h=m.getHeight();int[] pixels=new int[w*h];
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)pixels[y*w+x]=m.get(x,y)?0xff000000:0xffffffff;
            android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(pixels,w,h,android.graphics.Bitmap.Config.ARGB_8888);
            ImageView image=new ImageView(this);image.setImageBitmap(b);image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            new AlertDialog.Builder(this).setTitle("Scan on the other phone").setView(image)
              .setMessage("On the other phone, choose Scan linking QR. Keep this code private.")
              .setPositiveButton("Close",null).show();
        }catch(Exception e){alert("No usable Wi-Fi address yet. Check the network and try again.");}
    }
    private void switchToJoin(){
        confirm("Switch to join mode?","This clears the local match on this phone.",()->run(MatchService::newJoin,false));
    }
    private void showWifi(MatchService.ViewState v){
        new AlertDialog.Builder(this).setTitle("Wi-Fi pairing details")
          .setMessage("Host IPv4: "+v.addresses+"\nPairing code: "+v.code+"\n\nKeep the code private.")
          .setPositiveButton("Show QR",(d,w)->showQr(v.addresses,v.code)).setNegativeButton("Close",null).setNeutralButton("Copy details",(d,w)->{
              android.content.ClipboardManager c=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
              try{
                  String payload=PairingQr.encode(v.addresses.split(", ")[0],v.code);
                  if(c!=null)c.setPrimaryClip(ClipData.newPlainText("RefereeSync pairing",payload));
              }catch(Exception e){alert("No usable Wi-Fi address yet.");}
          }).show();
    }
    private void host(boolean wifi,boolean fresh){
        Runnable r=()->{
            if(wifi){wantWifiDetails=true;shownCode="";}
            run(s->{if(fresh)s.newHost(wifi);else s.listen(wifi);},true);
        };
        if(wifi) {if(fresh&&view!=null&&view.state!=null)confirm("Start a new match?","This replaces the local match.",r);else r.run();}
        else bluetooth(()->{if(fresh&&view!=null&&view.state!=null)confirm("Start a new match?","This replaces the local match.",r);else r.run();});
    }
    // Inline guide: never place a modal window over the match controls.
    private boolean fieldOpen=false;
    private FieldRun.View fieldState;
    private Runnable fieldPoll;
    private TextView fieldDescription;
    private Button fieldNext,fieldSkip;
    private View fieldAnchor;
    private void fieldReport(boolean copy){
        if(service==null){alert("Match service is not ready.");return;}
        service.fieldReport(report->LogViewer.fieldReport(this,report,copy));
    }
    private void openField(boolean restart){
        run(s->s.fieldView(true,restart,v->{
            if(isFinishing()||isDestroyed())return;
            fieldOpen=true;fieldState=v;render();startFieldPoll();
            View anchor=fieldAnchor;
            if(anchor!=null)anchor.post(()->scroll.scrollTo(0,anchor.getTop()));
        }),true);
    }
    private String fieldText(FieldRun.View v){
        String progress=v.step>=FieldRun.TITLES.length?"Complete":
            "Step "+(v.step+1)+" of "+FieldRun.TITLES.length;
        return progress+" · "+v.title+"\n\n"+v.instructions+"\n\n"+v.status+
            (v.step>=0&&v.step<FieldRun.TITLES.length?
                "\n"+(v.pass?"Evidence observed. Confirm after checking both phones.":
                "Waiting for evidence. You can use the match controls while this guide is open."):"");
    }
    private void updateFieldPanel(FieldRun.View v){
        if(!fieldOpen)return;
        fieldState=v;
        setText(fieldDescription,fieldText(v));
        boolean done=v.step>=FieldRun.TITLES.length;
        if(fieldNext!=null){setText(fieldNext,done?"Share report":"Confirm & next");fieldNext.setEnabled(done||v.pass);}
        if(fieldSkip!=null)setText(fieldSkip,done?"Restart":"Not verified");
    }
    private void startFieldPoll(){
        if(fieldPoll!=null)ui.removeCallbacks(fieldPoll);
        fieldPoll=new Runnable(){public void run(){
            if(!fieldOpen||!uiStarted)return;
            if(service!=null)service.fieldView(false,false,MainActivity.this::updateFieldPanel);
            ui.postDelayed(this,1000);
        }};
        ui.post(fieldPoll);
    }
    private void closeField(){
        fieldOpen=false;if(fieldPoll!=null)ui.removeCallbacks(fieldPoll);
        fieldAnchor=null;fieldDescription=null;fieldNext=fieldSkip=null;render();
    }
    private void fieldPanel(){
        fieldAnchor=label("Physical test guide",19,navy,true);body.addView(fieldAnchor);
        fieldDescription=label("",14,muted,false);body.addView(fieldDescription);
        fieldNext=makeButton("Confirm & next",()->{
            if(fieldState==null||service==null)return;
            if(fieldState.step>=FieldRun.TITLES.length){fieldReport(false);return;}
            service.fieldAdvance(false,this::updateFieldPanel);
        },false);
        fieldSkip=makeButton("Not verified",()->{
            if(fieldState==null||service==null)return;
            if(fieldState.step>=FieldRun.TITLES.length){
                confirm("Restart physical tests?","This replaces the previous test report.",()->openField(true));
            }else service.fieldAdvance(true,this::updateFieldPanel);
        },true);
        for(Button b:new Button[]{fieldNext,fieldSkip}){
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(48));p.topMargin=dp(5);body.addView(b,p);
        }
        button("Hide physical guide",this::closeField,true);
        if(fieldState!=null)updateFieldPanel(fieldState);
    }
    private void scenarios(){
        if(testsRunning)return;testsRunning=true;render();
        new Thread(()->{
            ScenarioSuite.Report report=ScenarioSuite.runAll();String result=report.text();
            ui.post(()->{
                testsRunning=false;if(isFinishing()||isDestroyed())return;render();
                ScrollView sc=new ScrollView(this);TextView t=label(result,12,navy,false);t.setTypeface(Typeface.MONOSPACE);t.setTextIsSelectable(true);sc.addView(t);
                new AlertDialog.Builder(this).setTitle("Scenario results").setView(sc).setPositiveButton("Close",null)
                 .setNeutralButton("Copy",(d,w)->{android.content.ClipboardManager c=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                     if(c!=null)c.setPrimaryClip(ClipData.newPlainText("Scenario report",result));}).show();
            });
        },"scenario-suite").start();
    }
    private void confirm(String title,String msg,Runnable yes){
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("Confirm",(d,w)->yes.run()).setNegativeButton("Cancel",null).show();
    }
    private void alert(String msg){new AlertDialog.Builder(this).setMessage(msg).setPositiveButton("OK",null).show();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color,int rad){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(rad));return d;}
    private TextView label(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    private void gap(int h){body.addView(new View(this),-1,dp(h));}
    private boolean requireDoubleTap(){
        return getSharedPreferences("ui",MODE_PRIVATE).getBoolean("requireDoubleTap",true);
    }
    private void armDoubleTap(View target){
        DoubleTapGate gate=new DoubleTapGate();
        float slop=dp(48),move=dp(16);
        final float[] down=new float[2];
        target.setOnTouchListener((v,event)->{
            if(!v.isEnabled())return false;
            switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    down[0]=event.getX();down[1]=event.getY();v.setPressed(true);return true;
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    float dx=event.getX()-down[0],dy=event.getY()-down[1];
                    if(dx*dx+dy*dy>move*move){gate.cancel();return true;}
                    if(gate.tap(event.getEventTime(),event.getX(),event.getY(),slop))v.performClick();
                    else {
                        v.setAlpha(0.65f);v.animate().alpha(1f).setDuration(DoubleTapGate.WINDOW_MS).start();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:v.setPressed(false);gate.cancel();return true;
                default:return true;
            }
        });
    }
    private Button makeButton(String title,Runnable action,boolean enabled){
        Button b=new Button(this);b.setAllCaps(false);b.setText(title);b.setTextSize(15);
        b.setTextColor(enabled?Color.WHITE:muted);b.setBackground(bg(enabled?navy:0xffdce3e7,10));b.setEnabled(enabled);
        b.setOnClickListener(v->action.run());
        if(enabled&&view!=null&&view.state!=null&&requireDoubleTap())armDoubleTap(b);
        return b;
    }
    private void button(String title,Runnable action,boolean enabled){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(48));p.topMargin=dp(5);
        body.addView(makeButton(title,action,enabled),p);
    }
    private void timelineRow(String clockTime,String matchTime,String action,boolean header){
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0,dp(4),0,dp(4));
        String[] values={clockTime,matchTime,action};
        int[] weights={25,25,50};
        for(int i=0;i<values.length;i++){
            TextView cell=label(values[i],header?12:13,header?muted:navy,header);
            cell.setPadding(0,0,dp(3),0);
            row.addView(cell,new LinearLayout.LayoutParams(0,-2,weights[i]));
        }
        body.addView(row);
    }
    private static final int PANEL=0xffffffff, BORDER=0xffdce5ed, ACCENT=0xff1764ba;
    private GradientDrawable panelBackground(){
        GradientDrawable d=bg(PANEL,15);d.setStroke(dp(1),BORDER);return d;
    }
    private void teamPanels(boolean enabled){
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        row.setTag("match-actions");
        for(String team:new String[]{"A","B"}){
            String name=team.equals("A")?"Home":"Away";
            LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
            panel.setTag("team-panel:"+team);panel.setBackground(panelBackground());
            panel.setPadding(dp(7),dp(8),dp(7),dp(8));
            TextView heading=label(name.toUpperCase(Locale.UK),13,navy,true);
            heading.setGravity(Gravity.CENTER);panel.addView(heading,-1,-2);
            Button goal=makeButton("GOAL",()->quickIncident("GOAL",team),enabled);
            goal.setContentDescription("GOAL · "+name);
            if(enabled)goal.setBackground(bg(ACCENT,9));
            LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(-1,dp(48));gp.topMargin=dp(6);
            panel.addView(goal,gp);
            LinearLayout cards=new LinearLayout(this);cards.setOrientation(LinearLayout.HORIZONTAL);
            for(String kind:new String[]{"GREEN","YELLOW","RED"}){
                CardShapeButton card=new CardShapeButton(this,kind,team,()->quickIncident(kind,team),enabled,false);
                if(enabled&&requireDoubleTap())armDoubleTap(card);
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,dp(46),1);
                if(!kind.equals("GREEN"))cp.leftMargin=dp(3);
                cards.addView(card,cp);
            }
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(5);panel.addView(cards,cp);
            if(showShortCorners()){
                Button shortButton=makeButton("SHORT CORNER",()->run(s->s.session.edit("SHORT_CORNER",team,""),false),enabled);
                shortButton.setContentDescription("SHORT · "+name);
                if(enabled){shortButton.setBackground(bg(0xffeee7fa,9));shortButton.setTextColor(0xff503775);}
                shortButton.setTextSize(12);
                LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,dp(46));sp.topMargin=dp(5);panel.addView(shortButton,sp);
            }
            if(showSubs()){
                Button sub=makeButton("SUB",()->substitution(team),enabled);
                sub.setContentDescription("Sub · "+name);
                if(enabled){sub.setBackground(bg(0xfff6c6a8,9));sub.setTextColor(navy);}
                LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,dp(46));sp.topMargin=dp(5);panel.addView(sub,sp);
            }
            LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(0,-1,1);
            if(team.equals("B"))pp.leftMargin=dp(9);
            row.addView(panel,pp);
        }
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.topMargin=dp(4);
        // MATCH_PARENT height inside a wrap-content horizontal row can collapse on some
        // Android versions. Measure each panel to its content instead.
        for(int i=0;i<row.getChildCount();i++){
            LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)row.getChildAt(i).getLayoutParams();p.height=-2;
        }
        body.addView(row,rp);
    }
    private void archivedMatches(){
        MatchArchive archive=new MatchArchive(new java.io.File(getFilesDir(),"match-archive"));
        java.io.File[] files=archive.list();
        if(files.length==0){alert("No archived matches yet.");return;}
        String[] names=new String[files.length];
        for(int i=0;i<files.length;i++)names[i]=new java.text.SimpleDateFormat("dd MMM yyyy HH:mm",Locale.UK)
            .format(new java.util.Date(files[i].lastModified()));
        new AlertDialog.Builder(this).setTitle("Archived matches").setItems(names,(d,i)->{
            try{MatchState saved=archive.read(files[i],SystemClock::elapsedRealtime);
                shareReport(MatchLogExport.text(saved,"Archived",0));
            }catch(Exception e){alert("This archive could not be read. It has not been deleted.");}
        }).setNegativeButton("Close",null).show();
    }
    private void shareReport(String report){
        Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT,"RefereeSync match log").putExtra(Intent.EXTRA_TEXT,report);
        try{startActivity(Intent.createChooser(send,"Share match log"));}
        catch(ActivityNotFoundException e){alert("No app is available to share the match log.");}
    }
    private void shareMatchLog(){
        if(view==null||view.state==null)return;
        String report=MatchLogExport.text(view.state,view.health,view.pending);
        shareReport(report);
    }
    private String periodText(MatchState m){
        return "Period "+m.period()+" / "+m.format()[0];
    }
    private String uiKey(MatchService.ViewState v){
        if(v==null)return "";
        MatchState m=v.state;
        StringBuilder k=new StringBuilder().append(m==null?"none":m.session+":"+m.revision+":"+m.epoch+":"+m.running)
            .append("|").append(v.host).append(v.connected).append(v.ready).append(v.frozen).append(v.editable)
            .append(v.clockAvailable).append(v.canEndShared).append(v.pending).append(v.review).append(v.connectionRoute)
            .append(v.recovery).append(v.canRecover)
            .append(v.usingNearby).append(v.usingInternet).append(v.internetCode).append(v.reconnecting).append(v.confirmation).append(!v.code.isEmpty());
        if(advanced||v.usingNearby&&!v.connected)k.append(v.notice).append(v.transport);
        for(NearbyLink.Candidate c:v.nearbyPeers)k.append("|").append(c.key).append(":").append(c.label);
        return k.toString();
    }
    private void setText(TextView v,String text){
        if(v!=null&&!text.contentEquals(v.getText()))v.setText(text);
    }
    private String linkText(){
        return view.transport+" · "+view.notice;
    }
    private String healthText(){
        return view.health+" · Rev "+view.state.revision+" / "+
            (view.peerConfirmedRevision<0?"–":Long.toString(view.peerConfirmedRevision));
    }
    private void updateHealthLine(){
        if(healthLine==null||view==null||view.state==null)return;
        String local=view.health+" · Rev "+view.state.revision;
        String text=healthText();
        if(!text.contentEquals(healthLine.getText())){
            android.text.SpannableString styled=new android.text.SpannableString(text);
            styled.setSpan(new android.text.style.ForegroundColorSpan(Color.BLACK),0,local.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new android.text.style.ForegroundColorSpan(0xff737b83),local.length(),text.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            healthLine.setText(styled);
        }
        healthLine.setContentDescription("Sync: "+view.health+"; this phone revision "+view.state.revision+
            (view.peerConfirmedRevision<0?"; other phone awaiting confirmation":
             "; other phone confirmed revision "+view.peerConfirmedRevision));
    }
    private void updateLiveLabels(){
        if(view==null)return;
        setText(linkLine,linkText());
        MatchState m=view.state;if(m==null)return;
        long remaining=Math.max(0,m.periodEnd()-m.elapsed());
        setText(clock,format((remaining+999)/1000*1000));
        setText(periodClock,periodText(m));
        setText(totalClock,"Total match time "+format(m.elapsed()));
        if(breakClock!=null&&m.canAdvance()){
            long left=m.breakRemaining();setText(breakClock,left>0?"Interval · "+format((left+999)/1000*1000):"Interval complete");
        }
        updatePenaltySides(m);
        Edit corner=m.activeCorner();
        if(cornerClock!=null&&corner!=null){
            long left=CornerDetails.remaining(corner.target,System.currentTimeMillis());
            boolean counting=CornerDetails.duration(corner.target)>0&&left>0;
            cornerClock.setVisibility(counting?View.VISIBLE:View.GONE);
            if(cornerTaken!=null)cornerTaken.setVisibility(counting?View.VISIBLE:View.GONE);
            if(counting)setText(cornerClock,"Short · "+format((left+999)/1000*1000));
        }
        updateHealthLine();
    }
    private CharSequence penaltyText(MatchState m,String team){
        android.text.SpannableStringBuilder b=new android.text.SpannableStringBuilder();
        StringBuilder style=new StringBuilder();long elapsed=m.elapsed();
        for(Edit e:m.incidents().values()){
            if(!e.team.equals(team)||!Arrays.asList("GREEN","YELLOW","RED").contains(e.kind))continue;
            long duration=IncidentDetails.penaltyMs(e.target);
            if(duration<=0)continue;
            long left=PenaltyDisplay.signedRemaining(m,e,duration,System.currentTimeMillis());
            if(PenaltyDisplay.visible(m,e,duration,System.currentTimeMillis())){
                if(b.length()>0)b.append("\n");
                int glyphStart=b.length();
                b.append(e.kind.equals("GREEN")?"▲":e.kind.equals("YELLOW")?"■":"●");
                int glyphEnd=b.length();
                int glyphColor=e.kind.equals("GREEN")?0xff24b858:e.kind.equals("YELLOW")?0xffe6ad12:0xffed3948;
                b.setSpan(new android.text.style.ForegroundColorSpan(glyphColor),glyphStart,glyphEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new android.text.style.RelativeSizeSpan(0.85f),glyphStart,glyphEnd,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.append(" ");
                int start=b.length();
                String detail=IncidentDetails.display(e.kind,e.target);
                if(!detail.isEmpty())b.append(detail.substring(3)).append(" · ");
                if(left<0)b.append("-").append(format(((-left+999)/1000)*1000));
                else if(left==0)b.append("00:00");
                else b.append(format((left+999)/1000*1000));
                // Darker shades of the card colours remain legible on the light background.
                int color=e.kind.equals("GREEN")?0xff18733b:e.kind.equals("YELLOW")?0xff856000:0xffb32232;
                b.setSpan(new android.text.style.ForegroundColorSpan(color),start,b.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                style.append(e.kind).append('|');
            }
        }
        penaltyStyle=style.toString();return b;
    }
    private void updatePenaltySide(TextView button,MatchState m,String team){
        if(button==null)return;
        CharSequence penalties=penaltyText(m,team);
        android.text.SpannableStringBuilder text=new android.text.SpannableStringBuilder();
        if(penalties.length()>0)text.append(penalties);
        if(!text.toString().contentEquals(button.getText())||!penaltyStyle.equals(button.getTag())){
            button.setText(text);button.setTag(penaltyStyle);
        }
    }
    private void updatePenaltySides(MatchState m){
        updatePenaltySide(homePenalty,m,"A");updatePenaltySide(awayPenalty,m,"B");
        if(penaltyRow!=null)penaltyRow.setVisibility(homePenalty!=null&&awayPenalty!=null&&
            (homePenalty.length()>0||awayPenalty.length()>0)?View.VISIBLE:View.GONE);
    }
    private EditText number(String hint){
        EditText t=new EditText(this);t.setHint(hint);t.setSingleLine(true);
        t.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);return t;
    }
    private Spinner choices(String[] values){
        Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,values));return s;
    }
    private LinearLayout form(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20),dp(8),dp(20),0);return box;
    }
    private AlertDialog formatDialog;
    private Spinner formatSpinner;
    private void configureFormat(){
        MatchState m=view.state;String current=m.format()[0]+"x"+m.format()[1];
        ArrayList<String> formats=new ArrayList<>(Arrays.asList(MatchState.formatPresets()));
        // Preserve an existing custom format without silently changing it.
        if(!formats.contains(current))formats.add(current);
        LinearLayout box=form();box.addView(label("Periods x minutes per period",14,muted,false));
        Spinner spinner=choices(formats.toArray(new String[0]));formatSpinner=spinner;
        spinner.setSelection(formats.indexOf(current));box.addView(spinner);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Match format").setView(box)
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        formatDialog=d;
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            String f=(String)spinner.getSelectedItem();
            try{MatchState.validateFormat(f);run(s->s.session.edit("FORMAT","A",f),false);d.dismiss();}
            catch(RuntimeException e){alert("Invalid match format.");}
        }));
        d.setOnDismissListener(x->{formatDialog=null;formatSpinner=null;});d.show();
    }
    /** Commit the score/card first; the scorer prompt never delays the match. */
    private void quickIncident(String kind,String team){
        String id=UUID.randomUUID().toString();
        // Each tap records a new event. Details are optional and never undo it.
        boolean prompt=!kind.equals("GOAL")||PlayerPromptPolicy.enabled(playerPromptSeconds());
        if(prompt){
            pendingPrompts.put(id,new String[]{id,kind,team});
            if(!kind.equals("GOAL")){pendingCards.add(id);savePendingCards();}
            else ui.postDelayed(()->pendingPrompts.remove(id),20000);
        }
        long duration=PlayerPromptPolicy.defaultPenalty(kind);
        String target=duration>0?IncidentDetails.player("",duration):"";
        run(s->s.session.editWithId(kind,team,target,id),false);
    }
    private void showPendingScorer(){
        if(!uiStarted||view==null||view.state==null||isFinishing())return;
        Map<String,Edit> incidents=view.state.incidents();
        if(scorerDialog!=null){
            if(scorerActive!=null&&view.state.contains(scorerActive[0])&&!incidents.containsKey(scorerActive[0])){
                pendingCards.remove(scorerActive[0]);submittedCards.remove(scorerActive[0]);savePendingCards();
                scorerDialog.dismiss();
            }else return;
        }
        boolean changed=false;
        for(Iterator<String> it=pendingCards.iterator();it.hasNext();){
            String id=it.next();Edit e=incidents.get(id);
            if(view.state.contains(id)&&(e==null||IncidentDetails.hasPlayer(e.target))){
                it.remove();submittedCards.remove(id);pendingPrompts.remove(id);changed=true;
            }else if(e!=null&&!submittedCards.contains(id)){
                pendingPrompts.putIfAbsent(id,new String[]{id,e.kind,e.team});
            }
        }
        if(changed)savePendingCards();
        for(Iterator<Map.Entry<String,String[]>> it=pendingPrompts.entrySet().iterator();it.hasNext();){
            Map.Entry<String,String[]> entry=it.next();Edit e=incidents.get(entry.getKey());
            if(e==null)continue;
            String[] data=entry.getValue();it.remove();
            if(IncidentDetails.hasPlayer(e.target))continue;
            if(e.kind.equals("GOAL")&&!PlayerPromptPolicy.enabled(playerPromptSeconds()))continue;
            openScorer(data);return;
        }
    }
    private void markCardSubmitted(String id){
        submittedCards.add(id);
        ui.postDelayed(()->{if(submittedCards.remove(id)&&pendingCards.contains(id))showPendingScorer();},5000);
    }
    private void openScorer(String[] data){
        String id=data[0],kind=data[1],team=data[2];boolean card=!kind.equals("GOAL");
        boolean timed=kind.equals("GREEN")||kind.equals("YELLOW");
        LinearLayout box=form();
        EditText player=number("Player number (0–999)");scorerNumber=player;player.setTag("scorer-number");
        box.setFocusableInTouchMode(true);box.addView(player);
        EditText duration=number("Duration in minutes");duration.setTag("card-duration");
        if(timed){
            box.addView(label("Penalty duration (minutes)",14,muted,true));
            duration.setText(kind.equals("GREEN")?"2":"5");box.addView(duration);
        }
        Spinner reason=new Spinner(this);reason.setTag("card-reason");
        if(card){
            box.addView(label("Card reason",14,muted,true));
            ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,IncidentDetails.reasonLabels());
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            reason.setAdapter(adapter);box.addView(reason);
        }
        AlertDialog.Builder builder=new AlertDialog.Builder(this)
            .setTitle((card?kind+" card":"Goal scorer")+" · "+(team.equals("A")?"Home":"Away"))
            .setMessage(card?"Enter the player number for this card.":"Player number is optional.")
            .setView(box).setCancelable(!card).setPositiveButton("Save",null);
        if(!card)builder.setNegativeButton("Skip",null);
        AlertDialog d=builder.create();
        scorerDialog=d;scorerActive=data;
        Runnable save=()->{
            try{
                long ms=timed?Math.multiplyExact(Long.parseLong(duration.getText().toString()),60000L):0;
                if(timed&&(ms<=0||ms>86400000L)){duration.setError("Enter 1 to 1440 minutes");return;}
                String number=player.getText().toString().trim();
                if(!PlayerPromptPolicy.validPlayer(card,number)){
                    player.setError(card?"Player number is required":"Enter a valid player number");return;
                }
                String target=IncidentDetails.annotation(id,number,ms,card?reason.getSelectedItemPosition():0);
                if(card)markCardSubmitted(id);
                run(s->s.session.edit("ANNOTATE",team,target),false);d.dismiss();
            }catch(RuntimeException ex){player.setError("Enter a valid player number and duration");}
        };
        Runnable skip=()->{
            d.dismiss(); // Skipping a goal never removes it.
        };
        Runnable expiry=()->{
            if(!d.isShowing())return;
            if(card){save.run();return;} // Required card details never expire blank.
            if(!player.getText().toString().trim().isEmpty())save.run();
            if(d.isShowing())skip.run();
        };
        d.setOnShowListener(x->{
            d.getButton(-1).setOnClickListener(v->save.run());
            if(!card)d.getButton(-2).setOnClickListener(v->skip.run());
            long delay=PlayerPromptPolicy.timeoutMs(playerPromptSeconds());
            if(delay>0)ui.postDelayed(expiry,delay);
        });

        d.setOnDismissListener(x->{
            ui.removeCallbacks(expiry);scorerDialog=null;scorerActive=null;scorerNumber=null;
            if(uiStarted)ui.post(this::showPendingScorer);
        });
        d.show();
        // A compact, undimmed panel leaves match controls accessible outside it.
        Window w=d.getWindow();
        if(w!=null){
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(-1,-2);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }
    private AlertDialog subDialog;
    private EditText subOff,subOn;
    private void substitution(String team){
        LinearLayout box=form();
        subOff=number("Player off");subOn=number("Player on");box.addView(subOff);box.addView(subOn);
        AlertDialog d=new AlertDialog.Builder(this)
            .setTitle("Substitution · "+(team.equals("A")?"Home":"Away")).setView(box)
            .setPositiveButton("Record",null).setNegativeButton("Cancel",null).create();
        subDialog=d;
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{
            try{
                String target=IncidentDetails.substitution(subOff.getText().toString(),subOn.getText().toString());
                run(s->s.session.edit("SUB",team,target),false);d.dismiss();
            }catch(RuntimeException e){subOn.setError("Enter two different player numbers");}
        }));
        d.setOnDismissListener(x->{subDialog=null;subOff=null;subOn=null;});d.show();
    }
    private String formatPause(long ms){
        long sec=ms/1000;return sec>=3600?String.format(Locale.UK,"%d:%02d:%02d",sec/3600,(sec/60)%60,sec%60):
            String.format(Locale.UK,"%02d:%02d",sec/60,sec%60);
    }
    private String format(long ms){long sec=ms/1000;return String.format(Locale.UK,"%02d:%02d",sec/60,sec%60);}
    private void withCompleteCards(Runnable action){
        if(!pendingCards.isEmpty()){
            alert("Enter the player number for each outstanding card before ending the match.");
            showPendingScorer();return;
        }
        action.run();
    }
    private AlertDialog timeAdjustmentDialog;
    private void selectTimeAdjustment(boolean add){
        if(view==null||view.state==null)return;
        MatchState m=view.state;
        long start=m.periodEnd()-(long)m.format()[1]*60000L;
        long available=add?m.elapsed()-start:m.periodEnd()-m.elapsed();
        java.util.ArrayList<Integer> seconds=new java.util.ArrayList<>();
        for(int n:new int[]{30,60,120,300})if(n*1000L<=available)seconds.add(n);
        if(seconds.isEmpty()){alert(add?"No time can be added in this period.":"No time can be removed in this period.");return;}
        String[] labels=new String[seconds.size()];
        for(int i=0;i<labels.length;i++){
            int n=seconds.get(i);labels[i]=n==30?"30 seconds":(n/60)+" minute"+(n==60?"":"s");
        }
        if(timeAdjustmentDialog!=null&&timeAdjustmentDialog.isShowing())return;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(add?"Add time":"Remove time")
            .setItems(labels,(ignored,index)->{
                int amount=seconds.get(index);
                run(s->{if(s.session!=null)s.session.adjustTime(add,amount);},false);
            }).setNegativeButton("Cancel",null).create();
        timeAdjustmentDialog=dialog;
        dialog.setOnDismissListener(d->{if(timeAdjustmentDialog==dialog)timeAdjustmentDialog=null;});
        dialog.show();
    }
    private void matchExitControls(){
        boolean shared=view.connected&&view.ready&&view.editable;
        Runnable end=shared?()->withCompleteCards(()->confirm("End sharing?",
            "This phone will end its local match. The other phone will continue independently with its current match.",
            ()->run(s->s.session.requestSharedEnd(),false))):
            ()->withCompleteCards(()->confirm("End local match?",
            "This disconnects this phone and clears its local match and any pending edits. The other phone keeps its copy.",
            ()->run(MatchService::newJoin,false)));
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);row.setTag("match-exit-controls");
        MatchControlButton stop=new MatchControlButton(this,MatchControlButton.Icon.END,
            shared?"End shared match":"End on this phone",end,!shared||view.canEndShared);
        if(requireDoubleTap())armDoubleTap(stop);
        row.addView(stop,new LinearLayout.LayoutParams(0,-1,1));
        if(!view.independent){
            MatchControlButton independent=new MatchControlButton(this,MatchControlButton.Icon.INDEPENDENT,
                "Work independently",()->confirm("Work independently?",
                "Disconnect and keep this match and all recorded events on this phone. Further changes will not sync.",
                ()->run(MatchService::independent,false)),view.canIndependent);
            if(requireDoubleTap())armDoubleTap(independent);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-1,1);ip.leftMargin=dp(6);
            row.addView(independent,ip);
        }else row.addView(new View(this),new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(52));p.topMargin=dp(7);
        body.addView(row,p);
    }
    private boolean showSubs(){return getSharedPreferences("ui",MODE_PRIVATE).getBoolean("showSubs",false);}
    private boolean showShortCorners(){return getSharedPreferences("ui",MODE_PRIVATE).getBoolean("showShortCorners",true);}
    private void optionSwitch(String title,String key,boolean fallback){
        android.widget.Switch sw=new android.widget.Switch(this);sw.setText(title);
        sw.setTextColor(navy);sw.setChecked(getSharedPreferences("ui",MODE_PRIVATE).getBoolean(key,fallback));
        sw.setOnCheckedChangeListener((v,checked)->{
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean(key,checked).apply();render();
        });
        if(view!=null&&view.state!=null&&requireDoubleTap())armDoubleTap(sw);
        body.addView(sw,-1,dp(48));
    }
    @SuppressWarnings("deprecation")
    private void applySafeArea(View shell,WindowInsets insets){
        int left,topInset,right,bottom;
        if(Build.VERSION.SDK_INT>=30){
            android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|
                WindowInsets.Type.displayCutout());
            left=safe.left;topInset=safe.top;right=safe.right;bottom=safe.bottom;
        }else{
            left=insets.getSystemWindowInsetLeft();topInset=insets.getSystemWindowInsetTop();
            right=insets.getSystemWindowInsetRight();bottom=insets.getSystemWindowInsetBottom();
            if(Build.VERSION.SDK_INT>=28&&insets.getDisplayCutout()!=null){
                android.view.DisplayCutout cut=insets.getDisplayCutout();
                left=Math.max(left,cut.getSafeInsetLeft());topInset=Math.max(topInset,cut.getSafeInsetTop());
                right=Math.max(right,cut.getSafeInsetRight());bottom=Math.max(bottom,cut.getSafeInsetBottom());
            }
        }
        if(shell.getPaddingLeft()!=left||shell.getPaddingTop()!=topInset||
           shell.getPaddingRight()!=right||shell.getPaddingBottom()!=bottom)
            shell.setPadding(left,topInset,right,bottom);
    }
    private void render(){
        if(isFinishing())return;
        renderedKey=uiKey(view);
        int old=scroll==null?0:scroll.getScrollY();
        if(scroll==null){
            LinearLayout shell=new LinearLayout(this);screenShell=shell;shell.setOrientation(LinearLayout.VERTICAL);
            shell.setOnApplyWindowInsetsListener((v,insets)->{applySafeArea(v,insets);return insets;});
            shell.setBackgroundColor(0xfff1f4f6);
            top=new LinearLayout(this);top.setOrientation(LinearLayout.VERTICAL);
            top.setPadding(dp(16),dp(6),dp(16),dp(4));shell.addView(top,-1,-2);
            scroll=new ScrollView(this);scroll.setFillViewport(true);
            body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(8),dp(16),dp(28));
            scroll.addView(body);shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(shell);
            shell.requestApplyInsets();
        }else {body.removeAllViews();top.removeAllViews();}
        scoreLine=clock=periodClock=penaltyClock=totalClock=breakClock=cornerClock=healthLine=linkLine=null;
        cornerTaken=null;
        LinearLayout heading=new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);
        mark.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(dp(52),dp(52));mp.rightMargin=dp(10);
        heading.addView(mark,mp);
        LinearLayout titles=new LinearLayout(this);titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(label("REFEREE SYNC LAB · 6.3",13,orange,true));
        titles.addView(label("Hockey match",28,navy,true));
        heading.addView(titles);if(view==null||view.state==null)body.addView(heading);
        if(view==null){body.addView(label("Starting match service…",16,muted,false));return;}
        if(fieldOpen)button("Go to physical guide",()->{
            if(fieldAnchor!=null)scroll.post(()->scroll.scrollTo(0,fieldAnchor.getTop()));
        },true);
        if(advanced){
            linkLine=label(linkText(),14,muted,false);body.addView(linkLine);
        }
        if(view.state==null)body.addView(new ConnectionBadge(this,view.connectionRoute,true));
        if(view.connected&&!view.ready)body.addView(label("Link syncing…",14,muted,false));
        if(view.connectionRoute==ConnectionRoute.OTHER)body.addView(label("Other transport linked",14,muted,false));
        if((view.usingNearby||view.usingInternet)&&!view.connected&&!view.notice.isEmpty()){
            body.addView(label(view.notice,14,muted,false));
        }
        MatchState m=view.state;
        if(m!=null){
            boolean enabled=view.review.isEmpty()&&(view.editable||(view.connected&&view.ready&&!view.frozen));
            if(view.notice.equals("Other phone ended sharing; this match is independent")||
               view.notice.equals("Working independently; current match retained"))
                body.addView(label(view.notice,15,orange,true));
            boolean master=(view.host?"H":"C").equals(m.owner);
            LinearLayout roleRow=new LinearLayout(this);
            roleRow.setOrientation(LinearLayout.HORIZONTAL);roleRow.setGravity(Gravity.CENTER_VERTICAL);
            roleRow.setPadding(0,dp(3),0,dp(3));
            roleRow.addView(new RoleBadge(this,master,view.connected&&view.ready));
            LinearLayout.LayoutParams icons=new LinearLayout.LayoutParams(-2,-2);icons.leftMargin=dp(5);
            healthLine=label("",12,muted,true);
            healthLine.setSingleLine(true);healthLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(0,-2,1);hp.leftMargin=dp(3);
            roleRow.addView(healthLine,hp);
            roleRow.addView(new ConnectionBadge(this,view.connectionRoute,true),icons);
            top.addView(roleRow);
            String formatLabel="Match format · "+m.format()[0]+"x"+m.format()[1];
            View formatSummary;
            if(m.canConfigure()){
                boolean canSelect=!view.frozen&&(view.editable||view.connected&&view.ready);
                Button formatButton=new Button(this);
                formatButton.setAllCaps(false);formatButton.setText(formatLabel+"  ▾");
                formatButton.setContentDescription(formatLabel);
                formatButton.setTextSize(15);formatButton.setTextColor(canSelect?navy:muted);
                GradientDrawable outline=bg(0xfff0f5fb,10);
                outline.setStroke(dp(1),canSelect?0xff71899c:0xffb6c3cc);
                formatButton.setBackground(outline);formatButton.setGravity(Gravity.CENTER);
                formatButton.setPadding(dp(12),dp(8),dp(12),dp(8));
                formatButton.setMinHeight(dp(48));formatButton.setMinimumHeight(dp(48));
                formatButton.setEnabled(canSelect);
                // Opening a selector is not a match action: one tap is enough.
                formatButton.setOnClickListener(v->configureFormat());
                formatSummary=formatButton;
            }else{
                TextView formatText=label(formatLabel,14,muted,false);
                formatText.setGravity(Gravity.CENTER);formatText.setPadding(dp(8),dp(5),dp(8),dp(5));
                formatSummary=formatText;
            }
            formatSummary.setTag("match-format-summary");
            top.addView(formatSummary,new LinearLayout.LayoutParams(-1,-2));
            top.addView(new View(this),-1,dp(6));
            LinearLayout scorePanel=new LinearLayout(this);scorePanel.setOrientation(LinearLayout.VERTICAL);
            scorePanel.setTag("score-panel");scorePanel.setBackground(panelBackground());
            scorePanel.setPadding(dp(10),dp(10),dp(10),dp(8));
            LinearLayout scoreboard=new LinearLayout(this);scoreboard.setOrientation(LinearLayout.HORIZONTAL);
            scoreboard.setTag("score-board");
            scoreboard.setOrientation(LinearLayout.VERTICAL);scoreboard.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout scoreColumn=new LinearLayout(this);scoreColumn.setOrientation(LinearLayout.HORIZONTAL);
            scoreColumn.setGravity(Gravity.BOTTOM);
            for(String team:new String[]{"A","B"}){
                if(team.equals("B")){
                    TextView colon=label(":",52,0xff1565c0,true);colon.setGravity(Gravity.CENTER);
                    scoreColumn.addView(colon,new LinearLayout.LayoutParams(dp(14),-2));
                }
                LinearLayout side=new LinearLayout(this);side.setOrientation(LinearLayout.VERTICAL);
                TextView name=label(team.equals("A")?"HOME":"AWAY",12,muted,true);
                name.setGravity(Gravity.CENTER);side.addView(name,-1,-2);
                TextView digits=label(String.format(Locale.UK,"%02d",m.score(team)),48,ACCENT,true);
                digits.setGravity(Gravity.CENTER);digits.setSingleLine(true);
                digits.setAutoSizeTextTypeUniformWithConfiguration(24,52,1,android.util.TypedValue.COMPLEX_UNIT_SP);
                side.addView(digits,-1,-2);if(team.equals("A"))scoreLine=digits;
                scoreColumn.addView(side,new LinearLayout.LayoutParams(0,-2,1));
            }
            LinearLayout timeColumn=new LinearLayout(this);timeColumn.setOrientation(LinearLayout.VERTICAL);
            timeColumn.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView clockCaption=label("MATCH CLOCK",11,muted,true);
            clockCaption.setLetterSpacing(0.10f);clockCaption.setGravity(Gravity.CENTER);
            timeColumn.addView(clockCaption,-1,-2);
            clock=label("",76,navy,true);clock.setSingleLine(true);clock.setGravity(Gravity.CENTER);
            clock.setTextScaleX(0.75f);
            // Fit the enlarged clock to the available width on narrow phones.
            float clockPx=clock.getPaint().getTextSize();
            float sampleWidth=clock.getPaint().measureText("00:00");
            float available=getResources().getDisplayMetrics().widthPixels-dp(32);
            int clockHeight=(int)Math.ceil(clockPx*Math.min(1f,available/Math.max(1f,sampleWidth))*1.35f);
            clock.setAutoSizeTextTypeUniformWithConfiguration(32,76,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            timeColumn.addView(clock,new LinearLayout.LayoutParams(-1,clockHeight));
            scoreColumn.setGravity(Gravity.CENTER);
            scoreboard.addView(scoreColumn,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout periodRow=new LinearLayout(this);periodRow.setOrientation(LinearLayout.HORIZONTAL);
            periodRow.setGravity(Gravity.CENTER);
            periodClock=label(periodText(m),13,muted,true);periodClock.setGravity(Gravity.CENTER);
            totalClock=label("",13,muted,false);totalClock.setGravity(Gravity.CENTER);
            periodRow.addView(periodClock,-2,-2);
            LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-2,-2);tp.leftMargin=dp(10);
            periodRow.addView(totalClock,tp);
            scoreboard.addView(periodRow,new LinearLayout.LayoutParams(-1,-2));
            scoreboard.addView(timeColumn,new LinearLayout.LayoutParams(-1,-2));
            scorePanel.addView(scoreboard,-1,-2);
            top.addView(scorePanel,-1,-2);
            if(view.recovery){
                top.addView(label("Match recovered and paused. Check the log before continuing.",15,orange,true));
                if(view.canRecover)top.addView(makeButton("Continue recovered match independently",()->
                    confirm("Continue independently?","The other phone may still be editing. This creates an independent copy on this phone.",
                    ()->run(MatchService::recoverIndependent,false)),true),-1,dp(48));
                else top.addView(label("Unresolved or damaged data. Share the match log before ending.",14,orange,false));
            }
            if(m.canAdvance()){breakClock=label("",30,orange,true);body.addView(breakClock);}
            if(!view.review.isEmpty()){
                body.addView(label("Not recorded: "+view.review,16,orange,true));
                button("Retry reviewed tap",()->confirm("Retry this tap?","Confirm it was not already recorded on the other phone.",()->run(s->s.session.retryReview(),false)),!view.frozen);
                button("Dismiss unrecorded tap",()->confirm("Dismiss tap?","This removes the saved unrecorded intent.",()->run(s->s.session.discardReview(),false)),true);
            }
            if(view.pending>0)body.addView(label(view.pending+" pending edit(s)",14,orange,true));
            penaltyRow=new LinearLayout(this);penaltyRow.setOrientation(LinearLayout.HORIZONTAL);
            homePenalty=new TextView(this);awayPenalty=new TextView(this);
            for(TextView side:new TextView[]{homePenalty,awayPenalty}){
                side.setTextSize(21);side.setTextColor(navy);side.setGravity(Gravity.CENTER);
                side.setPadding(dp(2),dp(3),dp(2),dp(3));
            }
            penaltyRow.addView(homePenalty,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout.LayoutParams awayParams=new LinearLayout.LayoutParams(0,-2,1);awayParams.leftMargin=dp(6);
            penaltyRow.addView(awayPenalty,awayParams);scorePanel.addView(penaltyRow,-1,-2);
            penaltyClock=homePenalty;updatePenaltySides(m);
            Edit corner=m.activeCorner();
            if(corner!=null&&!corner.target.isEmpty()){
                LinearLayout cornerRow=new LinearLayout(this);cornerRow.setOrientation(LinearLayout.HORIZONTAL);
                cornerClock=label("",22,orange,true);cornerClock.setGravity(Gravity.CENTER);
                View spacer=new View(this);spacer.setTag("corner-spacer");
                // A plain View with wrap_content consumes the available height. Keep
                // the opposite column at one pixel so active corners cannot hide controls.
                cornerRow.addView(corner.team.equals("A")?cornerClock:spacer,
                    new LinearLayout.LayoutParams(0,corner.team.equals("A")?-2:1,1));
                cornerRow.addView(corner.team.equals("B")?cornerClock:spacer,
                    new LinearLayout.LayoutParams(0,corner.team.equals("B")?-2:1,1));
                scorePanel.addView(cornerRow,-1,-2);
                cornerTaken=makeButton("Corner taken",()->{
                    if(cornerClock!=null)cornerClock.setVisibility(View.GONE);
                    if(cornerTaken!=null)cornerTaken.setVisibility(View.GONE);
                    run(s->s.session.edit("CORNER_END",corner.team,corner.id),false);
                },enabled);
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,dp(48));cp.topMargin=dp(5);
                scorePanel.addView(cornerTaken,cp);
            }
            Edit last=null;for(Edit e:m.incidents().values())last=e;final Edit undo=last;
            LinearLayout controls=new LinearLayout(this);controls.setOrientation(LinearLayout.HORIZONTAL);controls.setTag("clock-controls");
            String clockLabel=m.clockButtonLabel();
            MatchControlButton.Icon clockIcon=m.running?MatchControlButton.Icon.PAUSE:MatchControlButton.Icon.START;
            MatchControlButton[] controlIcons={
                new MatchControlButton(this,MatchControlButton.Icon.UNDO,"Undo last event",
                    ()->run(s->{if(undo!=null)s.session.edit("REMOVE",undo.team,undo.id);},false),enabled&&undo!=null),
                new MatchControlButton(this,clockIcon,clockLabel,()->run(s->s.session.toggleClock(),false),view.clockAvailable),
                new MatchControlButton(this,MatchControlButton.Icon.ADD,"Add time",
                    ()->selectTimeAdjustment(true),enabled),
                new MatchControlButton(this,MatchControlButton.Icon.REMOVE,"Remove time",
                    ()->selectTimeAdjustment(false),enabled)
            };
            // Keep the slot stable, but never offer Resume during an interval.
            if(m.canAdvance())controlIcons[1].setVisibility(View.INVISIBLE);
            for(MatchControlButton icon:controlIcons){
                if(requireDoubleTap())armDoubleTap(icon);
                controls.addView(icon,new LinearLayout.LayoutParams(0,-1,1));
            }
            scorePanel.addView(controls,-1,dp(56));
            if(m.canAdvance())button("Next period",()->run(s->s.session.edit("PERIOD","A",Integer.toString(m.period()+1)),false),
                !view.frozen&&(view.editable||view.connected&&view.ready));
            gap(4);
            teamPanels(enabled);
            matchExitControls();
            gap(8);body.addView(label("Match log",18,navy,true));
            timelineRow("Clock Time","Match Time","Action",true);
            if(m.clockEventsDropped>0)body.addView(label(m.clockEventsDropped+" older clock entries omitted",12,muted,false));
            List<MatchLogExport.Entry> entries=MatchLogExport.timeline(m);
            if(entries.isEmpty())body.addView(label("No events recorded",14,muted,false));
            for(MatchLogExport.Entry e:entries)timelineRow(MatchLogExport.clockTime(e.wall),
                MatchLogExport.time(e.match),e.action,false);
            button("Share match log",this::shareMatchLog,true);
        }
        gap(12);if(view.state==null)body.addView(label("Link operators",19,navy,true));
        if(view.state==null){
            button("Start match",()->prepareNearby(true,()->run(MatchService::startNearbyHost,true)),true);
            if(!view.host){
                button("Find nearby matches",()->prepareNearby(false,()->run(MatchService::findNearby,true)),true);
                for(NearbyLink.Candidate peer:view.nearbyPeers){
                    button("Link to "+peer.label,()->run(s->s.selectNearby(peer.key),true),true);
                }
            }
            body.addView(label("Compare the linking code on both phones, then accept on both.",13,muted,false));
        }
        gap(12);button(optionsOpen?"Hide options":"Options",()->{optionsOpen=!optionsOpen;render();},true);
        button("Archived matches",this::archivedMatches,true);
        if(optionsOpen){
            optionSwitch("Require double tap","requireDoubleTap",true);
            optionSwitch("Show Subs","showSubs",false);
            optionSwitch("Show Short Corners","showShortCorners",true);
            optionSwitch("Timer alerts","timerAlerts",true);
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                button("Enable system notifications",()->{
                    Intent settings=new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName());
                    try{startActivity(settings);}catch(RuntimeException e){alert("Open app settings to enable notifications.");}
                },true);
            optionSwitch("Action notifications","actionNotifications",false);
            button("Close screen (keep match running)",()->confirm("Close screen?",
                "The match service will keep running. Return from the app notification.",
                ()->finish()),true);
            button("Player details timeout · "+playerPromptSeconds()+"s",this::configurePlayerPrompt,true);
        }
        if(!view.independent){
            gap(12);button(advanced?"Hide advanced connection options":"Advanced connection options",()->{advanced=!advanced;render();},true);
        }
        if(advanced&&!view.independent){
        button(showDiagnostics?"Hide diagnostics":"Show diagnostics",()->{showDiagnostics=!showDiagnostics;render();},true);
        if(showDiagnostics&&view.state==null){
        button("Start new host match (Bluetooth)",()->host(false,true),true);
        button("Start new host match (Wi-Fi)",()->host(true,true),true);
        }
        if(showDiagnostics&&view.host){
            button("Listen / reconnect (Bluetooth)",()->host(false,false),true);
            button("Listen / reconnect (Wi-Fi)",()->host(true,false),true);
            if(!view.code.isEmpty())button("Show Wi-Fi QR",()->showQr(view.addresses,view.code),true);
            button("Switch to join another host",this::switchToJoin,true);
        }else if(showDiagnostics){
            button("Connect to paired host (Bluetooth)",this::joinBluetooth,true);
            button("Scan Wi-Fi QR",this::scanQr,true);
            button("Connect to host (Wi-Fi)",this::joinWifi,true);
            if(m!=null)button("Join a different match",()->confirm("Clear local match?","Pending edits will be removed.",()->run(MatchService::newJoin,false)),true);
        }
        if(showDiagnostics)button("Android Bluetooth settings",()->startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)),true);
        }
        if(showDiagnostics&&advanced)button("Disconnect transport",()->run(MatchService::end,false),view.connected||view.reconnecting);
        if(showDiagnostics&&advanced){
        gap(10);body.addView(label("Diagnostics",19,navy,true));
        button("Simulate connection drop",()->new AlertDialog.Builder(this).setTitle("Drop duration")
          .setItems(new String[]{"5 seconds","15 seconds","30 seconds"},(d,i)->run(s->s.simulate(new int[]{5,15,30}[i]),false)).show(),view.connected&&view.ready);
        button("Transfer metrics",()->{if(service!=null)service.metrics(this::alert);},true);
        if(fieldOpen)fieldPanel();
        else button("Run tests: physical guide",()->openField(false),true);
        button("Share physical test report",()->fieldReport(false),true);
        button("Copy physical test report",()->fieldReport(true),true);
        button("Run automated scenarios",this::scenarios,!testsRunning);
        button("Open live diagnostics",()->LogViewer.show(this),true);
        button("Clear diagnostic history",()->LogViewer.clear(this),true);
        }
        gap(10);body.addView(label("Active matches run in a foreground service. Stop the connection from the notification when finished.",12,muted,false));
        updateLiveLabels();
        if(old>0)scroll.post(()->scroll.scrollTo(0,old));
    }
}


