package android.os;

/** Runs everything at once. */
public class Handler {
    public Handler(Looper looper) {}

    public final boolean post(Runnable r) {
        r.run();
        return true;
    }
}
