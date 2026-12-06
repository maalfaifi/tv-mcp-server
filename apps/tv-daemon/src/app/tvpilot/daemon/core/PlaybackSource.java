package app.tvpilot.daemon.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The active MediaSession, read with {@code dumpsys media_session} over the daemon's local ADB link (about
 * 40 ms on the MiTV) and cached briefly, so snapshots stay fast: a snapshot reuses a reading up to
 * {@link TvState#PLAYBACK_TTL_MS} old; media actions and playback waits ask for a fresh one. The position is
 * extrapolated to the moment of each read. Never throws: no link or a failed read is "no playback".
 */
public final class PlaybackSource {
    static final long DUMP_TIMEOUT_MS = 3000;
    static final int DUMP_MAX_BYTES = 512 * 1024;
    static final String SERVICE = "exec:dumpsys media_session";

    private final LocalAdb adb;
    /** The TV's SystemClock.elapsedRealtime(): the clock of PlaybackState's update times. */
    private final LongSupplier elapsedRealtime;
    /** Clock for the cache's age. */
    private final LongSupplier clock;
    private String dump;
    private long readAt;
    private boolean have;
    /** How long the last dumpsys took (ms), for logs and the README's measurements. */
    public volatile long lastCostMs = -1;

    public PlaybackSource(LocalAdb adb, LongSupplier elapsedRealtime, LongSupplier clock) {
        this.adb = adb;
        this.elapsedRealtime = elapsedRealtime;
        this.clock = clock;
    }

    /** True when playback can be read now (the local ADB link is up). */
    public boolean available() {
        return adb.status().connected();
    }

    /** $defs/Playback or null, from a reading at most maxAgeMs old (0: read now). A fresh map every call. */
    public Map<String, Object> get(long maxAgeMs) {
        String d = read(maxAgeMs);
        return d == null ? null : MediaDump.playback(d, elapsedRealtime.getAsLong());
    }

    /** The picked session (package, actions) from a reading at most maxAgeMs old, or null. */
    public MediaDump.Session session(long maxAgeMs) {
        String d = read(maxAgeMs);
        return d == null ? null : MediaDump.pick(MediaDump.parse(d));
    }

    /** Forgets the cached reading (after a media action changed it). */
    public synchronized void invalidate() {
        have = false;
    }

    private synchronized String read(long maxAgeMs) {
        long now = clock.getAsLong();
        if (have && maxAgeMs > 0 && now - readAt <= maxAgeMs) return dump;
        if (!adb.status().connected()) return null; // never wait for the link inside a snapshot
        long t0 = System.nanoTime();
        try {
            dump = new String(adb.run(SERVICE, DUMP_TIMEOUT_MS, DUMP_MAX_BYTES), StandardCharsets.UTF_8);
        } catch (IOException e) {
            dump = null;
        }
        lastCostMs = (System.nanoTime() - t0) / 1_000_000;
        readAt = clock.getAsLong();
        have = true;
        return dump;
    }
}
