package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.ImeSwitch;
import app.androidtv.mcpserver.core.legacy.KeyServerClient;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.PlaybackSource;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/**
 * The one place that picks the path (owner's decision: the server also works without Developer options).
 * Every capability with an ADB and a non-ADB way is an interface with two implementations: {@link Keys},
 * {@link Media}, {@link Volume}, {@link Screenshots}, {@link Keyboard}, each {@code .Adb} and
 * {@code .Accessibility}. Per call: the ADB path when the local ADB link is connected (and authorized), else the
 * accessibility path, the default (a reconnect is kicked in the background, never waited for). Tools depend only
 * on the interfaces; what a path cannot do is {@link #needsAdb}, built here only. The safety floor runs in the
 * tools before any send, so it is the same on both paths.
 */
public final class Backends {
    public static final String AUTO = "auto";
    public static final String ADB = "adb";
    public static final String ACCESSIBILITY = "accessibility";
    /**
     * Debug only (DumpReceiver's {@code input_backend} extra, guarded by android.permission.DUMP): auto, adb
     * (always the ADB path) or accessibility (never). In memory: a restart resets it.
     */
    private static volatile String override = AUTO;

    /** Sets the debug override; false if mode is not auto, adb or accessibility. */
    public static boolean override(String mode) {
        if (!AUTO.equals(mode) && !ADB.equals(mode) && !ACCESSIBILITY.equals(mode)) return false;
        override = mode;
        return true;
    }

    public static String override() {
        return override;
    }

    /** A path's own error result (an operation it cannot do, or refused); committed if earlier sends went. */
    public static final class Refusal extends IOException {
        private static final long serialVersionUID = 1L;
        public final transient ToolResult result;
        public final boolean committed;

        public Refusal(ToolResult result, boolean committed) {
            super(result.text);
            this.result = result;
            this.committed = committed;
        }
    }

    private final LocalAdb adb;
    /** The platform's accessibility/AudioManager input, or null (builds and tests without it). */
    final InputBackend input;
    private final Keys adbKeys;
    private final Keys accessibilityKeys;
    private final Media adbMedia;
    private final Media accessibilityMedia;
    private final Volume adbVolume;
    private final Volume accessibilityVolume;
    private final Screenshots adbScreenshots;
    private final Screenshots accessibilityScreenshots;
    private final Keyboard adbKeyboard;
    private final Keyboard accessibilityKeyboard;

    /** Wires both paths from what the platform has (every field of local may be null). */
    Backends(TvState tv, ServerFactory.Local local, ImeSwitch ime) {
        adb = local.adb;
        input = local.input;
        accessibilityKeys = new Keys.Accessibility(tv, this);
        accessibilityMedia = new Media.Accessibility(accessibilityKeys, this);
        accessibilityVolume = new Volume.Accessibility(this);
        accessibilityScreenshots = new Screenshots.Accessibility(this);
        accessibilityKeyboard = new Keyboard.Accessibility(this);
        if (adb == null) {
            adbKeys = null;
            adbMedia = null;
            adbVolume = null;
            adbScreenshots = null;
            adbKeyboard = null;
            return;
        }
        KeyTool.Sender command = new KeyTool.InputCommand(adb);
        KeyServerClient helper = local.keyServerApk == null ? null : new KeyServerClient(adb, local.keyServerApk, command);
        adbKeys = new Keys.Adb(helper == null ? command : helper);
        Device d = tv.device;
        PlaybackSource playback = new PlaybackSource(adb, local.elapsedRealtime != null ? local.elapsedRealtime
                : d::uptimeMs, d::uptimeMs, d);
        adbMedia = new Media.Adb(adb, playback, helper, adbKeys, d);
        adbVolume = new Volume.Adb(adb, adbKeys);
        adbScreenshots = local.codec == null ? null : new Screenshots.Adb(adb, new ScreenCapture(adb, local.codec));
        adbKeyboard = ime == null ? null : new Keyboard.Adb(adb, ime);
    }

    /** Whether this call takes the ADB path. Never blocks: a link that is down is reconnected in the background. */
    public boolean adb() {
        String m = override;
        if (adb == null || ACCESSIBILITY.equals(m)) return false;
        if (ADB.equals(m)) return true;
        LocalAdb.Status st = adb.status();
        if (st.connected()) return true;
        adb.connectInBackground();
        return adb.status().connected();
    }

    /** One call's path, resolved once so a call never mixes the two (ADB can come or go mid-call). */
    public static final class Path {
        public final boolean adb;
        public final Keys keys;
        public final Media media;
        public final Volume volume;
        public final Screenshots screenshots;
        public final Keyboard keyboard;

        Path(boolean adb, Keys keys, Media media, Volume volume, Screenshots screenshots, Keyboard keyboard) {
            this.adb = adb;
            this.keys = keys;
            this.media = media;
            this.volume = volume;
            this.screenshots = screenshots;
            this.keyboard = keyboard;
        }
    }

    /** The path for this call: ADB when connected, else accessibility. */
    public Path resolve() {
        boolean a = adb();
        return new Path(a, a ? adbKeys : accessibilityKeys, a ? adbMedia : accessibilityMedia,
                a ? adbVolume : accessibilityVolume,
                a && adbScreenshots != null ? adbScreenshots : accessibilityScreenshots,
                a && adbKeyboard != null ? adbKeyboard : accessibilityKeyboard);
    }

    public Keys keys() {
        return resolve().keys;
    }

    public Media media() {
        return resolve().media;
    }

