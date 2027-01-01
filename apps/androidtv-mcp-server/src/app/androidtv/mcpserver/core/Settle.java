package app.androidtv.mcpserver.core;

/** When the screen counts as settled after an action (section 8, informative). */
public final class Settle {
    final long quietMs;
    final long maxMs;
    /** Package that must be in front before the quiet period counts, or null. */
    final String untilPackage;
    /**
     * Also accept any other app replacing the one in front before the action: launcher entries can be
     * trampolines into another package (YouTube Music opens YouTube's activity).
     */
    boolean handover;
    /** Read playback afresh for the after-state (media actions). */
    boolean freshPlayback;
    /** On an opaque or tree-less screen, also wait for the pixels to stop changing ({@link ScreenStill}). */
    boolean watchScreen;
    /** Quiet on an emptied page is not the end: the next page is still to come ({@link Action}). */
    boolean awaitPage;

    public Settle(long quietMs, long maxMs, String untilPackage) {
        this.quietMs = quietMs;
        this.maxMs = maxMs;
        this.untilPackage = untilPackage;
    }

    /** After a press that may open another page: select, CENTER, BACK. */
    static Settle page() {
        Settle s = new Settle(300, 3000, null);
        s.awaitPage = true;
        return s;
    }

    public Settle acceptHandover() {
        handover = true;
        return this;
    }

    public Settle freshPlayback() {
        freshPlayback = true;
        return this;
    }

    public Settle watchScreen() {
        watchScreen = true;
        return this;
    }
}
