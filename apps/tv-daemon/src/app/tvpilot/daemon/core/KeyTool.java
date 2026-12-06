package app.tvpilot.daemon.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import app.tvpilot.daemon.core.adb.AdbException;

/**
 * tv_key: remote keys injected through the daemon's local ADB link. POWER and SLEEP are not in the contract's
 * Key enum, so they can never be sent. CENTER is a commit action: the safety floor classifies the focused
 * element first (needs-confirmation; a confirmed CENTER is re-checked against the same focused element). CENTER is
 * one press per call (times 1): a later press would land on a screen nobody classified.
 */
public final class KeyTool implements Tool {
    /** The contract's Key enum to Android KeyEvent codes. */
    static final Map<String, Integer> KEYCODES;

    static {
        Map<String, Integer> k = new LinkedHashMap<>();
        k.put("UP", 19);
        k.put("DOWN", 20);
        k.put("LEFT", 21);
        k.put("RIGHT", 22);
        k.put("CENTER", 23);
        k.put("BACK", 4);
        k.put("HOME", 3);
        k.put("MENU", 82);
        k.put("PLAY_PAUSE", 85);
        k.put("PLAY", 126);
        k.put("PAUSE", 127);
        k.put("STOP", 86);
        k.put("NEXT", 87);
        k.put("PREVIOUS", 88);
        k.put("FAST_FORWARD", 90);
        k.put("REWIND", 89);
        k.put("VOLUME_UP", 24);
        k.put("VOLUME_DOWN", 25);
        k.put("MUTE", 164); // KEYCODE_VOLUME_MUTE (KEYCODE_MUTE = 91 is the microphone)
        k.put("CHANNEL_UP", 166);
        k.put("CHANNEL_DOWN", 167);
        k.put("SEARCH", 84);
        k.put("CAPTIONS", 175);
        k.put("INFO", 165);
        k.put("GUIDE", 172);
        k.put("SETTINGS", 176);
        k.put("DEL", 67);
        KEYCODES = Collections.unmodifiableMap(k);
    }

    /** Sends key presses to the TV. */
    public interface Sender {
        /** Sends times presses of keycode (or one long press). Throws as {@link LocalAdb#run} does. */
        void send(int keycode, int times, boolean longPress) throws IOException;
    }

    /** One {@code input keyevent} process per call: every press of a batch in one command. */
    public static final class InputCommand implements Sender {
        static final long TIMEOUT_MS = 10_000;
        private final LocalAdb adb;

        public InputCommand(LocalAdb adb) {
            this.adb = adb;
        }

        static String command(int keycode, int times, boolean longPress) {
            StringBuilder sb = new StringBuilder("shell:input keyevent");
            if (longPress) sb.append(" --longpress");
            for (int i = 0; i < times; i++) sb.append(' ').append(keycode);
            return sb.toString();
        }

        @Override
        public void send(int keycode, int times, boolean longPress) throws IOException {
            byte[] out = adb.run(command(keycode, times, longPress), TIMEOUT_MS, 64 * 1024);
            String text = new String(out, java.nio.charset.StandardCharsets.UTF_8);
            if (text.contains("Exception") || text.contains("Error")) {
                throw new AdbException("input keyevent failed", true, false);
            }
        }
    }

    private final TvState tv;
    private final Sender sender;

    public KeyTool(TvState tv, Sender sender) {
        this.tv = tv;
        this.sender = sender;
    }

    static TvState.Settle settle(String key, String launcher) {
        switch (key) {
            case "UP":
            case "DOWN":
            case "LEFT":
            case "RIGHT":
                return new TvState.Settle(120, 800, null);
            case "HOME":
                return new TvState.Settle(500, 5000, launcher);
            case "PLAY_PAUSE":
            case "PLAY":
            case "PAUSE":
            case "STOP":
            case "NEXT":
            case "PREVIOUS":
            case "FAST_FORWARD":
            case "REWIND":
                return new TvState.Settle(300, 3000, null).freshPlayback();
            default:
                return new TvState.Settle(300, 3000, null);
        }
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        final String key;
        final int times;
        final boolean longPress;
        final boolean confirmed;
        final boolean screenshot;
        try {
            Args a = new Args("tv_key", arguments, "key", "times", "long_press", "confirmed", "screenshot");
            key = a.oneOf("key", null, new ArrayList<>(KEYCODES.keySet()), true);
            times = a.integer("times", 1, 1, InfoTool.KEY_TIMES_MAX);
            longPress = a.bool("long_press", false);
            confirmed = a.bool("confirmed", false);
            screenshot = a.bool("screenshot", false);
            if (longPress && times != 1) throw a.bad("long_press requires times 1");
            if (confirmed && "CENTER".equals(key) && times != 1) throw a.bad("a confirmed CENTER requires times 1");
            if ("CENTER".equals(key) && times != 1) {
                // The safety floor classifies what each press activates, and the first press changes the screen:
                // so CENTER is pressed once per call (daemon rule, protocol/README.md section 9.2).
                throw a.bad("CENTER takes times 1: the safety floor checks each press against the screen it lands "
                        + "on. Call tv_key with key CENTER once per press, looking at the result in between");
            }
        } catch (TvState.Failure f) {
            return f.result;
        }
        if (tv.adb == null) return TvState.localAdbMissing(tv.adbStatus());
        final int code = KEYCODES.get(key);
        String action = (longPress ? "Long-pressed " : "Pressed ") + key + (times > 1 ? " x" + times : "");
        TvState.Check floor = !"CENTER".equals(key) ? null : run -> {
            Snapshot.Item focused = run.before.focused();
            if (focused == null) return null; // nothing readable has focus: not classified
            // The approval covers one kind of press: a long press (often a different action, such as a card
            // menu) is asked about on its own.
            String kind = longPress ? "long" : "short";
            return tv.confirmations.gate("tv_key", "focus " + kind, run.before, focused, confirmed,
                    (longPress ? "Long-press" : "Press") + " CENTER on [" + focused.ref + "]", "call tv_key again with "
                            + "key CENTER, times 1, " + (longPress ? "long_press: true" : "no long_press")
                            + " and confirmed: true while [" + focused.ref + "] still has focus", tv.device.uptimeMs());
        };
        return tv.action(new TvState.Run(action), floor, run -> {
            try {
                sender.send(code, times, longPress);
            } catch (LocalAdb.NotConnected e) {
                throw new TvState.Failure(TvState.localAdbMissing(e.status));
            } catch (AdbException e) {
                if (e.timedOut) {
                    throw new TvState.Failure(ToolResult.error(ErrorCode.TIMEOUT, "The key command did not finish in "
                            + "time; the key may have been pressed. Call tv_snapshot before anything else.", false, true));
                }
                throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, e.started
                        ? "Sending the key failed midway; it may have been pressed. Call tv_snapshot before anything else."
                        : "The key could not be sent (the TV's ADB refused the command). Nothing was pressed. Call "
                                + "tv_info to check local_adb.", false, e.started));
            } catch (IOException e) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed while sending "
                        + "the key; it may have been pressed. Call tv_snapshot before anything else.", false, true));
            }
            return true;
        }, settle(key, tv.device.launcherPackage()), screenshot, null, null);
    }
}
