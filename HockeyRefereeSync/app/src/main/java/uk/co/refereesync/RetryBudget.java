package uk.co.refereesync;

/** Reset only after a successful match handshake, not a socket open. */
public final class RetryBudget {
    private int attempts;
    public long nextDelayMs(){return attempts>=5?-1:1000L<<attempts++;}
    public void reset(){attempts=0;}
}
