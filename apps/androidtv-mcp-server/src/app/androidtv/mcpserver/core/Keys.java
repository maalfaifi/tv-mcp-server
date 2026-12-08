package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;

/** Remote key presses ({@link Backends} picks the implementation per call). */
public interface Keys {
    /**
     * Sends times presses of keycode (or one long press). Throws {@link Backends.Refusal} for what the path cannot
     * do, else as {@link LocalAdb#run} does; map with {@link Backends#failure}.
     */
    void send(int keycode, int times, boolean longPress) throws IOException;

    /** Whether real D-pad presses (arrows, CENTER) exist; without them tv_select clicks and focus moves by node. */
    boolean dpad();

    /** Local ADB: the KeyServer helper, else {@code input keyevent}. Every key. */
    final class Adb implements Keys {
        private final KeyTool.Sender injector;

        Adb(KeyTool.Sender injector) {
            this.injector = injector;
        }

        @Override
        public void send(int keycode, int times, boolean longPress) throws IOException {
            injector.send(keycode, times, longPress);
        }

        @Override
        public boolean dpad() {
            return true;
        }
    }

    /**
     * What the AccessibilityService and AudioManager can do ({@link InputBackend}):
     * <ul>
     * <li>BACK, HOME: global actions (all API levels).</li>
     * <li>UP/DOWN/LEFT/RIGHT/CENTER: API 33+ the D-pad global actions; below, arrows move input focus to the nearest
     *     focusable element in that direction (ACTION_FOCUS, FocusFinder-like geometry on the snapshot) and CENTER is
     *     ACTION_CLICK on the input-focused element. Opaque trees, no focus or no neighbor: needs-ADB.</li>
     * <li>Media keys: AudioManager.dispatchMediaKeyEvent. VOLUME_UP/DOWN/MUTE: AudioManager on the music stream.</li>
     * <li>Everything else (MENU, channels, SEARCH, DEL, ENTER, long presses...): needs-ADB.</li>
     * </ul>
     */
    final class Accessibility implements Keys {
        private final TvState tv;
        private final Backends paths;

        Accessibility(TvState tv, Backends paths) {
            this.tv = tv;
            this.paths = paths;
        }

        @Override
        public boolean dpad() {
            return paths.input != null && paths.input.sdk() >= InputBackend.SDK_DPAD_ACTIONS;
        }

        @Override
        public void send(int keycode, int times, boolean longPress) throws IOException {
            String key = name(keycode);
            if (paths.input == null) throw refused(key, "this server build has no accessibility input", false);
            if (longPress) throw refused("A long press of " + key, "the accessibility service cannot hold keys", false);
            for (int i = 0; i < times; i++) {
                if (i > 0 && keycode >= 19 && keycode <= 22) pause();
                press(keycode, key, i > 0);
            }
        }

        static String name(int keycode) {
            if (keycode == TypeTool.KEYCODE_ENTER) return "ENTER";
            for (Map.Entry<String, Integer> e : KeyTool.KEYCODES.entrySet()) {
                if (e.getValue() == keycode) return e.getKey();
            }
            return "key " + keycode;
        }

        private Backends.Refusal refused(String key, String why, boolean committed) {
            return new Backends.Refusal(paths.needsAdb(key, why, committed), committed);
        }

        private static Backends.Refusal failed(String msg, boolean committed) {
            return new Backends.Refusal(ToolResult.error(ErrorCode.INTERNAL, msg + (committed
                    ? " Earlier presses went through; call tv_snapshot." : " Nothing was pressed."), false, committed),
                    committed);
        }

        private void press(int keycode, String key, boolean committed) throws IOException {
            InputBackend input = paths.input;
            switch (keycode) {
                case 4:
                    global(InputBackend.GLOBAL_BACK, key, committed);
                    return;
                case 3:
                    global(InputBackend.GLOBAL_HOME, key, committed);
                    return;
                case 19:
                case 20:
                case 21:
                case 22:
                case 23:
                    if (input.sdk() >= InputBackend.SDK_DPAD_ACTIONS) {
                        // GLOBAL_ACTION_DPAD_UP..CENTER = 16..20, in KEYCODE_DPAD_UP..CENTER (19..23) order.
                        global(InputBackend.GLOBAL_DPAD_UP + keycode - 19, key, committed);
                    } else if (keycode == 23) {
                        clickFocused(key, committed);
                    } else {
                        moveFocus(keycode, key, committed);
                    }
                    return;
                case 85:
                case 126:
                case 127:
                case 86:
                case 87:
                case 88:
                case 89:
                case 90:
                    if (!input.mediaKey(keycode)) throw failed("The TV did not take the media key " + key + ".", committed);
                    return;
                case 24:
                case 25:
                case 164:
                    int dir = keycode == 24 ? InputBackend.ADJUST_RAISE : keycode == 25 ? InputBackend.ADJUST_LOWER
                            : InputBackend.ADJUST_TOGGLE_MUTE;
                    if (!input.adjustVolume(dir)) throw failed("The TV refused the volume change (" + key + ").", committed);
                    return;
                default:
                    throw refused(key, "the accessibility service has no action for it", committed);
            }
        }

