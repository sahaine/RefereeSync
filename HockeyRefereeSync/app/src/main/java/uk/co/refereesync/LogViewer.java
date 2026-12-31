package uk.co.refereesync;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class LogViewer {
    public static final int SAVE_REQUEST=71;
    private LogViewer(){}
    public static void show(Activity a){
        DiagLog.i("UI","diagnostics opened");
        int pad=Math.round(12*a.getResources().getDisplayMetrics().density);
        LinearLayout layout=new LinearLayout(a);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(pad,pad,pad,pad);
        TextView hint=new TextView(a);
        hint.setText("Live, local logs. UTC timestamps can be compared between phones. Export after testing; sharing may disconnect Bluetooth/Wi-Fi.");
        hint.setTextSize(13);layout.addView(hint);
        CheckBox warnings=new CheckBox(a);warnings.setText("Warnings and errors only");layout.addView(warnings);
        CheckBox live=new CheckBox(a);live.setText("Live refresh");live.setChecked(true);layout.addView(live);
        ScrollView scroll=new ScrollView(a);
        TextView text=new TextView(a);text.setTypeface(Typeface.MONOSPACE);text.setTextSize(11);text.setTextIsSelectable(true);
        text.setPadding(4,4,4,4);scroll.addView(text);
        int height=Math.round(280*a.getResources().getDisplayMetrics().density);
        layout.addView(scroll,new LinearLayout.LayoutParams(-1,height));
        Handler h=new Handler(Looper.getMainLooper());
        java.util.concurrent.ScheduledExecutorService reader=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        java.util.concurrent.atomic.AtomicBoolean liveFlag=new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicBoolean warnFlag=new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean once=new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean(false);
        reader.scheduleWithFixedDelay(()->{
            if(closed.get()||(!liveFlag.get()&&!once.getAndSet(false)))return;
            once.set(false);String value=DiagLog.recent(warnFlag.get());
            h.post(()->{
                if(closed.get())return;
                boolean bottom=scroll.getChildAt(0).getHeight()-scroll.getScrollY()-scroll.getHeight()<80;
                if(!value.contentEquals(text.getText())){
                    text.setText(value);if(bottom)scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                }
            });
        },0,1,java.util.concurrent.TimeUnit.SECONDS);
        warnings.setOnCheckedChangeListener((v,b)->{warnFlag.set(b);once.set(true);});
        live.setOnCheckedChangeListener((v,b)->{liveFlag.set(b);once.set(true);});
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Diagnostics log").setView(layout)
            .setPositiveButton("Close",null).setNeutralButton("Share text",null).setNegativeButton("Copy",null).create();
        dialog.setOnShowListener(d->{
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->shareText(a));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->copy(a));
        });
        dialog.setOnDismissListener(d->{closed.set(true);reader.shutdownNow();});
        dialog.show();
        // Clearing is a separate explicit action, never part of an export.
        text.setOnLongClickListener(v->false);
    }
    private static void toast(Activity a,String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    private static String report(){
        String s=DiagLog.snapshot();
        return s==null||s.trim().isEmpty()?"Referee Sync: diagnostics unavailable":s;
    }
    private static void copy(Activity a){
        try{
            String s=report();if(s.length()>45000)s=s.substring(s.length()-45000);
            android.content.ClipboardManager cm=(android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);
            if(cm==null)throw new IllegalStateException();
            cm.setPrimaryClip(ClipData.newPlainText("RefereeSync diagnostics",s));
            toast(a,"Diagnostics copied. Paste into the chat.");
        }catch(RuntimeException e){toast(a,"Could not copy diagnostics.");}
    }
    private static void shareText(Activity a){
        try{
            String s=report();if(s.length()>45000)s=s.substring(s.length()-45000);
            Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,s);
            a.startActivity(Intent.createChooser(send,"Share diagnostics as text"));
        }catch(RuntimeException e){toast(a,"Could not share diagnostics.");}
    }
    private static void share(Activity a){
        try{
            DiagLog.i("LOG","share requested");
            File file=DiagLog.exportFile(a);android.net.Uri uri=LogProvider.uri(file);
            Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newUri(a.getContentResolver(),"Referee diagnostics",uri));
            a.startActivity(Intent.createChooser(send,"Share diagnostics"));
        }catch(Exception e){DiagLog.e("LOG","share failed cause="+e.getClass().getSimpleName());toast(a,"Could not share diagnostics.");}
    }
    private static void save(Activity a){
        try{
            DiagLog.i("LOG","save requested");
            Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE,"referee-sync-diagnostics.txt");
            a.startActivityForResult(i,SAVE_REQUEST);
        }catch(Exception e){DiagLog.e("LOG","save picker failed cause="+e.getClass().getSimpleName());toast(a,"No file picker available.");}
    }
    public static void saveResult(Activity a,int result,Intent data){
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null){DiagLog.i("LOG","save cancelled");return;}
        try(OutputStream out=a.getContentResolver().openOutputStream(data.getData(),"w")){
            if(out==null)throw new IOException();
            out.write(DiagLog.snapshot().getBytes(StandardCharsets.UTF_8));out.flush();
            DiagLog.i("LOG","save completed");toast(a,"Diagnostics saved.");
        }catch(Exception e){DiagLog.e("LOG","save failed cause="+e.getClass().getSimpleName());toast(a,"Could not save diagnostics.");}
    }
    /** Prepare the report automatically, then let Android's chooser deliver it
     * only to the app the operator selects. No background upload. */
    public static void fieldReport(Activity a,String report,boolean copy){
        new Thread(()->{
            try{
                String content=report+"\nAndroid API: "+android.os.Build.VERSION.SDK_INT+
                    "\nDevice model: "+android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL+"\n"+DiagLog.fieldExcerpt(report);
                File f=copy?null:DiagLog.exportText(a,content);
                a.runOnUiThread(()->{
                    if(a.isFinishing()||a.isDestroyed())return;
                    try{
                        if(copy){
                            android.content.ClipboardManager cm=(android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);
                            String text=content.length()>45000?content.substring(0,45000):content;
                            cm.setPrimaryClip(ClipData.newPlainText("RefereeSync field test report",text));
                            toast(a,"Report copied. Paste it into your chat.");
                        }else{
                            android.net.Uri uri=LogProvider.uri(f);
                            Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain")
                              .putExtra(Intent.EXTRA_SUBJECT,"RefereeSync physical test report")
                              .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            send.setClipData(ClipData.newUri(a.getContentResolver(),"RefereeSync test report",uri));
                            a.startActivity(Intent.createChooser(send,"Share test report"));
                        }
                    }catch(RuntimeException e){toast(a,"Could not share the report.");}
                });
            }catch(Exception e){a.runOnUiThread(()->toast(a,"Could not prepare the report."));}
        },"field-report").start();
    }
    public static void clear(Activity a){
        new AlertDialog.Builder(a).setTitle("Clear diagnostics?")
            .setMessage("This removes the local diagnostic history, not the match.")
            .setPositiveButton("Clear",(d,w)->{DiagLog.clear();toast(a,"Diagnostics cleared.");})
            .setNegativeButton("Cancel",null).show();
    }
}
