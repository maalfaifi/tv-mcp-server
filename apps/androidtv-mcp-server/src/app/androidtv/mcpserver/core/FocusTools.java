package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.androidtv.mcpserver.core.adb.AdbException;

/**
 * tv_focus and tv_select: resolve the ref against the fresh screen, then (select) the safety floor, then move
 * focus with the {@link Navigator}, then (select) press. Classification runs before any side effect, so a
 * flagged tv_select does not move focus before it asks (protocol/README.md section 9.2).
 *
 * <p>Pressing is CENTER through the key injector by default: Leanback and Compose views often ignore
 * ACTION_CLICK (decision recorded in apps/androidtv-mcp-server/README.md). {@link #CLICK_PACKAGES} lists apps where an
 * accessibility click works better (none so far); elements that cannot take focus are clicked.
 */
public final class FocusTools {
    private FocusTools() {}

    /** Packages whose elements are pressed with ACTION_CLICK instead of CENTER (per-app quirk; empty so far). */
    static final Set<String> CLICK_PACKAGES = Collections.unmodifiableSet(new HashSet<String>());

    /** After the press: like tv_key CENTER, and accept another app taking over. */
    static final TvState.Settle SELECT_SETTLE = new TvState.Settle(300, 3000, null);

    static final String OPAQUE = "This app exposes no usable elements, so refs here are not meaningful targets. "
            + "Request a screenshot and use tv_key.";

