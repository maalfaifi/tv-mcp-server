package app.androidtv.mcpserver.core;

/**
 * When the screen counts as settled (protocol/README.md section 8): every policy, by what was done.
 * {@link ScreenReader} waits for one, {@link Action} also for what it {@link Expects}.
 */
final class Settle {
    /** What the action may bring, beyond a quiet screen. */
    enum Expects {
        NOTHING,
        /** Playback starts or stops: it is read afresh. */
        PLAYBACK,
        /** Another page of the app, which may come some time after the old one left ({@link #betweenPages}). */
        PAGE,
        /**
         * An app. It may hand over to another one: launcher entries can be trampolines (YouTube Music opens YouTube's
         * activity). If its screen is opaque, the pixels have to stop changing too ({@link ScreenStill}).
         */
        APP
    }

    /** For actions that wait by themselves. */
    static final Settle NONE = new Settle(0, 0);
    /** After one arrow key. */
    static final Settle ARROW = new Settle(120, 800);
    /** Between the keys of a sequence: short, as transient overlays hide in about 3 s. */
    static final Settle BETWEEN_KEYS = new Settle(100, 300);
    /** After a press that may open a page: select, CENTER, BACK, submitting text. */
    static final Settle PAGE = new Settle(300, 3000, null, Expects.PAGE);
    /** After a media key of tv_key. */
    static final Settle MEDIA_KEY = new Settle(300, 3000, null, Expects.PLAYBACK);
    /** After tv_media, which already waited for the player. */
    static final Settle MEDIA = new Settle(300, 2000, null, Expects.PLAYBACK);
    static final Settle VOLUME = new Settle(200, 1200);
    /** After text went into a field, or the on-screen keyboard closed. */
    static final Settle TEXT = new Settle(150, 1000);
    /** After ACTION_FOCUS, before looking where focus is. */
    static final Settle NODE_FOCUS = new Settle(40, 150);
    /** The same on a text field about to be submitted. */
    static final Settle FIELD_FOCUS = new Settle(100, 600);
    /** Between moving focus and an accessibility click: the app may still be loading what focus asked for. */
    static final Settle BEFORE_CLICK = new Settle(300, 1500);
    /** After pressing a launcher card, which may open its menu. */
    static final Settle CARD_MENU = new Settle(250, 1500);

    final long quietMs;
    final long maxMs;
    /** Package that must be in front before the quiet period counts, or null. */
    final String untilPackage;
    final Expects expects;

    private Settle(long quietMs, long maxMs) {
        this(quietMs, maxMs, null, Expects.NOTHING);
    }

    private Settle(long quietMs, long maxMs, String untilPackage, Expects expects) {
        this.quietMs = quietMs;
        this.maxMs = maxMs;
        this.untilPackage = untilPackage;
        this.expects = expects;
    }

    /** After count arrow keys sent in one go. */
    static Settle arrows(int count) {
        return new Settle(ARROW.quietMs + 30, ARROW.maxMs + 120L * count);
    }

    /** After HOME. */
    static Settle home(String launcher) {
        return new Settle(500, 5000, launcher, Expects.NOTHING);
    }

    /** After opening an app, or a link in it. */
    static Settle app(String pkg) {
        return new Settle(500, 8000, pkg, Expects.APP);
    }

    /** What is left of this policy after elapsedMs: a new quiet period, within the same maximum. */
    Settle remaining(long elapsedMs) {
        return new Settle(quietMs, maxMs - elapsedMs, untilPackage, expects);
    }

    /**
     * Quiet, but the old page is gone and the next one of the same activity has not come: on a slow TV no events come
     * for longer than the quiet period in between. Not so for an app that opens without readable elements (a new epoch),
     * nor while something plays: a player that hid its controls looks the same.
     */
    boolean betweenPages(Snapshot before, Snapshot after) {
        return expects == Expects.PAGE && before.tree.readable() && after.epochId == before.epochId
                && after.items.isEmpty() && !after.imeVisible && !Playback.isPlaying(after.playback);
    }
}
