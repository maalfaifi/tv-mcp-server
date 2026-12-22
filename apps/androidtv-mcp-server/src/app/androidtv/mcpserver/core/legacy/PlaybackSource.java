package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.LongSupplier;

import app.androidtv.mcpserver.core.AudioDump;
import app.androidtv.mcpserver.core.Device;
import app.androidtv.mcpserver.core.InfoTool;
import app.androidtv.mcpserver.core.Json;

/**
 * The active MediaSession, read with {@code dumpsys media_session} over the server's local ADB link (about
 * 40 ms on the MiTV) and cached briefly, so snapshots stay fast: a snapshot reuses a reading up to
 * {@link TvState#PLAYBACK_TTL_MS} old; media actions and playback waits ask for a fresh one. The position is
 * extrapolated to the moment of each read. Never throws: no link or a failed read is "no playback".
 *
 * <p>Players without a MediaSession (MovieBoxPro's, for one) still show in {@code dumpsys audio}'s
 * AudioPlaybackConfiguration list: when no session is playing and the foreground app (not the launcher) has a
 * started or paused media player, playback is that, with {@code source: "audio"} and no title, position or
 * actions (lower confidence: a started player can be silent, and the list knows nothing of the item).
 */
public final class PlaybackSource {
    static final long DUMP_TIMEOUT_MS = 3000;
    static final int DUMP_MAX_BYTES = 512 * 1024;
    static final String SERVICE = "exec:dumpsys media_session";
    static final String AUDIO_SERVICE = "exec:dumpsys audio";

    private final LocalAdb adb;
    /** The TV's SystemClock.elapsedRealtime(): the clock of PlaybackState's update times. */
    private final LongSupplier elapsedRealtime;
    /** Clock for the cache's age. */
    private final LongSupplier clock;
    /** Foreground package and uids for the audio fallback; null: no fallback. */
    private final Device apps;
    private final Reading sessions = new Reading(SERVICE);
    private final Reading audio = new Reading(AUDIO_SERVICE);
    /** How long the last dumpsys took (ms), for logs and the README's measurements. */
    public volatile long lastCostMs = -1;

    public PlaybackSource(LocalAdb adb, LongSupplier elapsedRealtime, LongSupplier clock) {
        this(adb, elapsedRealtime, clock, null);
    }

    public PlaybackSource(LocalAdb adb, LongSupplier elapsedRealtime, LongSupplier clock, Device apps) {
        this.adb = adb;
        this.elapsedRealtime = elapsedRealtime;
        this.clock = clock;
        this.apps = apps;
    }

    /** True when playback can be read now (the local ADB link is up). */
    public boolean available() {
        return adb.status().connected();
    }

    /** $defs/Playback or null, from a reading at most maxAgeMs old (0: read now). A fresh map every call. */
    public Map<String, Object> get(long maxAgeMs) {
        String d = sessions.read(maxAgeMs);
        Map<String, Object> p = d == null ? null : MediaDump.playback(d, elapsedRealtime.getAsLong());
        if (apps == null || d == null) return p; // no link: no fallback either
        if (p != null && "playing".equals(p.get("state"))) return p;
        String fg = apps.foregroundPackage();
        if (fg == null || fg.equals(apps.launcherPackage()) || (p != null && fg.equals(p.get("package")))) return p;
        int uid = apps.uidOf(fg);
        if (uid < 0) return p;
        String state = AudioDump.playerState(audio.read(maxAgeMs), uid);
        if (state == null) return p;
        return Json.obj(
                "state", state,
                "package", InfoTool.clip(fg, 200),
                "title", null,
                "subtitle", null,
                "position_ms", null,
                "duration_ms", null,
                "actions", Json.arr(),
                "source", "audio");
    }

    /** The picked session (package, actions) from a reading at most maxAgeMs old, or null. */
    public MediaDump.Session session(long maxAgeMs) {
        String d = sessions.read(maxAgeMs);
        return d == null ? null : MediaDump.pick(MediaDump.parse(d));
    }

    /** Forgets the cached readings (after a media action changed them). */
    public void invalidate() {
        sessions.invalidate();
        audio.invalidate();
    }

    /** One dumpsys service's output, cached. */
    private final class Reading {
        private final String service;
        private String dump;
        private long readAt;
        private boolean have;

        Reading(String service) {
            this.service = service;
        }

        synchronized void invalidate() {
            have = false;
        }

        synchronized String read(long maxAgeMs) {
            long now = clock.getAsLong();
            if (have && maxAgeMs > 0 && now - readAt <= maxAgeMs) return dump;
            if (!adb.status().connected()) return null; // never wait for the link inside a snapshot
            long t0 = System.nanoTime();
            try {
                dump = new String(adb.run(service, DUMP_TIMEOUT_MS, DUMP_MAX_BYTES), StandardCharsets.UTF_8);
            } catch (IOException e) {
                dump = null;
            }
            if (service.equals(SERVICE)) lastCostMs = (System.nanoTime() - t0) / 1_000_000;
            readAt = clock.getAsLong();
            have = true;
            return dump;
        }
    }
}
