package app.androidtv.mcpserver.android;

import android.content.Context;

/** Counts its starts; the real one needs the whole app. */
final class McpServerService {
    static int starts;
    /** Thrown at the next starts, or null. */
    static RuntimeException refusal;

    static void start(Context context) {
        starts++;
        if (refusal != null) throw refusal;
    }
}