        private void global(int action, String key, boolean committed) throws Backends.Refusal {
            if (paths.input.globalAction(action)) return;
            if (!tv.device.accessibility()) throw new Backends.Refusal(TvState.permissionMissing(), committed);
            throw failed("The accessibility service refused " + key + ".", committed);
        }

        /** The screen for the focus paths; opaque trees and missing focus are refused. */
        private Snapshot.Item focused(String key, boolean committed, Snapshot[] out) throws Backends.Refusal {
            Snapshot s;
            try {
                s = tv.look();
            } catch (TvState.Failure f) {
                throw new Backends.Refusal(f.result, committed);
            }
            if (FocusTools.opaque(s)) throw refused(key, "this app exposes no usable accessibility tree", committed);
            Snapshot.Item f = s.focused();
            if (f == null) throw refused(key, "nothing readable has input focus", committed);
            out[0] = s;
            return f;
        }

        private void clickFocused(String key, boolean committed) throws Backends.Refusal {
            Snapshot.Item f = focused(key, committed, new Snapshot[1]);
            if (!tv.device.nodeAction(f.windowId, f.nodeId, UiNode.ACT_CLICK)) {
                throw refused(key, "the app refused a click on the focused element [" + f.ref + "]", committed);
            }
        }

        private void moveFocus(int keycode, String key, boolean committed) throws Backends.Refusal {
            Snapshot[] s = new Snapshot[1];
            Snapshot.Item f = focused(key, committed, s);
            Snapshot.Item t = neighbor(s[0], f, keycode);
            if (t == null) throw refused(key, "no focusable element that way in the accessibility tree", committed);
            if (!tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS)) {
                throw refused(key, "the app refused to move focus to [" + t.ref + "]", committed);
            }
        }

        /** Between repeated arrows: let focus land before the next look. */
        private void pause() throws IOException {
            try {
                tv.settle(new TvState.Settle(Navigator.ARROW_QUIET_MS, Navigator.ARROW_MAX_MS, null), tv.device.uptimeMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }

        /**
         * The nearest focusable element from f in the D-pad direction (keycode 19-22), in f's window, like Android's
         * FocusFinder: candidates lie beyond f's edge, those overlapping f's beam (its extent across the direction)
         * come first, then 13 x major distance squared plus minor distance squared. Null when there is none.
         */
        static Snapshot.Item neighbor(Snapshot s, Snapshot.Item f, int keycode) {
            if (f.bounds == null) return null;
            Snapshot.Item best = null;
            long bestScore = Long.MAX_VALUE;
            for (Snapshot.Item c : s.items.values()) {
                if (c.ref == f.ref || c.bounds == null || c.windowId != f.windowId || !c.enabled) continue;
                if (!c.focusable && !c.has(UiNode.ACT_FOCUS)) continue;
                if (!candidate(f.bounds, c.bounds, keycode)) continue;
                long major;
                long minor;
                boolean beam;
                int[] a = f.bounds;
                int[] b = c.bounds;
                switch (keycode) {
                    case 19: major = a[1] - b[3]; minor = c.centerX() - f.centerX(); beam = b[0] < a[2] && b[2] > a[0]; break;
                    case 20: major = b[1] - a[3]; minor = c.centerX() - f.centerX(); beam = b[0] < a[2] && b[2] > a[0]; break;
                    case 21: major = a[0] - b[2]; minor = c.centerY() - f.centerY(); beam = b[1] < a[3] && b[3] > a[1]; break;
                    default: major = b[0] - a[2]; minor = c.centerY() - f.centerY(); beam = b[1] < a[3] && b[3] > a[1]; break;
                }
                major = Math.max(0, major);
                long score = (beam ? 0 : 1L << 50) + 13 * major * major + minor * minor;
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            return best;
        }

        /** FocusFinder.isCandidate: dest lies in that direction from src ([left, top, right, bottom]). */
        static boolean candidate(int[] src, int[] dest, int keycode) {
            switch (keycode) {
                case 19: return (src[3] > dest[3] || src[1] >= dest[3]) && src[1] > dest[1];
                case 20: return (src[1] < dest[1] || src[3] <= dest[1]) && src[3] < dest[3];
                case 21: return (src[2] > dest[2] || src[0] >= dest[2]) && src[0] > dest[0];
                case 22: return (src[0] < dest[0] || src[2] <= dest[0]) && src[2] < dest[2];
                default: return false;
            }
        }
    }
}
