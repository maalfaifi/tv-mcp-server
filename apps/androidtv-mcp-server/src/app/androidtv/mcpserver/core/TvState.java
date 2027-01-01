package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/**
 * What the tools share: the TV as the platform in use shows it (snapshots, screenshots, a still screen), its refs, the
 * one-action gate and the pending confirmations. An {@link Action} acts on it.
 */
public final class TvState {
    /**
     * Still-screen quiet window, and how long the screen is watched after the tree settled: by actions, and by
     * tv_wait_for while something plays, since a video would keep it busy to its timeout.
     */
    static final long STILL_QUIET_MS = 1000;
    static final long STILL_MAX_MS = 6000;
    static final String ACCESSIBILITY_OFF = "The AskRemote accessibility service is off, so the server cannot read "
            + "the screen or act. Tell the user to enable it on the TV: Settings > Device Preferences > "
            + "Accessibility > AskRemote. Then call tv_info to check.";

    public final Device device;
    /** Everything beyond reading the screen: keys, media, volume, screenshots, the server keyboard. */
    public final Platform platform;
    public final RefRegistry registry = new RefRegistry();
    public final ScreenReader screen;
    public final ActionGate gate = new ActionGate();
    /** The safety floor's pending confirmations (tv_select, tv_key CENTER, tv_open_link). */
    public final Confirmations confirmations = new Confirmations();
    /** How old a playback reading a snapshot may reuse (ms). */
    public static final long PLAYBACK_TTL_MS = 1000;

    /** Timing logs. */
    private final Log log;

    public TvState(Device device, Platform.Factory platform, Log log) {
        this.device = device;
        this.log = log;
        screen = new ScreenReader(device, registry);
        this.platform = platform.create(screen, gate, log);
    }

    private Sight sight() {
        return Sight.of(platform);
    }

    /**
     * A screenshot now; unavailable (never an exception) when the platform has none or it failed; blocked, without
     * capturing, while the server's own screen is in front ({@link OwnScreen}).
     */
    public ScreenCapture.Shot shoot(int maxSide, boolean png) {
        if (device.ownScreen() != null) return ScreenCapture.Shot.blocked();
        try {
            return platform.screenshots().take(maxSide, png);
        } catch (IOException e) {
            return ScreenCapture.Shot.unavailable(platform.screenshots().available() ? "the capture failed; ask again"
                    : platform.why(Platform.Gap.ATTACHED_SCREENSHOT));
        }
    }

    /** Puts capture into structured content and the image (status ok) into the result. */
    static ToolResult attach(ToolResult r, ScreenCapture.Shot shot) {
        if (shot != null && "ok".equals(shot.status)) r.withImage(shot.mimeType, shot.data);
        return r;
    }

    public static ToolResult permissionMissing() {
        return permissionMissing(false);
    }

    /** committed: earlier steps of the call went through. */
    static ToolResult permissionMissing(boolean committed) {
        return ToolResult.error(ErrorCode.PERMISSION_MISSING, ACCESSIBILITY_OFF + (committed
                ? " Earlier steps of this call went through; look before retrying." : ""), false, committed)
                .withDetails(Json.obj("permission", "accessibility"));
    }

    /** A full snapshot now; permission-missing when the service is off. */
    public Snapshot snapshot(String region, int maxElements, String captureStatus) throws ToolFailure {
        return snapshot(region, maxElements, captureStatus, PLAYBACK_TTL_MS);
    }

    /**
     * A snapshot whose playback reading is at most playbackMaxAgeMs old (0: read now; negative: leave playback
     * null, for the navigator's many intermediate looks).
     */
    public Snapshot snapshot(String region, int maxElements, String captureStatus, long playbackMaxAgeMs)
            throws ToolFailure {
        Snapshot s = screen.read(region, maxElements, captureStatus, this::sight);
        if (playbackMaxAgeMs >= 0) s.setPlayback(platform.media().playback(playbackMaxAgeMs));
        return s;
    }

    /** A snapshot without playback: intermediate looks that never reach a result. */
    public Snapshot look() throws ToolFailure {
        return snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, -1);
    }

    /**
     * {@link #look()} that leaves refs and epochs alone: a new epoch stays new for the next snapshot. Its own refs and
     * epoch mean nothing.
     */
    Snapshot peek() throws ToolFailure {
        return new ScreenReader(device, new RefRegistry()).read("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, this::sight);
    }

    /** {@link #look()} in the middle of an action; committed: earlier steps of the call went through. */
    Snapshot look(boolean committed) throws ToolFailure {
        try {
            return look();
        } catch (ToolFailure f) {
            throw new ToolFailure(permissionMissing(committed), committed);
        }
    }

    public Snapshot snapshot() throws ToolFailure {
        return snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null);
    }

    /**
     * True when settling must watch the pixels: the tree cannot show change (opaque or none), and screenshots are
     * possible now. What plays does not matter: right after a link opens, a session can still be the last page's.
     */
    public boolean needsSight(Snapshot s) {
        return !s.tree.readable() && platform.screenshots().available();
    }

    /**
     * Watches the pixels until they stop changing, or cannot be seen; false when they still change at the deadline.
     * While something plays that is {@link #STILL_MAX_MS} at most, since a video never stops: one known to be playing
     * then counts as settled.
     */
    public boolean stillScreen(long deadline) throws InterruptedException {
        long t0 = device.uptimeMs();
        BooleanSupplier playing = () -> Playback.isPlaying(platform.media().playback(PLAYBACK_TTL_MS));
        if (playing.getAsBoolean()) deadline = Math.min(deadline, t0 + STILL_MAX_MS);
        int[] grabs = {0};
        Screenshots screenshots = platform.screenshots();
        String r = ScreenStill.await(() -> {
            grabs[0]++;
            try {
                return screenshots.signature();
            } catch (IOException e) {
                return null;
            }
        }, device, playing, STILL_QUIET_MS, deadline);
        log.info("still screen: " + r + " after " + (device.uptimeMs() - t0) + " ms, " + grabs[0] + " grabs");
        return !ScreenStill.MOVING.equals(r) || Playback.isVideoPlaying(platform.media().playback(PLAYBACK_TTL_MS));
    }

    /** After the tree settled: on a screen the tree cannot describe, false while the pixels keep changing. */
    boolean settledOnScreen() throws InterruptedException {
        Snapshot s;
        try {
            s = peek();
        } catch (ToolFailure f) {
            return true; // the after-snapshot reports it
        }
        return !needsSight(s) || stillScreen(device.uptimeMs() + STILL_MAX_MS);
    }
}