    /** The navigator's view of the real TV: snapshots, ACTION_FOCUS, keys through the injector. */
    static Navigator.Tv nav(TvState tv) {
        return new Navigator.Tv() {
            @Override
            public Snapshot look() throws TvState.Failure {
                return tv.look();
            }

            @Override
            public boolean focusNode(Snapshot.Item t) {
                return tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS);
            }

            @Override
            public boolean keys() {
                return tv.keySender != null;
            }

            @Override
            public void press(List<String> keys) throws IOException {
                for (int i = 0; i < keys.size(); ) {
                    int j = i;
                    while (j < keys.size() && keys.get(j).equals(keys.get(i))) j++;
                    tv.keySender.send(KeyTool.KEYCODES.get(keys.get(i)), j - i, false);
                    i = j;
                }
            }

            @Override
            public void settle(long quietMs, long maxMs) throws InterruptedException {
                tv.settle(new TvState.Settle(quietMs, maxMs, null), tv.device.uptimeMs());
            }

            @Override
            public long now() {
                return tv.device.uptimeMs();
            }
        };
    }

    /** The element ref names on this screen, or the target-stale / target-not-found failure (section 6.1). */
    static Snapshot.Item resolve(TvState tv, Snapshot s, int ref, Long epoch) throws TvState.Failure {
        if (epoch != null && epoch != s.epochId) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.TARGET_STALE, "Element [" + ref + "] is from epoch "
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
            throw new TvState.Failure(ToolResult.error(ErrorCode.TARGET_STALE, "Element [" + ref + "] is no longer on "
                    + "screen (the screen changed). Nothing was done. Use refs from the latest snapshot."));
        }
        throw new TvState.Failure(ToolResult.error(ErrorCode.TARGET_NOT_FOUND, "There is no element [" + ref + "] on "
                + "this screen (epoch " + s.epochId + "). Nothing was done. Use a ref from the latest snapshot."));
    }

    static boolean opaque(Snapshot s) {
        return "opaque".equals(s.tree) || "none".equals(s.tree);
    }

    /** What the navigator did, for change.action (server-authored, refs only). */
    static String describe(Navigator.Result r, int ref) {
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

    /** Runs the navigator inside an action; failures become focus-failed (observed when keys were sent). */
    static Navigator.Result navigate(TvState tv, TvState.Run run, Snapshot.Item target) throws Exception {
        Navigator.Result r;
        try {
            r = new Navigator(nav(tv)).focus(run.before, target);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (AdbException e) {
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL,
                    "Sending arrow keys failed" + (e.started ? " midway; focus may have moved." : ".")
                            + " Call tv_snapshot before anything else.", false, e.started), e.started);
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed while moving "
                    + "focus; focus may have moved. Call tv_snapshot before anything else.", false, true), true);
        }
        tv.lastNavigation = r;
        if (r.ok) return r;
        if ("no-keys".equals(r.failure)) {
            // The app ignored accessibility focus and there are no keys: what the user can fix is local ADB.
            throw new TvState.Failure(TvState.localAdbMissing(tv.adbStatus()));
        }
        run.action = "Moved focus toward [" + target.ref + "]" + (r.keys.isEmpty() ? "" : " with " + r.keys);
        ToolResult err = ToolResult.error(ErrorCode.FOCUS_FAILED, r.message, false, r.committed);
        Map<String, Object> details = Json.obj("epoch", r.last.epochId,
                "focus", r.focus == null ? null : r.focus.focusRef(r.last.rowIndexOf(r.focus)), "presses", r.presses);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) err.structured.get("error");
        error.put("details", details);
        throw new TvState.Failure(err, r.committed);
    }

    // ------------------------------------------------------------------------------------- tv_focus

    public static final class Focus implements Tool {
        private final TvState tv;

        public Focus(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            final int ref;
            final Long epoch;
            final boolean screenshot;
            try {
                Args a = new Args("focus", arguments, "ref", "epoch", "screenshot");
                ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
                if (ref == 0) throw a.bad("ref is required");
                int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
                epoch = e == 0 ? null : (long) e;
                screenshot = a.bool("screenshot", false);
            } catch (TvState.Failure f) {
                return f.result;
            }
            final Snapshot.Item[] target = new Snapshot.Item[1];
            return tv.action(new TvState.Run("Focus [" + ref + "]"), run -> {
                if (opaque(run.before)) return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, OPAQUE);
                try {
                    target[0] = resolve(tv, run.before, ref, epoch);
                } catch (TvState.Failure f) {
                    return f.result;
                }
                Snapshot.Item t = target[0];
                if (!t.focusable && !t.has(UiNode.ACT_FOCUS)) {
                    return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] cannot take focus. Use "
                            + "tv_select to press it, or focus a nearby element.");
                }
                return null;
            }, run -> {
                Navigator.Result r = navigate(tv, run, target[0]);
                run.action = describe(r, ref);
                return true;
            }, new TvState.Settle(0, 0, null), screenshot, null, null);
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
            final int ref;
            final Long epoch;
            final boolean confirmed;
            final boolean screenshot;
            try {
                Args a = new Args("select", arguments, "ref", "epoch", "confirmed", "screenshot");
                ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
                int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
                epoch = e == 0 ? null : (long) e;
                confirmed = a.bool("confirmed", false);
                screenshot = a.bool("screenshot", false);
                if (epoch != null && ref == 0) throw a.bad("epoch goes with ref");
            } catch (TvState.Failure f) {
                return f.result;
            }
            final Snapshot.Item[] target = new Snapshot.Item[1];
            final String[] via = {"center"};
            TvState.Check check = run -> {
                Snapshot s = run.before;
                if (ref != 0) {
                    if (opaque(s)) return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, OPAQUE);
                    try {
                        target[0] = resolve(tv, s, ref, epoch);
                    } catch (TvState.Failure f) {
                        return f.result;
                    }
                    if (!target[0].enabled) {
                        return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] is disabled and "
                                + "cannot be pressed now.");
                    }
                    if (!target[0].focusable && !target[0].has(UiNode.ACT_FOCUS) && !target[0].clickable
                            && !target[0].has(UiNode.ACT_CLICK)) {
                        return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] cannot be focused "
                                + "or clicked by itself (e.g. a switch drawn inside a row). Press the element that "
                                + "contains it instead.");
                    }
                } else {
                    target[0] = s.focused(); // null in opaque apps or with nothing focused: not classified
                }
                Snapshot.Item t = target[0];
                if (t == null) return null;
                String retry = ref != 0
                        ? "call tv_select again with ref " + ref + ", epoch " + s.epochId + " and confirmed: true"
                        : "call tv_select again without ref and with confirmed: true while [" + t.ref + "] has focus";
                return tv.confirmations.gate("select", ref != 0 ? "ref " + ref : "focus", s, t, confirmed,
                        "Select [" + t.ref + "]", retry, tv.device.uptimeMs());
            };
            return tv.action(new TvState.Run(ref != 0 ? "Select [" + ref + "]" : "Pressed CENTER"), check, run -> {
                Snapshot.Item t = target[0];
                String focusPart = null;
                boolean click;
                if (t != null && ref != 0) {
                    boolean canFocus = t.focusable || t.has(UiNode.ACT_FOCUS);
                    click = CLICK_PACKAGES.contains(t.windowPackage) || !canFocus || tv.keySender == null;
                    if (canFocus && !click) {
                        Navigator.Result r = navigate(tv, run, t);
                        focusPart = describe(r, ref);
                    }
                } else {
                    click = t != null && tv.keySender == null;
                }
                if (click) {
                    if (t == null || !(t.clickable || t.has(UiNode.ACT_CLICK))) {
                        throw new TvState.Failure(TvState.localAdbMissing(tv.adbStatus()));
                    }
                    via[0] = "click";
                    if (!tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_CLICK)) {
                        throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The app refused the "
                                + "click on [" + t.ref + "]; nothing was pressed. Try tv_focus then tv_key CENTER.",
                                false, focusPart != null), focusPart != null);
                    }
                    run.action = "Clicked [" + t.ref + "]";
                    return true;
                }
                if (t != null && ref != 0) verifyFocus(tv, run, t, focusPart);
                pressCenter(tv, run, focusPart != null);
                run.action = focusPart == null ? (t == null ? "Pressed CENTER" : "Pressed CENTER on [" + t.ref + "]")
                        : focusPart + ", then pressed CENTER";
                Snapshot.Item open = t == null ? null : launcherMenuOpen(tv, t);
                if (open != null) {
                    pressCenter(tv, run, true);
                    run.action += ", then CENTER on the card menu's first item [" + open.ref + "] (launcher quirk)";
                }
                return true;
            }, SELECT_SETTLE, screenshot, null, sc -> sc.put("via", via[0]));
        }
    }

    /**
     * Reads the screen once more right before CENTER: input focus must still be on the target, in the window keys
     * go to. Players hide their control overlay a few seconds after the last key, and accessibility focus does
     * not count as one: CENTER would then land on the video (play/pause) instead. Fails without pressing.
     */
    static void verifyFocus(TvState tv, TvState.Run run, Snapshot.Item t, String focusPart) throws TvState.Failure {
        Snapshot now = tv.look();
        Snapshot.Item tt = Navigator.relocate(now, t, t);
        if (tt != null && Navigator.onTarget(now, tt)) return;
        boolean moved = focusPart != null && !focusPart.startsWith("Focus was already");
        Snapshot.Item f = now.focused();
        run.action = (focusPart == null ? "Select [" + t.ref + "]" : focusPart) + ", CENTER not pressed";
        String at = f == null ? "nothing has input focus" : "input focus is on [" + f.ref + "]"
                + (f.windowFocused ? "" : " in a window that does not get keys");
        ToolResult err = ToolResult.error(ErrorCode.FOCUS_FAILED, "Input focus was not on [" + t.ref + "] right before "
                + "the press (" + at + (tt == null ? "; the target left the screen" : "") + "), so CENTER was not "
                + "pressed. A player's control overlay may have hidden. For overlays, use tv_key with keys, e.g. a key "
                + "that shows the overlay, the moves, then CENTER, in one call.", false, moved);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) err.structured.get("error");
        error.put("details", Json.obj("epoch", now.epochId, "focus", f == null ? null : f.focusRef(now.rowIndexOf(f)),
                "presses", tv.lastNavigation == null ? 0 : tv.lastNavigation.presses));
        throw new TvState.Failure(err, moved);
    }

    /** Labels of the launcher card menu's "Open" item (English and Arabic UIs). */
    static final Set<String> OPEN_LABELS = Collections.unmodifiableSet(new HashSet<>(java.util.Arrays.asList("open", "فتح")));

    /**
     * Android TV Home quirk, seen on the MiTV with the TV MCP Server accessibility service on: a short press on a
     * card (CENTER, ENTER or ACTION_CLICK alike) opens the card's context menu (Open, Move, Remove from
     * favorites) with Open focused, instead of opening the app. When a press on a launcher card produced
     * exactly that (a new launcher popup window whose focused element is the first item of its menu and is
     * labeled Open), returns that item so the caller presses it: it does what the user asked for. Else null.
     */
    static Snapshot.Item launcherMenuOpen(TvState tv, Snapshot.Item card) throws Exception {
        String launcher = tv.device.launcherPackage();
        if (!"card".equals(card.role) || launcher == null || !launcher.equals(card.windowPackage)) return null;
        tv.settle(new TvState.Settle(250, 1500, null), tv.device.uptimeMs());
        Snapshot s = tv.look();
        Snapshot.Item f = s.focused();
        if (f == null || f.windowId == card.windowId || !launcher.equals(f.windowPackage) || f.rowKey == null) return null;
        if (!OPEN_LABELS.contains(f.label.trim().toLowerCase(java.util.Locale.ROOT))) return null;
        for (Snapshot.RowInfo r : s.rows) {
            if (r.key.equals(f.rowKey)) return !r.refs.isEmpty() && r.refs.get(0) == f.ref ? f : null;
        }
        return null;
    }

    /** CENTER through the injector, mapping link failures like tv_key. */
    static void pressCenter(TvState tv, TvState.Run run, boolean moved) throws Exception {
        try {
            tv.keySender.send(KeyTool.KEYCODES.get("CENTER"), 1, false);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status), moved);
        } catch (AdbException e) {
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL,
                    e.started ? "Sending CENTER failed midway; it may have been pressed. Call tv_snapshot before "
                            + "anything else." : "CENTER could not be sent. Nothing was pressed. Call tv_info to check "
                            + "local_adb.", false, e.started || moved), e.started || moved);
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed while sending "
                    + "CENTER; it may have been pressed. Call tv_snapshot before anything else.", false, true), true);
        }
    }
}
