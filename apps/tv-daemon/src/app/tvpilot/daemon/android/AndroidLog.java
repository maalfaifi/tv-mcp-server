package app.tvpilot.daemon.android;

import app.tvpilot.daemon.core.Log;

/** Routes core logging to logcat under the tag "TVPilot". */
final class AndroidLog implements Log {
    static final String TAG = "TVPilot";

    @Override
    public void info(String message) {
        android.util.Log.i(TAG, message);
    }

    @Override
    public void warn(String message, Throwable error) {
        android.util.Log.w(TAG, message, error);
    }
}
