package app.androidtv.mcpserver.android;

import app.androidtv.mcpserver.core.Log;

/** Routes core logging to logcat under the tag "Tvmcp". */
public final class AndroidLog implements Log {
    public static final String TAG = "Tvmcp";

    @Override
    public void info(String message) {
        android.util.Log.i(TAG, message);
    }

    @Override
    public void warn(String message, Throwable error) {
        android.util.Log.w(TAG, message, error);
    }
}
