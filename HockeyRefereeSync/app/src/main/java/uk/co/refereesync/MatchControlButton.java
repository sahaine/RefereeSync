package uk.co.refereesync;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;

/** Labelled, accessible controls for the pinned clock and secondary actions. */
final class MatchControlButton extends Button {
    enum Icon { UNDO, START, PAUSE, ADD, REMOVE, END, INDEPENDENT }
    private final Icon icon;
    private final String caption;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    MatchControlButton(Context c,Icon icon,String description,Runnable action,boolean enabled){
        super(c);this.icon=icon;
        caption=icon==Icon.UNDO?"Undo":icon==Icon.ADD?"+ Time":icon==Icon.REMOVE?"− Time":
            icon==Icon.END?"End match":description;
        setText("");setContentDescription(description);setPadding(0,0,0,0);
        setMinWidth(0);setMinimumWidth(0);setMinHeight(0);setMinimumHeight(0);setStateListAnimator(null);
        boolean primary=icon==Icon.START||icon==Icon.PAUSE;
        GradientDrawable shape=new GradientDrawable();shape.setCornerRadius(dp(9));
        shape.setColor(primary?0xff1764ba:0xfff5f8fb);
        shape.setStroke((int)Math.max(1,dp(1)),primary?0xff1764ba:0xffd5e0e9);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x332160a0),shape,null));
        setEnabled(enabled);setOnClickListener(v->action.run());
        if(android.os.Build.VERSION.SDK_INT>=26)setTooltipText(description);
    }
    @Override protected void onDraw(Canvas c){
        boolean secondary=icon==Icon.END||icon==Icon.INDEPENDENT;
        boolean primary=icon==Icon.START||icon==Icon.PAUSE;
        int color=!isEnabled()?0xff91a1ae:primary?0xffffffff:0xff30485f;
        p.setColor(color);p.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
        p.setTextSize(11*getResources().getDisplayMetrics().scaledDensity);
        p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);
        float max=secondary?getWidth()-dp(48):getWidth()-dp(6);
        float width=p.measureText(caption);
        if(width>max&&max>0)p.setTextSize(p.getTextSize()*max/width);
        float textWidth=p.measureText(caption);
        float start=(getWidth()-textWidth-dp(32))/2;
        float cx=secondary?start+dp(32)+textWidth/2:getWidth()/2f;
        float iconX=secondary?start+dp(12):cx;
        float iconY=secondary?getHeight()/2f:dp(18);
        c.save();c.translate(iconX-dp(12),iconY-dp(12));
        float d=getResources().getDisplayMetrics().density;c.scale(d,d);
        p.setColor(color);p.setStrokeWidth(2);p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
        if(icon==Icon.UNDO){
            c.drawArc(4,6,23,23,195,150,false,p);
            c.drawLine(4,9,10,3,p);c.drawLine(4,9,11,12,p);
        }else if(icon==Icon.START){
            Path t=new Path();t.moveTo(7,3);t.lineTo(22,12);t.lineTo(7,21);t.close();
            p.setStyle(Paint.Style.FILL);c.drawPath(t,p);
        }else if(icon==Icon.PAUSE){
            p.setStyle(Paint.Style.FILL);c.drawRoundRect(6,3,11,21,1,1,p);c.drawRoundRect(15,3,20,21,1,1,p);
        }else if(icon==Icon.END){
            c.drawRoundRect(5,5,20,20,3,3,p);
        }else if(icon==Icon.INDEPENDENT){
            c.drawArc(2,9,13,19,65,220,false,p);c.drawArc(13,7,24,17,245,220,false,p);
            c.drawLine(8,4,18,22,p);
        }else{
            c.drawCircle(13,14,9,p);c.drawLine(10,2,16,2,p);c.drawLine(13,2,13,5,p);
            c.drawLine(9,14,17,14,p);if(icon==Icon.ADD)c.drawLine(13,10,13,18,p);
        }
        c.restore();
        p.setStyle(Paint.Style.FILL);p.setColor(color);p.setTextAlign(Paint.Align.CENTER);
        float baseline=secondary?getHeight()/2f-(p.ascent()+p.descent())/2:Math.min(getHeight()-dp(4)-p.descent(),dp(36)-p.ascent());
        c.drawText(caption,cx,baseline,p);
    }
}
