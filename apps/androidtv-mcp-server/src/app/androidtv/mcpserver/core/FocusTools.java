package app.androidtv.mcpserver.core;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * tv_focus and tv_select: resolve the ref against the fresh screen, then (select) the safety floor, then move
 * focus with the {@link Navigator}, then (select) press. Classification runs before any side effect, so a
 * flagged tv_select does not move focus before it asks (protocol/README.md section 9.2).
 *
 * <p>Keys go through {@link Keys}, resolved once per call. Pressing is CENTER by default: Leanback and Compose views often ignore
 * ACTION_CLICK (see docs/reference/server-internals.md). {@link #CLICK_PACKAGES} lists apps where an
 * accessibility click works better (none so far). Without a real CENTER, elements are focused, then clicked; those that
 * cannot take focus are only clicked.
 */
public final class FocusTools {
    private FocusTools() {}

    /** Packages whose elements are pressed with ACTION_CLICK instead of CENTER (per-app quirk; empty so far). */
    static final Set<String> CLICK_PACKAGES = Collections.unmodifiableSet(new HashSet<String>());

    /** The element ref names on this screen, or the target-stale / target-not-found failure (section 6.1). */
    static Snapshot.Item resolve(TvState tv, Snapshot s, int ref, Long epoch) throws ToolFailure {
        if (epoch != null && epoch != s.epochId) {
            throw new ToolFailure(ToolResult.error(ErrorCode.TARGET_STALE, "Element [" + ref + "] is from epoch "
                    + epoch + ", but the screen changed (now epoch " + s.epochId + "). Nothing was done. Use refs from "
                    + "the latest snapshot."));
        }
        Snapshot.Item it = s.items.get(ref);
        if (it != null) return it;
        boolean issued;
        synchronized (tv.registry) {
            issued = tv.registry.issued(ref) && tv.registry.epochId() == s.epochId;
        }
        if (issued) {
            throw new ToolFailure(ToolResult.error(ErrorCode.TARGET_STALE, "Element [" + ref + "] is no longer on "
                    + "screen (the screen changed). Nothing was done. Use refs from the latest snapshot."));
        }
        throw new ToolFailure(ToolResult.error(ErrorCode.TARGET_NOT_FOUND, "There is no element [" + ref + "] on "
                + "this screen (epoch " + s.epochId + "). Nothing was done. Use a ref from the latest snapshot."));
    }

    /** The navigator's view of the real TV: snapshots, ACTION_FOCUS, keys. */
    private static Navigator.Tv nav(TvState tv, Keys keys) {
        return new Navigator.Tv() {
            /** Keys of this navigation went through. */
            private boolean pressed;

            @Override
            public Snapshot look() throws ToolFailure {
                return tv.look(pressed);
            }

            @Override
            public boolean focusNode(Snapshot.Item t) {
                return tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS);
            }

            @Override
            public boolean keys() {
                return keys.dpad();
            }

            @Override
            public void press(List<String> names) throws ToolFailure {
                for (int i = 0; i < names.size(); ) {
                    int j = i;
                    while (j < names.size() && names.get(j).equals(names.get(i))) j++;
                    KeyTool.send(tv, keys, names.get(i), j - i, false, "moving focus with arrow keys", pressed);
                    pressed = true;
                    i = j;
                }
            }

            @Override
            public void settle(long quietMs, long maxMs) throws InterruptedException {
                tv.screen.settle(new Settle(quietMs, maxMs, null));
            }

            @Override
            public long now() {
                return tv.device.uptimeMs();
            }
        };
    }

    /** What the navigator did, for change.action (server-authored, refs only). */
    private static String describe(Navigator.Result r, int ref) {
        String d = describeRung(r, ref);
        return r.closedIme ? d + ", after BACK closed the on-screen keyboard" : d;
    }

    private static String describeRung(Navigator.Result r, int ref) {
        switch (r.rung) {
            case "already": return "Focus was already on [" + ref + "]";
            case "accessibility": return "Focused [" + ref + "] (accessibility focus)";
            case "predicted": return "Focused [" + ref + "] with " + r.keys + " (predicted path)";
            default: return "Focused [" + ref + "] with " + r.keys + " (step by step)";
        }
    }

    /** An action on one element, with focus moved to it first. */
    private abstract static class OnElement extends Action {
        /** 0: whatever has focus. */
        final int ref;
        private final Long epoch;
        final Keys keys;
        /** Set by the check; null when it is not known what has focus. */
        Snapshot.Item target;

        OnElement(TvState tv, String description, Settle settle, int ref, Long epoch) {
            super(tv, description, settle);
            this.ref = ref;
            this.epoch = epoch;
            keys = tv.platform.keys();
        }

        /** The element ref names; refused on an opaque screen. */
        final Snapshot.Item resolve() throws ToolFailure {
            if (!before.tree.readable()) {
                throw new ToolFailure(ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "This app exposes no usable elements, "
                        + "so refs here are not meaningful targets: "
                        + Sight.of(tv.platform).advice(tv.registry.capture()) + "."));
            }
            return FocusTools.resolve(tv, before, ref, epoch);
        }

        /** Moves focus to the target; failures become focus-failed (observed when keys were sent). */
        final Navigator.Result navigate() throws Exception {
            Navigator.Result r = tryNavigate();
            if (!r.ok) throw notFocused(r);
            return r;
        }

        /** {@link #navigate}, with a failure left to the caller. */
        final Navigator.Result tryNavigate() throws Exception {
            description = "Tried to move focus to [" + target.ref + "]"; // until the outcome is known
            return new Navigator(nav(tv, keys)).focus(before, target);
        }

        final ToolFailure notFocused(Navigator.Result r) {
            if (Navigator.NO_KEYS.equals(r.failure)) {
                // Accessibility focus did not get there and no D-pad can go on: the platform says what would help.
                return new ToolFailure(tv.platform.unsupported("Moving focus to [" + target.ref + "]", "the app did not "
                        + "put accessibility focus there, and there are no real arrow keys", r.committed), r.committed);
            }
            description = "Moved focus toward [" + target.ref + "]" + (r.keys.isEmpty() ? "" : " with " + r.keys);
            Map<String, Object> details = Json.obj("epoch", r.last.epochId,
                    "focus", r.focus == null ? null : r.focus.focusRef(r.last.rowIndexOf(r.focus)), "presses", r.presses);
            return new ToolFailure(ToolResult.error(ErrorCode.FOCUS_FAILED, r.message, false, r.committed)
                    .withDetails(details), r.committed);
        }
    }

    // ------------------------------------------------------------------------------------- tv_focus

    public static final class Focus implements Tool {
        private final TvState tv;

        public Focus(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            Args a = new Args("focus", arguments, "ref", "epoch", "screenshot");
            int ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
            if (ref == 0) throw a.bad("ref is required");
            int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
            boolean screenshot = a.bool("screenshot", false);
            return new Focusing(tv, ref, e == 0 ? null : (long) e).screenshot(screenshot).run();
        }
    }

    private static final class Focusing extends OnElement {
        Focusing(TvState tv, int ref, Long epoch) {
            super(tv, "Focus [" + ref + "]", new Settle(0, 0, null), ref, epoch);
        }

        @Override
        void check() throws ToolFailure {
            target = resolve();
            if (!target.focusable && !target.has(UiNode.ACT_FOCUS)) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] cannot take focus. "
                        + "Use tv_select to press it, or focus a nearby element."));
            }
        }

        @Override
        void act() throws Exception {
            description = describe(navigate(), ref);
        }
    }

    // ------------------------------------------------------------------------------------- tv_select

    public static final class Select implements Tool {
        private final TvState tv;

        public Select(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            Args a = new Args("select", arguments, "ref", "epoch", "confirmed", "screenshot");
            int ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
            int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
            boolean confirmed = a.bool("confirmed", false);
            boolean screenshot = a.bool("screenshot", false);
            if (e != 0 && ref == 0) throw a.bad("epoch goes with ref");
            return new Selecting(tv, ref, e == 0 ? null : (long) e, confirmed).screenshot(screenshot).run();
        }
    }

    private static final class Selecting extends OnElement {
        /** Between moving focus and an accessibility click: the app may still be loading what focus asked for. */
        private static final Settle FOCUS_SETTLE = new Settle(300, 1500, null);
        /** After the press: like tv_key CENTER, and accept another app taking over. */
        private static final Settle SELECT_SETTLE = new Settle(300, 3000, null);
        /** Labels of the launcher card menu's "Open" item (English and Arabic UIs). */
        static final Set<String> OPEN_LABELS = Collections.unmodifiableSet(new HashSet<>(java.util.Arrays.asList("open", "فتح")));

        private final boolean confirmed;
        private String via = "center";

        Selecting(TvState tv, int ref, Long epoch, boolean confirmed) {
            super(tv, ref != 0 ? "Select [" + ref + "]" : "Pressed CENTER", SELECT_SETTLE, ref, epoch);
            this.confirmed = confirmed;
        }

        @Override
        void check() throws ToolFailure {
            // Without a ref nothing looks again before the press (act() does for a ref), and focus may have moved while
            // before's playback was read.
            Snapshot now = ref != 0 ? before : tv.look(false);
            target = ref != 0 ? pressable() : now.focused(); // null in opaque apps or with nothing focused: not classified
            Snapshot.Item t = target;
            if (t == null) return;
            String retry = ref != 0
                    ? retryRef(ref, before.epochId)
                    : "call tv_select again without ref and with confirmed: true while [" + t.ref + "] has focus";
            ToolFailure.throwIf(tv.confirmations.gate("select", ref != 0 ? "ref " + ref : "focus", now, t, confirmed,
                    "Select [" + t.ref + "]", retry, tv.device.uptimeMs()));
        }

        private Snapshot.Item pressable() throws ToolFailure {
            Snapshot.Item t = resolve();
            if (!t.enabled) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] is disabled and "
                        + "cannot be pressed now."));
            }
            if (!t.focusable && !t.has(UiNode.ACT_FOCUS) && !t.clickable && !t.has(UiNode.ACT_CLICK)) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] cannot be focused "
                        + "or clicked by itself (e.g. a switch drawn inside a row). Press the element that "
                        + "contains it instead."));
            }
            return t;
        }

        @Override
        void act() throws Exception {
            Snapshot.Item t = target;
            boolean canFocus = ref != 0 && (t.focusable || t.has(UiNode.ACT_FOCUS));
            boolean click = t != null && (!keys.dpad()
                    || ref != 0 && (!canFocus || CLICK_PACKAGES.contains(t.windowPackage)));
            if (click) {
                via = "click";
                click(t, canFocus);
                return;
            }
            // Here a ref can always take focus: the others are clicked.
            if (ref == 0) {
                description = "Tried to press CENTER";
                pressCenter(false);
                description = t == null ? "Pressed CENTER" : "Pressed CENTER on [" + t.ref + "]";
            } else {
                Navigator.Result r = navigate();
                verifyFocus(t, r);
                String focusPart = describe(r, ref);
                description = focusPart + ", then tried to press CENTER";
                pressCenter(r.committed);
                description = focusPart + ", then pressed CENTER";
            }
            Snapshot.Item open = t == null ? null : launcherMenuOpen(t);
            if (open != null) {
                pressCenter(true);
                description += ", then CENTER on the card menu's first item [" + open.ref + "] (launcher quirk)";
            }
        }

        @Override
        void addTo(Map<String, Object> structured) {
            structured.put("via", via);
        }

        /**
         * Presses t with ACTION_CLICK, after moving focus to it and letting the screen settle: TCL's Settings accepts a
         * click on an unfocused row, or on one whose page is still loading, and does nothing. An app that ignores
         * accessibility focus is clicked all the same, as a click goes to its element wherever focus is.
         */
        private void click(Snapshot.Item t, boolean focusFirst) throws Exception {
            if (!t.clickable && !t.has(UiNode.ACT_CLICK)) {
                throw new ToolFailure(tv.platform.unsupported("Pressing [" + t.ref + "]",
                        "it takes no accessibility click, and there is no real CENTER key", false));
            }
            Snapshot.Item now = t;
            String focusPart = "";
            boolean moved = false;
            if (focusFirst) {
                Navigator.Result r = tryNavigate();
                if (!r.ok && !Navigator.NO_KEYS.equals(r.failure)) throw notFocused(r);
                moved = r.committed;
                if (moved) {
                    tv.screen.settle(FOCUS_SETTLE);
                    Snapshot s = tv.look(true);
                    now = SameElement.find(before, s, t);
                    if (now == null) {
                        throw new ToolFailure(ToolResult.error(ErrorCode.TARGET_STALE, "Focus moved, and then it was not "
                                + "certain which element is [" + t.ref + "]. Nothing was pressed. Call tv_snapshot and use its "
                                + "refs.", false, true), true);
                    }
                    checkAgain(t, s, now, true);
                }
                focusPart = r.ok ? describe(r, t.ref) + ", then " : "The app ignored accessibility focus; ";
            }
            if (!tv.device.nodeAction(now.windowId, now.nodeId, UiNode.ACT_CLICK)) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The app refused the click on ["
                        + t.ref + "]; nothing was pressed. Try tv_focus then tv_key CENTER.", false, moved), moved);
            }
            description = (focusPart.isEmpty() ? "Clicked" : focusPart + "clicked") + " [" + t.ref + "]"
                    + (now.ref == t.ref ? "" : ", now [" + now.ref + "]");
        }

        /**
         * The safety floor right before the press, on now, which is t on the newer screen s. If its text changed or the
         * floor finds something new there, the user is asked about what it says now.
         */
        private void checkAgain(Snapshot.Item t, Snapshot s, Snapshot.Item now, boolean moved) throws ToolFailure {
            SafetyFloor.Flag was = SafetyFloor.classify(before, t);
            SafetyFloor.Flag is = SafetyFloor.classify(s, now);
            boolean checked = is == null
                    || was != null && was.category.equals(is.category) && now.label.equals(t.label);
            if (checked) return;
            ToolResult ask = tv.confirmations.gate("select", "ref " + now.ref, s, now, false, "Select [" + now.ref + "]",
                    retryRef(now.ref, s.epochId), tv.device.uptimeMs(), is);
            throw new ToolFailure(moved ? Confirmations.afterFocus(ask) : ask, moved);
        }

        /** How to repeat a tv_select that asked for a confirmation. */
        private static String retryRef(int ref, long epoch) {
            return "call tv_select again with ref " + ref + ", epoch " + epoch + " and confirmed: true";
        }

        /**
         * Reads the screen once more right before CENTER: input focus must be on what certainly is the target, in the
         * window keys go to, and the safety floor must still agree. Players hide their control overlay a few seconds
         * after the last key, and accessibility focus does not count as one: CENTER would then land on the video
         * (play/pause) instead. Fails without pressing.
         */
        private void verifyFocus(Snapshot.Item t, Navigator.Result r) throws ToolFailure {
            Snapshot now = tv.look(r.committed);
            Snapshot.Item tt = SameElement.find(before, now, t);
            if (tt != null && Navigator.onTarget(now, tt)) {
                checkAgain(t, now, tt, r.committed);
                return;
            }
            Snapshot.Item f = now.focused();
            description = describe(r, t.ref) + ", CENTER not pressed";
            String at = f == null ? "nothing has input focus" : "input focus is on [" + f.ref + "]"
                    + (f.windowFocused ? "" : " in a window that does not get keys");
            ToolResult err = ToolResult.error(ErrorCode.FOCUS_FAILED, "Input focus was not on [" + t.ref + "] right before "
                    + "the press (" + at + (tt == null ? "; which element is the target now is not certain" : "")
                    + "), so CENTER was not pressed. A player's control overlay may have hidden. For overlays, use tv_key with keys, e.g. a key "
                    + "that shows the overlay, the moves, then CENTER, in one call.", false, r.committed);
            err.withDetails(Json.obj("epoch", now.epochId, "focus", f == null ? null : f.focusRef(now.rowIndexOf(f)),
                    "presses", r.presses));
            throw new ToolFailure(err, r.committed);
        }

        /**
         * Android TV Home quirk, seen on the MiTV with the AskRemote accessibility service on: a short press on a
         * card (CENTER, ENTER or ACTION_CLICK alike) opens the card's context menu (Open, Move, Remove from
         * favorites) with Open focused, instead of opening the app. When a press on a launcher card produced
         * exactly that (a new launcher popup window whose focused element is the first item of its menu and is
         * labeled Open), returns that item so the caller presses it: it does what the user asked for. Else null.
         */
        private Snapshot.Item launcherMenuOpen(Snapshot.Item card) throws Exception {
            String launcher = tv.device.launcherPackage();
            if (!"card".equals(card.role) || launcher == null || !launcher.equals(card.windowPackage)) return null;
            tv.screen.settle(new Settle(250, 1500, null));
            Snapshot s = tv.look(true);
            Snapshot.Item f = s.focused();
            if (f == null || f.windowId == card.windowId || !launcher.equals(f.windowPackage) || f.rowKey == null) return null;
            if (!OPEN_LABELS.contains(f.label.trim().toLowerCase(java.util.Locale.ROOT))) return null;
            for (Snapshot.RowInfo r : s.rows) {
                if (r.key.equals(f.rowKey)) return !r.refs.isEmpty() && r.refs.get(0) == f.ref ? f : null;
            }
            return null;
        }

        /** CENTER, mapping path failures like tv_key; moved: focus was moved before. */
        private void pressCenter(boolean moved) throws ToolFailure {
            KeyTool.send(tv, keys, "CENTER", 1, false, "CENTER", moved);
        }
    }
}
