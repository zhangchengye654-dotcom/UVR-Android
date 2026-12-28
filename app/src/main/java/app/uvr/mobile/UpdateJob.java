package app.uvr.mobile;
import android.app.job.*;
public final class UpdateJob extends JobService {
    @Override public boolean onStartJob(JobParameters job) {
        if(!TrackPair.prefs(this).getBoolean("auto",true))return false;
        Updates.check(this,false,()->jobFinished(job,false));
        return true;
    }
    @Override public boolean onStopJob(JobParameters job){return false;}
}
