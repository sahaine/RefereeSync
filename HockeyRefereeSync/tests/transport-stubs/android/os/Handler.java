package android.os;
public class Handler {
 private final java.util.concurrent.Executor executor;
 public Handler(Looper l){executor=Runnable::run;}
 public Handler(java.util.concurrent.Executor e){executor=e;}
 public boolean post(Runnable r){executor.execute(r);return true;}
}
