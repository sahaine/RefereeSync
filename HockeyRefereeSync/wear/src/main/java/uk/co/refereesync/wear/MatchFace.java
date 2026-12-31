package uk.co.refereesync.wear;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.function.IntConsumer;
import uk.co.refereesync.WearFrame;
import java.util.Locale;

/** Original, high-contrast round-screen layout; no weather/location widgets. */
final class MatchFace extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable cardIcon;
    private final Runnable details;
    private final IntConsumer addCard;
    private final int homeAction=View.generateViewId(),awayAction=View.generateViewId();
    private int pressedSide=-1;
    private WearFrame frame;
    private boolean linked;
    private String notice="";
    private static final int BG=0xff102331,WHITE=0xfff6f8fb,MUTED=0xffa9bdc9,
        CYAN=0xff55d9e8,OFF=0xff73828c,GREEN=0xff72e2a0,YELLOW=0xffffcf68,RED=0xffff8185;
    MatchFace(Context c,Runnable details,IntConsumer addCard){super(c);this.details=details;this.addCard=addCard;
        cardIcon=c.getDrawable(R.drawable.ic_card_hand);setClickable(true);
        setOnClickListener(v->details.run());setContentDescription("Match screen, tap to add an event");}
    private int sideAt(float x,float y){
        float scale=Math.min(getWidth(),getHeight())/300f;if(scale<=0)return -1;
        return WearFrame.penaltySide((x-(getWidth()-300*scale)/2)/scale,
            (y-(getHeight()-300*scale)/2)/scale);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int side=sideAt(e.getX(),e.getY());
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
            pressedSide=side;if(side>=0){setPressed(true);return true;}
        }else if(pressedSide>=0){
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                int selected=pressedSide;pressedSide=-1;setPressed(false);
                if(side==selected){announceForAccessibility(selected==0?"Home card":"Away card");addCard.accept(selected);}
            }else if(e.getActionMasked()==MotionEvent.ACTION_CANCEL){pressedSide=-1;setPressed(false);}
            return true;
        }
        return super.onTouchEvent(e);
    }
    @Override public boolean performClick(){
        // Penalty targets have their own action; the centre opens the event menu.
        if(pressedSide>=0)return true;
        return super.performClick();
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
        super.onInitializeAccessibilityNodeInfo(info);
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(homeAction,"Add Home card"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(awayAction,"Add Away card"));
    }
    @Override public boolean performAccessibilityAction(int action,android.os.Bundle args){
        if(action==homeAction||action==awayAction){addCard.accept(action==homeAction?0:1);return true;}
        return super.performAccessibilityAction(action,args);
    }
    void setFrame(WearFrame f,boolean linked,String notice){
        frame=f;this.linked=linked;this.notice=notice;
        setContentDescription(f==null?"No match data": "Home "+f.home+", Away "+f.away+
            ", period "+f.period+". Tap to add card. Long press for penalties");invalidate();
    }
    static String time(long ms){
        long seconds=Math.max(0,(ms+999)/1000);
        return String.format(Locale.UK,"%02d:%02d",seconds/60,seconds%60);
    }
    private void text(Canvas c,String s,float x,float y,float size,int color,boolean bold){
        p.setStyle(Paint.Style.FILL);p.setColor(color);p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(bold?Typeface.create("sans-serif-medium",Typeface.BOLD):Typeface.create("sans-serif",Typeface.NORMAL));
        p.setTextSize(size);c.drawText(s,x,y,p);
    }
    private int color(int kind){return kind==1?GREEN:kind==2?YELLOW:RED;}
    private void phone(Canvas c,float x,float y,boolean on){
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.5f);p.setColor(on?CYAN:OFF);
        c.drawRoundRect(x-6,y-10,x+6,y+10,2.5f,2.5f,p);
        c.drawLine(x-2,y+6,x+2,y+6,p);
        if(!on)c.drawLine(x-10,y+12,x+10,y-12,p);
        p.setStyle(Paint.Style.FILL);
    }
    private void penalty(Canvas c,int side,long now){
        float x=side==0?94:206;
        text(c,side==0?"HOME":"AWAY",x,194,14,MUTED,true);
        WearFrame.Penalty next=frame==null?null:frame.soonest(side,now);
        int col=next==null?OFF:color(next.kind);
        p.setStyle(Paint.Style.FILL);p.setColor(0xff1d394a);
        c.drawRoundRect(x-43,204,x+43,241,10,10,p);
        if(next!=null){p.setColor(col);c.drawRoundRect(x-43,210,x-39,235,2,2,p);}
        long left=next==null?0:frame.remaining(next,now);
        if(next==null||left==0){
            int cx=(int)(next==null?x:x-24);
            cardIcon.setBounds(cx-12,210,cx+12,234);cardIcon.draw(c);
            if(next!=null)text(c,"-"+time(-frame.signedRemaining(next,now)),x+15,229,12,MUTED,true);
        }else text(c,time(left),x+2,230,21,col,true);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);c.drawColor(BG);
        float scale=Math.min(getWidth(),getHeight())/300f;
        c.save();c.translate((getWidth()-300*scale)/2,(getHeight()-300*scale)/2);c.scale(scale,scale);
        long now=System.currentTimeMillis();
        boolean live=linked&&frame!=null&&now>=frame.wall-5000&&now-frame.wall<75000;
        phone(c,116,45,live);
        text(c,frame==null?"NO MATCH":"P"+frame.period+" / "+frame.periods,160,51,16,live?WHITE:MUTED,true);
        if(frame==null){
            text(c,"Waiting for",150,115,23,WHITE,true);
            text(c,"phone match",150,145,23,WHITE,true);
        }else{
            text(c,time(frame.periodEnd-frame.elapsedAt(now)),150,112,43,live&&frame.running?CYAN:WHITE,true);
            text(c,frame.home+" : "+frame.away,150,161,32,WHITE,true);
        }
        penalty(c,0,now);penalty(c,1,now);
        String footer=!notice.isEmpty()?notice:(live?"TAP · CARD":frame==null?"OPEN PHONE APP":"LINK STALE");
        text(c,footer,150,270,12,live?CYAN:MUTED,true);
        c.restore();
    }
}
