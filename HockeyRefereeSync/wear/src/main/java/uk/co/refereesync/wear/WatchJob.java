package uk.co.refereesync.wear;

import android.app.job.*;

/** Retry pending requests even if the match screen has been closed. */
public final class WatchJob extends JobService {
    @Override public boolean onStartJob(JobParameters p){
        WatchSync.flush(this,true);
        new android.os.Handler(getMainLooper()).postDelayed(()->{
            boolean retry=WatchStore.queue(this).next()!=null;jobFinished(p,retry);
        },10000);
        return true;
    }
    @Override public boolean onStopJob(JobParameters p){return true;}
}
