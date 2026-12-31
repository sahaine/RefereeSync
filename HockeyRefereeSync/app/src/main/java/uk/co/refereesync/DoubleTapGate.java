package uk.co.refereesync;

/** One activation per two nearby taps. Does not consume keyboard/accessibility clicks. */
public final class DoubleTapGate {
    public static final long WINDOW_MS=450;
    private long first=-1;
    private float x,y;
    public boolean tap(long time,float px,float py,float slop){
        float dx=px-x,dy=py-y;
        if(first>=0&&time>=first&&time-first<=WINDOW_MS&&dx*dx+dy*dy<=slop*slop){
            first=-1;return true;
        }
        first=time;x=px;y=py;return false;
    }
    public void cancel(){first=-1;}
}
