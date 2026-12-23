package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.Snapshot.Orientation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Moves focus to an element (tv_focus, and tv_select before it presses). A ladder of three rungs, cheapest first,
 * each verified by reading the screen:
 * <ol>
 * <li>First, when keys work: an open on-screen keyboard takes the D-pad and CENTER, so BACK closes it (verified:
 *     the keyboard is gone, same screen).</li>
 * <li><b>accessibility</b>: ACTION_FOCUS (input focus, not accessibility focus) on the node, verified about 150 ms
 *     later on a fresh read: the node must have input focus in the window that has input focus (Google TV often
 *     ignores the action; then the D-pad rungs take over).</li>
 * <li><b>predicted</b>: a D-pad path computed from the row structure, row first (vertical moves to the target's
 *     row, then sideways along it), each leg sent as one batch of keys and verified with one look. A leg that
 *     ends anywhere unexpected hands over to the next rung from where focus is.</li>
 * <li><b>stepped</b>: one key at a time, reading the screen after each, with the rules learned on
 *     the real TV: row first (RIGHT on the top tab bar switches tabs), a carousel is "stuck" only if both the
 *     focused bounds and label are unchanged (fixed-focus carousels scroll items under a fixed slot), relocate
 *     the target by label preferring focusable matches, a visit-count loop guard, dead-end detection, and at
 *     most {@link #MAX_PRESSES} presses in all.</li>
 * </ol>
 * Pure Java: the TV is behind {@link Tv}. Failure messages are server-authored and name elements by ref only.
 */
public final class Navigator {
    public static final int MAX_PRESSES = 25;
    /** {@link Result#failure}: accessibility focus did not get there and there are no arrow keys. */
    static final String NO_KEYS = "no-keys";
    /** Accessibility focus is judged after this long. */
    static final long A11Y_VERIFY_MS = 150;
    static final long ARROW_QUIET_MS = 120;
    static final long ARROW_MAX_MS = 800;
    /** After BACK closed the on-screen keyboard. */
    static final long IME_QUIET_MS = 150;
    static final long IME_MAX_MS = 1000;
    /**
     * Debug only (set through DumpReceiver's nav_skip extra, guarded by android.permission.DUMP): rungs
     * to skip, e.g. "accessibility" or "accessibility,predicted", to measure the lower rungs on a real TV.
     */
    public static volatile String debugSkip = "";

    /** What navigation needs from the TV. */
    public interface Tv {
        /** A fresh snapshot (refs stay stable within the epoch). */
        Snapshot look() throws ToolFailure;

        /** ACTION_FOCUS on the target's node; false if refused or unsupported. */
        boolean focusNode(Snapshot.Item target);

        /** Whether D-pad keys can be injected. */
        boolean keys();

        /** Sends these keys (UP/DOWN/LEFT/RIGHT, BACK) in order, as fast as the TV takes them. */
        void press(List<String> keys) throws ToolFailure;

        /** Waits until the screen is quiet for quietMs (at most maxMs). */
        void settle(long quietMs, long maxMs) throws InterruptedException;

        long now();
    }

    /** The outcome, with what it cost. */
    public static final class Result {
        public boolean ok;
        /** already, accessibility, predicted, stepped; or the rung that failed. */
        public String rung = "already";
        public int presses;
        public int looks;
        public long elapsedMs;
        /** Keys in order, e.g. "DOWN x2, RIGHT x3". */
        public String keys = "";
        /** The latest screen and the focused element on it (null if nothing has focus). */
        public Snapshot last;
        public Snapshot.Item focus;
        /** Failure kind: {@link #NO_KEYS}, dead-end, loop, lost-focus, target-gone, screen-changed, limit. */
        public String failure;
        /** Server-authored, refs only. */
        public String message;
        /** Something may have changed on the TV (a key or an accessibility focus was sent). */
        public boolean committed;
        /** Whether ACTION_FOCUS was tried and what it did: untried, refused, ignored, worked. */
        public String accessibility = "untried";
        /** BACK was pressed first to close the on-screen keyboard over a focused text field. */
        public boolean closedIme;
    }

    private final Tv tv;
    private final List<String> sent = new ArrayList<>();
    private Result res;
    private long started;

    public Navigator(Tv tv) {
        this.tv = tv;
    }

    /** Moves focus to target, found in start (the screen the ref came from). */
    public Result focus(Snapshot start, Snapshot.Item target) throws InterruptedException, ToolFailure {
        res = new Result();
        started = tv.now();
        res.last = start;
        res.focus = start.focused();
        Snapshot.Item t = target;
        if (start.imeVisible && tv.keys()) {
            // An open on-screen keyboard takes the D-pad and CENTER (it moves between its own keys), even after
            // ACTION_FOCUS moved input focus out of its text field (seen on the MiTV with Gboard): close it
            // first. BACK closes only the keyboard and leaves focus where it is.
            send("BACK");
            res.closedIme = true;
            tv.settle(IME_QUIET_MS, IME_MAX_MS);
            Snapshot s = look();
            if (s.epochId != start.epochId) return fail("stepped", "screen-changed", null);
            if (s.imeVisible) return fail("stepped", "keyboard", relocate(s, target, t));
            t = relocate(s, target, t);
            if (t == null) return fail("stepped", "target-gone", null);
            start = s;
        }
        Snapshot.Item first = t;
        if (onTarget(start, t)) return ok(res.closedIme ? "stepped" : "already");

        String skip = debugSkip;
        // Rung 1: accessibility focus.
        if ((t.has(UiNode.ACT_FOCUS) || t.focusable) && !skip.contains("accessibility")) {
            Result done = focusByNode(start, target, t);
            if (done != null) return done;
            Snapshot.Item here = relocate(res.last, target, t);
            if (here != null) t = here;
        }
        if (!tv.keys()) return fail("accessibility", NO_KEYS, t);

        Snapshot s = res.last;
        if (s.focused() == null) {
            // Wake focus on screens that start unfocused.
            send("DOWN");
            s = stepLook();
            if (s.epochId != start.epochId) return fail("stepped", "screen-changed", null);
            t = track(start, first, s, t);
            if (t == null) return fail("stepped", "target-gone", null);
            if (onTarget(s, t)) return ok("stepped");
        }

        // Rung 2: predict a row-first path, one batch per leg, verify each leg once.
        for (int leg = 0; leg < 2 && !skip.contains("predicted"); leg++) {
            List<String> path = predict(s, s.focused(), t);
            if (path == null || path.isEmpty() || res.presses + path.size() > MAX_PRESSES) break;
            String before = state(s.focused());
            sendAll(path);
            tv.settle(ARROW_QUIET_MS + 30, ARROW_MAX_MS + 120L * path.size());
            s = look();
            if (s.epochId != start.epochId) return fail("predicted", "screen-changed", null);
            Snapshot.Item tt = track(start, first, s, t);
            if (tt == null) return fail("predicted", "target-gone", null);
            t = tt;
            if (onTarget(s, t)) return ok("predicted");
            if (s.focused() == null) return fail("predicted", "lost-focus", t);
            // A leg that went nowhere hit a wall (or lost its keys): the stepped rung tries once more and
            // finds another way.
            if (state(s.focused()).equals(before)) break;
        }

        // Rung 3: step and observe.
        Set<String> stuck = new HashSet<>();
        Map<String, Integer> visits = new HashMap<>();
        while (res.presses < MAX_PRESSES) {
            Snapshot.Item f = s.focused();
            if (f == null) return fail("stepped", "lost-focus", t);
            String state = state(f);
            int v = visits.containsKey(state) ? visits.get(state) + 1 : 1;
            visits.put(state, v);
            if (v > 2) return fail("stepped", "loop", t);
            List<String> options = new ArrayList<>();
            for (String d : directions(f, t)) if (!stuck.contains(d)) options.add(d);
            if (options.isEmpty()) return fail("stepped", "dead-end", t);
            String dir = options.get(0);
            send(dir);
            s = stepLook();
            if (s.epochId != start.epochId) return fail("stepped", "screen-changed", null);
            Snapshot.Item after = s.focused();
            // Same bounds and label: stuck. Same bounds, new label: a fixed-focus carousel scrolled.
            if (after != null && state(after).equals(state)) stuck.add(dir);
            else stuck.clear();
            Snapshot.Item tt = track(start, first, s, t);
            if (tt == null) return fail("stepped", "target-gone", null);
            t = tt;
            if (onTarget(s, t)) return ok("stepped");
        }
        return fail("stepped", "limit", t);
    }

    // ------------------------------------------------------------------------------------- keys and looks

    /**
     * The target (first, on start) on a newer screen: the focused element if that certainly is it, even with
     * another label now, else the one to go on toward, by label from where it was last seen.
     */
    private static Snapshot.Item track(Snapshot start, Snapshot.Item first, Snapshot now, Snapshot.Item lastSeen) {
        Snapshot.Item same = SameElement.find(start, now, first);
        return same != null && same == now.focused() ? same : relocate(now, first, lastSeen);
    }

    /**
     * ACTION_FOCUS on the target; the result when that settles it, null to go on with keys. Focus can land
     * on a neighbor of the target instead (seen in Google TV's top bar). Keys go on from there; without them the
     * target is asked for once more, now that focus is near it.
     */
    private Result focusByNode(Snapshot start, Snapshot.Item target, Snapshot.Item t)
            throws InterruptedException, ToolFailure {
        Snapshot.Item before = start.focused();
        Snapshot.Item ask = t;
        for (boolean again = false; ; again = true) {
            if (!tv.focusNode(ask)) {
                if (!again) res.accessibility = "refused";
                return null;
            }
            res.committed = true;
            tv.settle(40, A11Y_VERIFY_MS);
            Snapshot s = look();
            if (s.epochId != start.epochId) return fail("accessibility", "screen-changed", null);
            ask = SameElement.find(start, s, t);
            Snapshot.Item here = ask != null ? ask : relocate(s, target, t);
            if (here != null && onTarget(s, here)) {
                res.accessibility = "worked";
                return ok("accessibility");
            }
            res.accessibility = "ignored";
            boolean moved = res.focus != null && (before == null || res.focus.ref != before.ref);
            if (again || ask == null || !moved || tv.keys()) return null;
        }
    }

    private void send(String key) throws ToolFailure {
        sendAll(Collections.singletonList(key));
    }

    private void sendAll(List<String> keys) throws ToolFailure {
        res.committed = true; // from here a key may have been sent, whatever happens
        tv.press(keys);
        res.presses += keys.size();
        sent.addAll(keys);
    }

    private Snapshot look() throws ToolFailure {
        Snapshot s = tv.look();
        res.looks++;
        res.last = s;
        res.focus = s.focused();
        return s;
    }

    private Snapshot stepLook() throws ToolFailure, InterruptedException {
        tv.settle(ARROW_QUIET_MS, ARROW_MAX_MS);
        return look();
    }

    private Result ok(String rung) {
        res.ok = true;
        res.rung = rung;
        return finish();
    }

    private Result finish() {
        res.elapsedMs = tv.now() - started;
        res.keys = runs(sent);
        return res;
    }

    /** "DOWN x2, RIGHT" */
    static String runs(List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); ) {
            int j = i;
            while (j < keys.size() && keys.get(j).equals(keys.get(i))) j++;
            if (sb.length() > 0) sb.append(", ");
            sb.append(keys.get(i));
            if (j - i > 1) sb.append(" x").append(j - i);
            i = j;
        }
        return sb.toString();
    }

    private Result fail(String rung, String kind, Snapshot.Item t) {
        res.ok = false;
        res.rung = rung;
        res.failure = kind;
        Snapshot.Item f = res.focus;
        String at = f == null ? "nothing has focus" : "focus is at [" + f.ref + "]";
        String target = t == null ? "the target" : "the target [" + t.ref + "]";
        String last = sent.isEmpty() ? "" : " after " + sent.get(sent.size() - 1);
        String pressed = res.presses + (res.presses == 1 ? " press" : " presses");
        boolean otherRow = f != null && t != null && (f.rowKey == null || !f.rowKey.equals(t.rowKey));
        String hint = otherRow ? " " + capital(target) + " is in another row: move to that row first (tv_focus on an "
                + "element in it, or tv_key " + vertical(f, t) + "), or use tv_key." : " Try another route or use tv_key.";
        switch (kind) {
            case NO_KEYS:
                res.message = "The app ignored accessibility focus and key injection is not available, so focus could "
                        + "not be moved to " + target + "; " + at + ".";
                break;
            case "dead-end":
                res.message = "Focus stopped at [" + f.ref + "] (dead end" + last + ", " + pressed + " in all) and "
                        + "cannot reach " + target + "." + hint;
                break;
            case "loop":
                res.message = "Focus went in circles around [" + f.ref + "] after " + pressed + " without reaching "
                        + target + "." + hint;
                break;
            case "keyboard":
                res.message = "The on-screen keyboard stayed open after BACK and takes the D-pad, so focus was not moved; "
                        + at + ". Call tv_snapshot and close the keyboard (its Done key, or BACK) before moving.";
                break;
            case "lost-focus":
                res.message = "Focus disappeared after " + pressed + " while moving to " + target + ". Call "
                        + "tv_snapshot to see the screen.";
                break;
            case "target-gone":
                res.message = "The target left the screen after " + pressed + " (the screen changed); " + at
                        + ". Use the latest snapshot.";
                break;
            case "screen-changed":
                res.message = "The screen changed (a new epoch) after " + pressed + " while moving focus; " + at
                        + ". Use the latest snapshot: old refs are invalid.";
                break;
            default:
                res.message = "Gave up after " + pressed + " without reaching " + target + "; " + at + "." + hint;
        }
        return finish();
    }

    private static String capital(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String vertical(Snapshot.Item f, Snapshot.Item t) {
        return t.centerY() < f.centerY() ? "UP" : "DOWN";
    }

    // ------------------------------------------------------------------------------------- geometry

    private static String state(Snapshot.Item f) {
        return f.bounds[0] + "," + f.bounds[1] + "," + f.bounds[2] + "," + f.bounds[3] + "|" + f.label;
    }

    /**
     * Input focus is on the target: the same element, or (fixed-focus carousels) the same label in the same row,
     * in the window keys go to. A node can report focus inside a window that does not have input focus (an
     * overlay the app drew over its player, say): CENTER would then land elsewhere, so that does not count.
     * Screens whose windows report no input focus at all are judged by the node alone.
     */
    static boolean onTarget(Snapshot s, Snapshot.Item t) {
        Snapshot.Item f = s.focused();
        if (f == null || t == null) return false;
        if (!f.windowFocused && anyWindowFocused(s)) return false;
        if (f.ref == t.ref) return true;
        if (t.label.isEmpty() || !t.label.equals(f.label)) return false;
        return f.rowKey == null ? t.rowKey == null : f.rowKey.equals(t.rowKey);
    }

    private static boolean anyWindowFocused(Snapshot s) {
        for (Snapshot.Item it : s.items.values()) if (it.windowFocused) return true;
        return false;
    }

    /**
     * The target on a newer screen: the same ref with the same label, else an element with the same label
     * (focusable first, same row first, nearest to where it was), else null.
     */
    static Snapshot.Item relocate(Snapshot s, Snapshot.Item original, Snapshot.Item lastSeen) {
        Snapshot.Item same = s.items.get(lastSeen.ref);
        if (same != null && same.label.equals(lastSeen.label)) return same;
        if (original.label.isEmpty()) return null;
        Snapshot.Item best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Snapshot.Item it : s.items.values()) {
            if (!it.label.equals(original.label)) continue;
            int score = (it.focusable ? 0 : 1_000_000)
                    + (lastSeen.rowKey != null && lastSeen.rowKey.equals(it.rowKey) ? 0 : 100_000)
                    + Math.abs(it.centerX() - lastSeen.centerX()) + Math.abs(it.centerY() - lastSeen.centerY());
            if (score < bestScore) {
                bestScore = score;
                best = it;
            }
        }
        return best;
    }

    /**
     * Candidate directions from focus toward the target, best first: along a shared row, else row first. A target
     * straight below or above (the two overlap horizontally) is reached only vertically, and one straight beside
     * only horizontally: from a wide search field, LEFT toward a suggestion below-left leaves the area (into a
     * side or top bar) instead of getting closer.
     */
    static List<String> directions(Snapshot.Item f, Snapshot.Item t) {
        int dx = t.centerX() - f.centerX();
        int dy = t.centerY() - f.centerY();
        String h = dx > 0 ? "RIGHT" : "LEFT";
        String v = dy > 0 ? "DOWN" : "UP";
        List<String> out = new ArrayList<>();
        boolean xOverlap = t.bounds[0] < f.bounds[2] && t.bounds[2] > f.bounds[0];
        boolean yOverlap = t.bounds[1] < f.bounds[3] && t.bounds[3] > f.bounds[1];
        if (f.rowKey != null && f.rowKey.equals(t.rowKey)) {
            if (f.rowOrientation == Orientation.HORIZONTAL) {
                out.add(h);
                return out;
            }
            if (f.rowOrientation == Orientation.VERTICAL) {
                out.add(v);
                return out;
            }
        }
        if (xOverlap && !yOverlap) {
            out.add(v);
            return out;
        }
        if (yOverlap && !xOverlap) {
            out.add(h);
            return out;
        }
        // Reach the target's row first: TV screens are rows of carousels under a tab bar, and moving sideways in
        // the wrong row scrolls a carousel or, on the tab bar, switches the whole page.
        if (Math.abs(dx) < 10) {
            out.add(v);
        } else if (Math.abs(dy) < 10) {
            out.add(h);
        } else if (Math.abs(dy) > 40) {
            out.add(v);
            out.add(h);
        } else {
            out.add(h);
            out.add(v);
        }
        return out;
    }

    /**
     * The next leg of a row-first path, or null when the layout is not predictable: along the row when focus is
     * already in the target's row, else the vertical moves to it (counting the row bands in between). Only rows
     * of horizontal carousels and vertical lists are predicted; loose elements in the way, grids and side-by-side
     * rows make the stepped rung take over.
     */
    static List<String> predict(Snapshot s, Snapshot.Item f, Snapshot.Item t) {
        if (f == null || f.rowKey == null || t.rowKey == null || !t.focusable) return null;
        if (f.rowKey.equals(t.rowKey)) {
            Snapshot.RowInfo row = row(s, f.rowKey);
            if (row == null || row.orientation == Orientation.GRID) return null;
            List<Integer> focusables = new ArrayList<>();
            for (int r : row.refs) {
                Snapshot.Item it = s.items.get(r);
                if (it != null && it.focusable) focusables.add(r);
            }
            int a = focusables.indexOf(f.ref);
            int b = focusables.indexOf(t.ref);
            if (a < 0 || b < 0 || a == b) return null;
            boolean horizontal = row.orientation == Orientation.HORIZONTAL;
            String key = horizontal ? (b > a ? "RIGHT" : "LEFT") : (b > a ? "DOWN" : "UP");
            return Collections.nCopies(Math.abs(b - a), key);
        }
        if (f.rowOrientation != Orientation.HORIZONTAL || t.rowOrientation != Orientation.HORIZONTAL) return null;
        // Row bands strictly between focus and target, top to bottom.
        int top = Math.min(f.centerY(), t.centerY());
        int bottom = Math.max(f.centerY(), t.centerY());
        List<int[]> bands = new ArrayList<>();
        for (Snapshot.Item it : s.items.values()) {
            if (!it.focusable || it.windowId != f.windowId) continue;
            if (it.rowKey == null) {
                if (it.centerY() > top && it.centerY() < bottom) return null; // a loose element in the way
                continue;
            }
            if (it.rowKey.equals(f.rowKey) || it.rowKey.equals(t.rowKey)) continue;
            if (it.centerY() <= top || it.centerY() >= bottom) continue;
            if (it.rowOrientation != Orientation.HORIZONTAL) return null;
            boolean merged = false;
            for (int[] band : bands) {
                if (it.centerY() >= band[0] && it.centerY() <= band[1]) {
                    merged = true;
                    break;
                }
            }
            if (!merged) bands.add(new int[] {it.bounds[1], it.bounds[3]});
        }
        // Side-by-side rows (same band as the focus or target row) are not predictable.
        for (Snapshot.Item it : s.items.values()) {
            if (it.rowKey == null || it.rowKey.equals(f.rowKey) || it.rowKey.equals(t.rowKey) || !it.focusable) continue;
            if (Math.abs(it.centerY() - f.centerY()) < 10 || Math.abs(it.centerY() - t.centerY()) < 10) return null;
        }
        String key = t.centerY() > f.centerY() ? "DOWN" : "UP";
        return Collections.nCopies(bands.size() + 1, key);
    }

    private static Snapshot.RowInfo row(Snapshot s, String key) {
        for (Snapshot.RowInfo r : s.rows) if (r.key.equals(key)) return r;
        return null;
    }
}