    public Volume volume() {
        return resolve().volume;
    }

    public Screenshots screenshots() {
        return resolve().screenshots;
    }

    public Keyboard keyboard() {
        return resolve().keyboard;
    }

    /** Whether this build can take screenshots at all (snapshot hints), whatever the path now. */
    public boolean hasScreenshots() {
        return adbScreenshots != null;
    }

    /** The local ADB status, or unavailable when this build has no link. Never blocks. */
    public LocalAdb.Status status() {
        return adb == null ? new LocalAdb.Status(LocalAdb.UNAVAILABLE, "this server build has no local ADB link")
                : adb.status();
    }

    /** The one error for what the path in use cannot do: permission-missing, details.permission local_adb. */
    public ToolResult needsAdb(String what, String why, boolean committed) {
        return needsAdb(what, why, committed, status());
    }

    /**
     * permission-missing ({@code local_adb}): what needs USB debugging and why, whether anything was sent, and
     * what the user has to do given the link's state st.
     */
    public static ToolResult needsAdb(String what, String why, boolean committed, LocalAdb.Status st) {
        StringBuilder sb = new StringBuilder(what).append(" needs USB debugging on this TV");
        if (why != null) sb.append(" (").append(why).append(')');
        sb.append(committed ? ". Earlier steps of this call went through: call tv_snapshot. " : ". Nothing was sent. ");
        boolean retryable = false;
        switch (st.state) {
            case LocalAdb.WAITING_FOR_USER:
                sb.append("The TV is showing an \"Allow USB debugging?\" prompt for the MCP server. Ask the user to "
                        + "accept it on the TV with the remote, ticking \"Always allow from this computer\". Then call "
                        + "tv_info until local_adb is true and retry.");
                break;
            case LocalAdb.CONNECTING:
                sb.append("The server is still connecting to the TV's own ADB. Wait a few seconds and retry.");
                retryable = true;
                break;
            case LocalAdb.UNAUTHORIZED:
                sb.append("The TV did not allow the MCP server's debugging key (the prompt was denied or dismissed). "
                        + "Ask the user whether to try again: a minute later, tv_info shows the prompt once more, and "
                        + "they must accept it on the TV with the remote.");
                break;
            default:
                sb.append("Act by ref with tv_select / tv_focus where possible, or ask the user to turn on network "
                        + "debugging in the TV's Developer options (").append(InfoTool.clip(st.reason, 120))
                        .append("), then call tv_info.");
        }
        ToolResult r = ToolResult.error(ErrorCode.PERMISSION_MISSING, sb.toString(), retryable, committed);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) r.structured.get("error");
        error.put("details", Json.obj("permission", "local_adb"));
        return r;
    }

    /**
     * Maps what a path threw while doing what (e.g. "the key") to the tool failure; committedBefore: earlier
     * sends of this call went through.
     */
    public TvState.Failure failure(IOException e, String what, boolean committedBefore) {
        if (e instanceof Refusal) {
            Refusal r = (Refusal) e;
            return new TvState.Failure(r.result, r.committed || committedBefore);
        }
        if (e instanceof LocalAdb.NotConnected) {
            return new TvState.Failure(needsAdb(capitalized(what), "the local ADB link is not connected",
                    committedBefore, ((LocalAdb.NotConnected) e).status), committedBefore);
        }
        String after = " Call tv_snapshot before anything else.";
        if (e instanceof AdbException) {
            AdbException a = (AdbException) e;
            boolean committed = a.started || committedBefore;
            String msg = a.timedOut ? capitalized(what) + " did not finish in time; it may have reached the TV." + after
                    : a.started ? capitalized(what) + " failed midway; it may have reached the TV." + after
                    : capitalized(what) + " failed: the TV's ADB refused the command." + (committedBefore
                            ? " Earlier steps of this call went through." + after
                            : " Nothing was sent. Call tv_info to check local_adb.");
            return new TvState.Failure(ToolResult.error(a.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL, msg,
                    false, committed || a.timedOut), committed);
        }
        return new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed during " + what
                + "; it may have reached the TV." + after, false, true), true);
    }

    /** Like {@link #failure} for a read with no side effect (what: e.g. "the screen capture"). */
    public ToolResult readFailure(IOException e, String what) {
        if (e instanceof Refusal || e instanceof LocalAdb.NotConnected) return failure(e, what, false).result;
        return ToolResult.error(ErrorCode.INTERNAL, capitalized(what) + " over the local ADB link failed. Retry once; "
                + "if it fails again, call tv_info.");
    }

    private static String capitalized(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Server-authored, for tv_info: the path calls take now and what the accessibility path covers. */
    public String describe(Path path) {
        StringBuilder sb = new StringBuilder("Keys now: ").append(path.adb ? "local ADB" : "accessibility");
        if (!AUTO.equals(override)) sb.append(" (debug input_backend=").append(override).append(')');
        if (input == null) return sb.append('.').toString();
        return sb.append(". Without local ADB: BACK/HOME global actions, ")
                .append(input.sdk() >= InputBackend.SDK_DPAD_ACTIONS ? "D-pad and CENTER global actions"
                        : "arrows move focus along the accessibility tree and CENTER clicks the focused element "
                                + "(not in opaque apps)")
                .append(", media keys and volume via AudioManager; no long presses, MENU, channels, SEARCH, "
                        + "CAPTIONS, INFO, GUIDE, SETTINGS or DEL, no seeking, playback state, screenshots or "
                        + "server keyboard.")
                .toString();
    }
}
