package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.adb.AdbException;

/**
 * tv_key: remote keys injected through the server's local ADB link. POWER and SLEEP are not in the contract's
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

    /** At most this many keys in one keys sequence. */
    static final int SEQUENCE_MAX = 10;
    /** Between the keys of a sequence: a short settle, not the full one (transient overlays hide in ~3 s). */
    static final long SEQUENCE_QUIET_MS = 100;
    static final long SEQUENCE_MAX_MS = 300;

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        final String key;
        final int times;
        final boolean longPress;
        final boolean confirmed;
        final boolean screenshot;
        List<String> sequence = null;
        try {
            Args a = new Args("key", arguments, "key", "keys", "times", "long_press", "confirmed", "screenshot");
            if (arguments.containsKey("keys")) {
                if (arguments.containsKey("key")) throw a.bad("give key or keys, not both");
                if (arguments.containsKey("times")) {
                    throw a.bad("times goes with key only; in keys, repeat an item instead (e.g. [\"DOWN\", \"DOWN\"])");
                }
                if (arguments.containsKey("long_press")) throw a.bad("long_press goes with key only");
                sequence = sequence(a, arguments.get("keys"));
            }
            if (sequence != null && sequence.size() == 1) {
                key = sequence.get(0);
                sequence = null;
            } else if (sequence != null) {
                key = sequence.get(sequence.size() - 1);
            } else {
                key = a.oneOf("key", null, new ArrayList<>(KEYCODES.keySet()), true);
            }
            times = a.integer("times", 1, 1, InfoTool.KEY_TIMES_MAX);
            longPress = a.bool("long_press", false);
            confirmed = a.bool("confirmed", false);
            screenshot = a.bool("screenshot", false);
            if (longPress && times != 1) throw a.bad("long_press requires times 1");
            if (confirmed && "CENTER".equals(key) && times != 1) throw a.bad("a confirmed CENTER requires times 1");
            if ("CENTER".equals(key) && times != 1) {
                // The safety floor classifies what each press activates, and the first press changes the screen:
                // so CENTER is pressed once per call (server rule, protocol/README.md section 9.2).
                throw a.bad("CENTER takes times 1: the safety floor checks each press against the screen it lands "
                        + "on. Call tv_key with key CENTER once per press, looking at the result in between");
            }
        } catch (TvState.Failure f) {
            return f.result;
        }
        if (tv.adb == null) return TvState.localAdbMissing(tv.adbStatus());
        if (sequence != null) return sequence(sequence, confirmed, screenshot);
        final int code = KEYCODES.get(key);
        String action = (longPress ? "Long-pressed " : "Pressed ") + key + (times > 1 ? " x" + times : "");
        TvState.Check floor = !"CENTER".equals(key) ? null : run -> {
            Snapshot.Item focused = run.before.focused();
            if (focused == null) return null; // nothing readable has focus: not classified
            // The approval covers one kind of press: a long press (often a different action, such as a card
            // menu) is asked about on its own.
            String kind = longPress ? "long" : "short";
            return tv.confirmations.gate("key", "focus " + kind, run.before, focused, confirmed,
                    (longPress ? "Long-press" : "Press") + " CENTER on [" + focused.ref + "]", "call tv_key again with "
                            + "key CENTER, times 1, " + (longPress ? "long_press: true" : "no long_press")
                            + " and confirmed: true while [" + focused.ref + "] still has focus", tv.device.uptimeMs());
        };
        return tv.action(new TvState.Run(action), floor, run -> {
            send(code, times, longPress, false);
            return true;
        }, settle(key, tv.device.launcherPackage()), screenshot, null, null);
    }

    /**
     * The keys argument: 1 to {@link #SEQUENCE_MAX} keys of the Key enum, with at most one CENTER, and only as the
     * last key (a key after it would land on a screen the safety floor never saw).
     */
    static List<String> sequence(Args a, Object value) throws TvState.Failure {
        if (!(value instanceof List)) throw a.bad("keys must be an array of keys");
        List<?> raw = (List<?>) value;
        if (raw.isEmpty() || raw.size() > SEQUENCE_MAX) throw a.bad("keys must hold 1 to " + SEQUENCE_MAX + " keys");
        List<String> out = new ArrayList<>();
        for (Object o : raw) {
            if (!(o instanceof String) || !KEYCODES.containsKey(o)) {
                throw a.bad("every item of keys must be one of " + String.join(", ", KEYCODES.keySet()));
            }
            out.add((String) o);
        }
        int center = out.indexOf("CENTER");
        if (center >= 0 && center != out.size() - 1) {
            throw a.bad("CENTER may only be the last key of a sequence, and only once: the safety floor checks it "
                    + "against the screen right before it is pressed");
        }
        return out;
    }

    /**
     * A key sequence: each key with a short settle after it, then the usual settle of the last key, and one change
     * summary for all of them. A final CENTER is classified by the safety floor against a fresh look at the
     * screen right before it; needs-confirmation stops the sequence there (the earlier keys were pressed).
     */
    private ToolResult sequence(List<String> keys, boolean confirmed, boolean screenshot) throws Exception {
        String last = keys.get(keys.size() - 1);
        return tv.action(new TvState.Run("Pressed " + Navigator.runs(keys)), null, run -> {
            List<String> done = new ArrayList<>();
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                if (i > 0) tv.settle(new TvState.Settle(SEQUENCE_QUIET_MS, SEQUENCE_MAX_MS, null), tv.device.uptimeMs());
                if ("CENTER".equals(k)) {
                    Snapshot now = tv.look();
                    Snapshot.Item focused = now.focused();
                    ToolResult refused = focused == null ? null : tv.confirmations.gate("key", "focus short", now,
                            focused, confirmed, "Press CENTER on [" + focused.ref + "]", "repeat this call with "
                                    + "confirmed: true (the keys before CENTER are pressed again, so they must lead to ["
                                    + focused.ref + "] again), or call tv_key with key CENTER and confirmed: true while ["
                                    + focused.ref + "] still has focus", tv.device.uptimeMs());
                    if (refused != null) {
                        run.action = "Pressed " + Navigator.runs(done) + ", then stopped before CENTER";
                        throw new TvState.Failure(Confirmations.afterKeys(refused, Navigator.runs(done)), true);
                    }
                }
                send(KEYCODES.get(k), 1, false, !done.isEmpty());
                done.add(k);
            }
            return true;
        }, settle(last, tv.device.launcherPackage()), screenshot, null, null);
    }

    /** Sends one key command, mapping link failures; committedBefore: earlier keys of this call were sent. */
    private void send(int code, int times, boolean longPress, boolean committedBefore) throws TvState.Failure {
        String before = committedBefore ? " Earlier keys of this call were pressed." : "";
        try {
            sender.send(code, times, longPress);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status), committedBefore);
        } catch (AdbException e) {
            if (e.timedOut) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.TIMEOUT, "The key command did not finish in "
                        + "time; the key may have been pressed." + before + " Call tv_snapshot before anything else.",
                        false, true), committedBefore);
            }
            boolean committed = e.started || committedBefore;
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, e.started
                    ? "Sending the key failed midway; it may have been pressed." + before + " Call tv_snapshot before "
                            + "anything else."
                    : "The key could not be sent (the TV's ADB refused the command)." + (committedBefore ? before
                            + " Call tv_snapshot before anything else." : " Nothing was pressed. Call tv_info to check "
                            + "local_adb."), false, committed), committedBefore);
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed while sending "
                    + "the key; it may have been pressed. Call tv_snapshot before anything else.", false, true),
                    committedBefore);
        }
    }
}
