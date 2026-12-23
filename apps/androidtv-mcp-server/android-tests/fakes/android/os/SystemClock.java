package android.os;

public final class SystemClock {
    /** Tests set it. */
    public static long now = 1000;

    public static long uptimeMillis() {
        return now;
    }
}
