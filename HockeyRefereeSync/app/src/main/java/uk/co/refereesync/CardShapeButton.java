package uk.co.refereesync;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;

/** A compact, accessible touch target. Shape as well as colour identifies the card. */
final class CardShapeButton extends Button {
    private final int kind;
    private final boolean bright;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path triangle=new Path();
    CardShapeButton(Context context,String kind,String team,Runnable action,boolean enabled){
        this(context,kind,team,action,enabled,false);
    }
    CardShapeButton(Context context,String kind,String team,Runnable action,boolean enabled,boolean bright){
        super(context);this.bright=bright;
        this.kind=kind.equals("GREEN")?1:kind.equals("YELLOW")?2:3;
        setTag("card-shape:"+(this.kind==1?"triangle":this.kind==2?"square":"circle"));
        setText("");setContentDescription(kind+" · "+(team.equals("A")?"Home":"Away"));
        setAllCaps(false);setPadding(0,0,0,0);setMinWidth(0);setMinimumWidth(0);
        setMinHeight(0);setMinimumHeight(0);setGravity(Gravity.CENTER);
        setStateListAnimator(null);
        GradientDrawable shape=new GradientDrawable();
        shape.setColor(this.kind==1?0xffe4f5e9:this.kind==2?0xfffff2ca:0xfffde7e9);
        shape.setCornerRadius(dp(8));
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000),shape,null));
        setEnabled(enabled);setOnClickListener(v->action.run());
        if(android.os.Build.VERSION.SDK_INT>=26)setTooltipText(kind+" card · "+(team.equals("A")?"Home":"Away"));
    }
    private float dp(float n){return n*getResources().getDisplayMetrics().density;}
    @Override protected void onDraw(Canvas canvas){
        float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(dp(12),Math.min(getWidth(),getHeight())*.32f);
        int fill=kind==1?0xffa7e3b1:kind==2?0xffffe69a:0xfff5a6a6;
        fill=kind==1?0xff27ad57:kind==2?0xffe7b52c:0xffdc3e4b;
        int edge=kind==1?0xff24733d:kind==2?0xff806000:0xffa52532;
        paint.setStyle(Paint.Style.FILL);paint.setColor(fill);paint.setAlpha(isEnabled()?255:100);
        if(kind==1){
            triangle.reset();triangle.moveTo(x,y-r);triangle.lineTo(x+r,y+r*.85f);
            triangle.lineTo(x-r,y+r*.85f);triangle.close();canvas.drawPath(triangle,paint);
        }else if(kind==2)canvas.drawRoundRect(x-r,y-r,x+r,y+r,dp(2),dp(2),paint);
        else canvas.drawCircle(x,y,r,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(edge);
        paint.setAlpha(isEnabled()?255:100);
        if(kind==1)canvas.drawPath(triangle,paint);
        else if(kind==2)canvas.drawRoundRect(x-r,y-r,x+r,y+r,dp(2),dp(2),paint);
        else canvas.drawCircle(x,y,r,paint);
        if(isFocused()){
            paint.setColor(0xff14232f);paint.setStrokeWidth(dp(2));
            canvas.drawRoundRect(dp(3),dp(3),getWidth()-dp(3),getHeight()-dp(3),dp(6),dp(6),paint);
        }
    }
}
