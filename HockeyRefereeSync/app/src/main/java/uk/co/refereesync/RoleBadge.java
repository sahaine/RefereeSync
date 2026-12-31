package uk.co.refereesync;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Role refers to the incident edit lock, which can move between phones.
 * When disconnected, show the last confirmed role rather than implying a live link. */
final class RoleBadge extends LinearLayout {
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    RoleBadge(Context c,boolean master,boolean linked){
        super(c);setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(18));
        bg.setColor(master?0xffffe3c5:0xffe1e7eb);setBackground(bg);
        setPadding(dp(8),dp(3),dp(10),dp(3));
        int ink=master?0xff85420b:0xff506474;
        String title=(linked?"":"Last confirmed · ")+(master?"Master":"Slave");
        setContentDescription(title+(master?", holds incident edit control":", does not hold incident edit control"));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        View icon=new RoleIcon(c,master,ink);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(icon,dp(22),dp(22));
        TextView text=new TextView(c);text.setText(title);text.setTextSize(13);text.setTextColor(ink);
        text.setTypeface(Typeface.DEFAULT,Typeface.BOLD);text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.leftMargin=dp(4);addView(text,p);
    }
    private static final class RoleIcon extends View {
        final boolean master;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final Path path=new Path();
        RoleIcon(Context c,boolean m,int ink){super(c);master=m;p.setColor(ink);}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);c.save();c.scale(getWidth()/24f,getHeight()/24f);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.8f);p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeCap(Paint.Cap.ROUND);
            if(master){
                path.reset();path.moveTo(3,8);path.lineTo(8,13);path.lineTo(12,5);path.lineTo(16,13);
                path.lineTo(21,8);path.lineTo(19,18);path.lineTo(5,18);path.close();c.drawPath(path,p);
                c.drawLine(6,21,18,21,p);
            }else{
                c.drawRoundRect(7,3,17,21,2,2,p);c.drawLine(10,17,14,17,p);
            }
            c.restore();
        }
    }
}
