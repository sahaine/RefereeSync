package uk.co.refereesync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Typeface;

/** Compact, accessible transport indicators. A crossed icon means not carrying
 * this match, not that the device's radio is switched off. */
final class ConnectionBadge extends LinearLayout {
    private final Context context;
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private final boolean compact;
    ConnectionBadge(Context c, ConnectionRoute route){this(c,route,false);}
    ConnectionBadge(Context c, ConnectionRoute route,boolean compact) {
        super(c); context=c;this.compact=compact;setOrientation(HORIZONTAL);
        setGravity(android.view.Gravity.CENTER_VERTICAL);
        setPadding(0,compact?0:dp(5),0,compact?0:dp(4));
        addBadge(true, route==ConnectionRoute.WIFI);
        addBadge(false, route==ConnectionRoute.BLUETOOTH);
        if(route==ConnectionRoute.INTERNET){
            TextView cloud=new TextView(c);cloud.setText("☁");cloud.setTextSize(18);
            cloud.setTextColor(0xff146341);cloud.setContentDescription("Internet relay active");
            addView(cloud);
        }
    }
    private void addBadge(boolean wifi, boolean active) {
        int ink=active?0xff146341:0xff506474;
        LinearLayout pill=new LinearLayout(context);
        pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(active?0xffd8f3e3:0xffe1e7eb); bg.setCornerRadius(dp(18));
        pill.setBackground(bg);
        if(compact)pill.setPadding(dp(3),dp(3),dp(3),dp(3));
        else pill.setPadding(dp(8),dp(3),dp(10),dp(3));
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        pill.setContentDescription((wifi?"Wi-Fi":"Bluetooth")+(active?" active match connection":" not carrying match"));
        Glyph icon=new Glyph(context,wifi,active,ink);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.addView(icon,dp(compact?18:22),dp(compact?18:22));
        if(!compact){
            TextView text=new TextView(context);text.setText((wifi?"Wi-Fi":"Bluetooth")+(active?" · Active":""));
            text.setTextSize(13);text.setTextColor(ink);text.setTypeface(Typeface.DEFAULT,active?Typeface.BOLD:Typeface.NORMAL);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-2,-2);tp.leftMargin=dp(4);pill.addView(text,tp);
        }
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-2,-2);pp.rightMargin=dp(compact?3:8);addView(pill,pp);
    }
    private static final class Glyph extends View {
        final boolean wifi,active; final int ink;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        Glyph(Context c,boolean wifi,boolean active,int ink){super(c);this.wifi=wifi;this.active=active;this.ink=ink;}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);c.save();c.scale(getWidth()/24f,getHeight()/24f);
            p.setColor(ink);p.setStrokeWidth(2f);p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
            if(wifi){
                for(int r:new int[]{17,11,5}){
                    path.reset();path.moveTo(12-r*.72f,20-r*.72f);
                    path.quadTo(12,20-r*1.35f,12+r*.72f,20-r*.72f);c.drawPath(path,p);
                }
                p.setStyle(Paint.Style.FILL);c.drawCircle(12,20,1.5f,p);
            }else{
                path.reset();path.moveTo(7,7);path.lineTo(17,17);path.lineTo(12,21);
                path.lineTo(12,3);path.lineTo(17,7);path.lineTo(7,17);c.drawPath(path,p);
            }
            if(!active){
                p.setStyle(Paint.Style.STROKE);p.setColor(0xffe1e7eb);p.setStrokeWidth(4.5f);
                c.drawLine(3,3,21,21,p);p.setColor(ink);p.setStrokeWidth(1.8f);c.drawLine(3,3,21,21,p);
            }
            c.restore();
        }
    }
}
