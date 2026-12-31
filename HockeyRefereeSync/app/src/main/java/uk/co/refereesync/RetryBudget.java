package uk.co.refereesync;

/** Reset only after a successful match handshake, not a socket open. */
public final class RetryBudget {
    private int attempts;
    public long nextDelayMs(){return attempts>=5?-1:new long[]{750,1000,1500,2000,2000}[attempts++];}
    public void reset(){attempts=0;}
}
