package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * tv_key: remote keys through {@link Keys}. POWER and SLEEP are
 * not in the contract's Key enum, so they can never be sent. CENTER is a commit action: the safety floor classifies
 * the focused element first (needs-confirmation; a confirmed CENTER is re-checked against the same focused element). CENTER is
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

    private final TvState tv;

    public KeyTool(TvState tv) {
        this.tv = tv;
    }

    static Settle settle(String key, String launcher) {
        switch (key) {
            case "UP":
            case "DOWN":
            case "LEFT":
            case "RIGHT":
                return new Settle(120, 800, null);
            case "HOME":
                return new Settle(500, 5000, launcher);
            case "PLAY_PAUSE":
            case "PLAY":
            case "PAUSE":
            case "STOP":
            case "NEXT":
            case "PREVIOUS":
            case "FAST_FORWARD":
            case "REWIND":
                return new Settle(300, 3000, null).freshPlayback();
            default:
                return new Settle(300, 3000, null);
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
        List<String> sequence = null;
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
        int times = a.integer("times", 1, 1, InfoTool.KEY_TIMES_MAX);
        boolean longPress = a.bool("long_press", false);
        boolean confirmed = a.bool("confirmed", false);
        boolean screenshot = a.bool("screenshot", false);
        if (longPress && times != 1) throw a.bad("long_press requires times 1");
        if (confirmed && "CENTER".equals(key) && times != 1) throw a.bad("a confirmed CENTER requires times 1");
        if ("CENTER".equals(key) && times != 1) {
            // The safety floor classifies what each press activates, and the first press changes the screen:
            // so CENTER is pressed once per call (server rule, protocol/README.md section 9.2).
            throw a.bad("CENTER takes times 1: the safety floor checks each press against the screen it lands "
                    + "on. Call tv_key with key CENTER once per press, looking at the result in between");
        }
        Keys keys = tv.platform.keys();
        if (sequence != null) return new Sequence(tv, keys, sequence, confirmed).screenshot(screenshot).run();
        return new Press(tv, keys, key, times, longPress, confirmed).screenshot(screenshot).run();
    }

    /** One key, pressed times times or long. */
    private static final class Press extends Action {
        private final Keys keys;
        private final String key;
        private final int times;
        private final boolean longPress;
        private final boolean confirmed;

        Press(TvState tv, Keys keys, String key, int times, boolean longPress, boolean confirmed) {
            super(tv, "Tried to press " + key + (times > 1 ? " x" + times : ""),
                    KeyTool.settle(key, tv.device.launcherPackage()));
            this.keys = keys;
            this.key = key;
            this.times = times;
            this.longPress = longPress;
            this.confirmed = confirmed;
            if (OwnScreen.allows(Collections.singletonList(key))) allowOnOwnScreen();
        }

        @Override
        void check() throws ToolFailure {
            if (!"CENTER".equals(key)) return;
            Snapshot now = tv.look(false); // focus may have moved while before's playback was read
            Snapshot.Item focused = now.focused();
            if (focused == null) return; // nothing readable has focus: not classified
            // The approval covers one kind of press: a long press (often a different action, such as a card
            // menu) is asked about on its own.
            String kind = longPress ? "long" : "short";
            ToolFailure.throwIf(tv.confirmations.gate("key", "focus " + kind, now, focused, confirmed,
                    (longPress ? "Long-press" : "Press") + " CENTER on [" + focused.ref + "]", "call tv_key again with "
                            + "key CENTER, times 1, " + (longPress ? "long_press: true" : "no long_press")
                            + " and confirmed: true while [" + focused.ref + "] still has focus", tv.device.uptimeMs()));
        }

        @Override
        void act() throws ToolFailure {
            try {
                keys.send(KEYCODES.get(key), times, longPress);
            } catch (IOException e) {
                int pressed = e instanceof Refusal ? ((Refusal) e).pressed : 0;
                if (pressed > 0) description = "Pressed " + key + " " + pressed + " of " + times + " times, then stopped";
                throw tv.platform.failure(e, "the key", false);
            }
            description = (longPress ? "Long-pressed " : "Pressed ") + key + (times > 1 ? " x" + times : "");
        }
    }

    /**
     * The keys argument: 1 to {@link #SEQUENCE_MAX} keys of the Key enum, with at most one CENTER, and only as the
     * last key (a key after it would land on a screen the safety floor never saw).
     */
    static List<String> sequence(Args a, Object value) throws ToolFailure {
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
    private static final class Sequence extends Action {
        private final Keys sender;
        private final List<String> keys;
        private final boolean confirmed;
        private final List<String> done = new ArrayList<>();

        Sequence(TvState tv, Keys sender, List<String> keys, boolean confirmed) {
            super(tv, "Pressed " + Navigator.runs(keys),
                    KeyTool.settle(keys.get(keys.size() - 1), tv.device.launcherPackage()));
            this.sender = sender;
            this.keys = keys;
            this.confirmed = confirmed;
            if (OwnScreen.allows(keys)) allowOnOwnScreen(); // else refused whole: nothing is pressed
        }

        @Override
        void act() throws Exception {
            for (String k : keys) {
                description = done.isEmpty() ? "Tried to press " + k // until k went through
                        : "Pressed " + Navigator.runs(done) + ", then stopped at " + k;
                if (!done.isEmpty()) tv.screen.settle(new Settle(SEQUENCE_QUIET_MS, SEQUENCE_MAX_MS, null));
                if ("CENTER".equals(k)) checkCenter();
                send(tv, sender, k, 1, false, "the key", !done.isEmpty());
                done.add(k);
            }
            description = "Pressed " + Navigator.runs(keys);
        }

        private void checkCenter() throws ToolFailure {
            Snapshot now = tv.look(true); // CENTER is never the first key
            Snapshot.Item focused = now.focused();
            ToolResult refused = focused == null ? null : tv.confirmations.gate("key", "focus short", now,
                    focused, confirmed, "Press CENTER on [" + focused.ref + "]", "repeat this call with "
                            + "confirmed: true (the keys before CENTER are pressed again, so they must lead to ["
                            + focused.ref + "] again), or call tv_key with key CENTER and confirmed: true while ["
                            + focused.ref + "] still has focus", tv.device.uptimeMs());
            if (refused == null) return;
            description = "Pressed " + Navigator.runs(done) + ", then stopped before CENTER";
            throw new ToolFailure(Confirmations.afterKeys(refused, Navigator.runs(done)), true);
        }
    }

    /** Sends one key command, mapping failures while doing what; committedBefore: earlier keys of this call were sent. */
    static void send(TvState tv, Keys keys, String key, int times, boolean longPress, String what,
            boolean committedBefore) throws ToolFailure {
        try {
            keys.send(KEYCODES.get(key), times, longPress);
        } catch (IOException e) {
            throw tv.platform.failure(e, what, committedBefore);
        }
    }
}
