package uk.co.refereesync;

/** Ordered, bidirectional frame transport. All listener callbacks run on the main thread. */
public interface MatchTransport {
    interface Listener {
        void opened(String name,String address);
        void frame(String frame);
        void closed(String reason);
        default void status(String stage){}
    }
    void send(String frame);
    void stop();
    void destroy();
    String name();
    default int queueDepth(){return 0;}
    default long queueHighWater(){return 0;}
    default long queueMaxAgeMs(){return 0;}
}
