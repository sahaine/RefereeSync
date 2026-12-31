package uk.co.refereesync;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;

/** Equal-sized, accessible icon controls for the pinned match header. */
final class MatchControlButton extends Button {
    enum Icon { UNDO, START, PAUSE, ADD, REMOVE, END, INDEPENDENT }
    private final Icon icon;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    MatchControlButton(Context c,Icon icon,String description,Runnable action,boolean enabled){
        super(c);this.icon=icon;setText("");setContentDescription(description);
        setMinWidth(0);setMinimumWidth(0);setMinHeight(0);setMinimumHeight(0);setPadding(0,0,0,0);
        setStateListAnimator(null);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x332160a0),null,new ColorDrawable(Color.WHITE)));
        setEnabled(enabled);setOnClickListener(v->action.run());
        if(android.os.Build.VERSION.SDK_INT>=26)setTooltipText(description);
    }
    @Override protected void onDraw(Canvas c){
        float d=getResources().getDisplayMetrics().density;
        c.save();c.translate(getWidth()/2f-13*d,getHeight()/2f-13*d);c.scale(d,d);
        p.setColor(isEnabled()?0xff14232f:0xff98a5ae);p.setStrokeWidth(2.4f);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
        if(icon==Icon.UNDO){
            c.drawArc(5,6,24,23,195,150,false,p);
            c.drawLine(5,9,11,3,p);c.drawLine(5,9,12,11,p);
        }else if(icon==Icon.START){
            Path t=new Path();t.moveTo(8,4);t.lineTo(22,13);t.lineTo(8,22);t.close();
            p.setStyle(Paint.Style.FILL);c.drawPath(t,p);
        }else if(icon==Icon.PAUSE){
            p.setStyle(Paint.Style.FILL);c.drawRoundRect(6,4,11,22,1,1,p);c.drawRoundRect(16,4,21,22,1,1,p);
        }else if(icon==Icon.END){
            p.setStyle(Paint.Style.FILL);c.drawRoundRect(5,5,21,21,3,3,p);
        }else if(icon==Icon.INDEPENDENT){
            c.drawArc(2,9,13,19,65,220,false,p);c.drawArc(13,7,24,17,245,220,false,p);
            c.drawLine(8,4,18,22,p);
        }else{
            c.drawCircle(13,14,9,p);c.drawLine(10,2,16,2,p);c.drawLine(13,2,13,5,p);
            c.drawLine(9,14,17,14,p);if(icon==Icon.ADD)c.drawLine(13,10,13,18,p);
        }
        c.restore();
    }
}
