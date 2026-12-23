package app.androidtv.mcpserver.core.legacy;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import app.androidtv.mcpserver.core.ActionGate;
import app.androidtv.mcpserver.core.Device;
import app.androidtv.mcpserver.core.Keyboard;
import app.androidtv.mcpserver.core.Keys;
import app.androidtv.mcpserver.core.Media;
import app.androidtv.mcpserver.core.Platform;
import app.androidtv.mcpserver.core.Refusal;
import app.androidtv.mcpserver.core.ScreenCapture;
import app.androidtv.mcpserver.core.Screenshots;
import app.androidtv.mcpserver.core.StandardPlatform;
import app.androidtv.mcpserver.core.ToolFailure;
import app.androidtv.mcpserver.core.ToolResult;
import app.androidtv.mcpserver.core.Volume;

/**
 * The standard platform plus what the server's own ADB link does better. Per call: ADB when the link is connected
 * (and authorized), else {@link StandardPlatform}; a link that is down is reconnected in the background, never waited
 * for.
 */
public final class LegacyPlatform implements Platform {
    /** What the ADB side is built from. */
    public static final class Parts {
        public LocalAdb adb;
        /** Image encoder; null: no screenshots. */
        public ScreenCapture.Codec codec;
        /** The server's own APK, which holds the key injector run in the shell user's context; null: no injector. */
        public String keyServerApk;
        /** The server's own keyboard; null: none. */
        public ServerIme ime;
        /** Private-storage file for the user's input method while the server keyboard is active, or null. */
        public File imeState;
    }

    public static final String AUTO = "auto";
    public static final String ADB = "adb";
    public static final String ACCESSIBILITY = "accessibility";
    /**
     * Debug only (DumpReceiver's {@code input_backend} extra, guarded by android.permission.DUMP): auto, adb
     * (always ADB) or accessibility (never). In memory: a restart resets it.
     */
    private static volatile String override = AUTO;

    /** Sets the debug override; false if mode is not auto, adb or accessibility. */
    public static boolean override(String mode) {
        if (!AUTO.equals(mode) && !ADB.equals(mode) && !ACCESSIBILITY.equals(mode)) return false;
        override = mode;
        return true;
    }

    /** How long the start-up keyboard recovery waits for the link. */
    private static final long KEYBOARD_RECOVERY_WAIT_MS = 120_000;

    private final ActionGate gate;
    private final StandardPlatform standard;
    private final LocalAdb adb;
    private final Keys keys;
    private final Media media;
    private final Volume volume;
    /** Null without a codec. */
    private final Screenshots screenshots;
    private final Screenshots standardThenAdb;
    /** Null without a server IME. */
    private final ImeSwitch keyboard;

    public LegacyPlatform(Device device, ActionGate gate, StandardPlatform standard, Parts parts) {
        this.gate = gate;
        this.standard = standard;
        adb = parts.adb;
        Keys command = new InputCommand(adb);
        KeyServerClient helper = parts.keyServerApk == null ? null
                : new KeyServerClient(adb, parts.keyServerApk, command);
        keys = helper == null ? command : helper;
        media = new LegacyMedia(adb, new PlaybackSource(adb, device), helper, keys, device);
        volume = new LegacyVolume(adb, keys);
        screenshots = parts.codec == null ? null : new Screencap(adb, parts.codec);
        standardThenAdb = new ScreenshotFallback(standard.screenshots(), screenshots);
        keyboard = parts.ime == null ? null : new ImeSwitch(adb, parts.ime, parts.imeState);
    }

    /** Whether this call takes the ADB path. Never blocks. */
    private boolean useAdb() {
        String mode = override;
        if (ACCESSIBILITY.equals(mode)) return false;
        if (ADB.equals(mode) || adb.status().connected()) return true;
        adb.connectInBackground();
        return adb.status().connected();
    }

    @Override
    public Keys keys() {
        return useAdb() ? keys : standard.keys();
    }

    @Override
    public Media media() {
        return useAdb() ? media : standard.media();
    }

    @Override
    public Volume volume() {
        return useAdb() ? volume : standard.volume();
    }

    @Override
    public Screenshots screenshots() {
        return screenshots(useAdb());
    }

    private Screenshots screenshots(boolean useAdb) {
        if (!useAdb || screenshots == null) return standard.screenshots();
        // The standard ones are faster where Android has them (docs/reference/device-notes.md).
        return standard.screenshots().available() && !ADB.equals(override) ? standardThenAdb : screenshots;
    }

    @Override
    public Keyboard keyboard() {
        return keyboard(useAdb());
    }

    private Keyboard keyboard(boolean useAdb) {
        // The standard one, where Android has it, needs no switching of keyboards.
        boolean own = useAdb && keyboard != null && (ADB.equals(override) || !standard.keyboard().available());
        return own ? keyboard : standard.keyboard();
    }

    @Override
    public boolean hasKeys() {
        return true;
    }

    @Override
    public boolean hasScreenshots() {
        return screenshots != null || standard.hasScreenshots();
    }

    /** If a crash left the server keyboard active, switches the user's back once the link is up. */
    @Override
    public void start() {
        if (keyboard == null || !keyboard.interrupted()) return;
        Thread t = new Thread(() -> {
            try {
                recoverKeyboard(KEYBOARD_RECOVERY_WAIT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "tvmcp-ime-recover");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Connects the link (silently: its key was authorized, typing used it) and switches the user's keyboard back as
     * soon as it is up and no action runs. Never waits on the user: stops if the TV asks to allow the key.
     */
    void recoverKeyboard(long maxWaitMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        while (System.nanoTime() - deadline < 0) {
            adb.connectInBackground();
            LocalAdb.Status st = adb.status();
            if (st.connected() && gate.whenIdle(keyboard::recover)) return;
            if (LocalAdb.WAITING_FOR_USER.equals(st.state) || LocalAdb.UNAUTHORIZED.equals(st.state)) return;
            Thread.sleep(1000);
        }
    }

    /** tv_info is where a session starts and where the model checks after an error, so it connects lazily here. */
    @Override
    public Status status() {
        adb.connectInBackground();
        boolean useAdb = useAdb();
        LocalAdb.Status link = adb.status();
        return new Status(useAdb && link.connected(), screenshots(useAdb).available(),
                (useAdb ? media : standard.media()).readable(), keyboard(useAdb).available(),
                Arrays.asList(AdbWording.link(link), keysNow(useAdb)));
    }

    private String keysNow(boolean useAdb) {
        String mode = override;
        String coverage = standard.coverage();
        return "Keys now: " + (useAdb ? "local ADB" : "accessibility")
                + (AUTO.equals(mode) ? "" : " (debug input_backend=" + mode + ")")
                + (coverage == null ? "." : ". Without local ADB: " + coverage);
    }

    @Override
    public String why(Gap gap) {
        return AdbWording.why(gap);
    }

    @Override
    public ToolResult unsupported(String what, String why, boolean committed) {
        return AdbErrors.needsAdb(what, why, committed, adb.status());
    }

    @Override
    public ToolFailure failure(IOException e, String what, boolean committedBefore) {
        if (e instanceof Refusal) return ((Refusal) e).failure(this, committedBefore); // in this platform's words
        return AdbErrors.fromLink(e) ? AdbErrors.failure(e, what, committedBefore)
                : standard.failure(e, what, committedBefore);
    }

    @Override
    public ToolResult readFailure(IOException e, String what) {
        if (e instanceof Refusal) return failure(e, what, false).result;
        return AdbErrors.fromLink(e) ? AdbErrors.readFailure(e, what) : standard.readFailure(e, what);
    }
}
