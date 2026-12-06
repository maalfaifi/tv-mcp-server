package app.tvpilot.daemon.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * tv_type: Unicode text (Arabic included) into a text field, without the on-screen keyboard. The ladder:
 * <ol>
 * <li>{@code set_text}: accessibility ACTION_SET_TEXT on the field, when it advertises it (append = its current
 * value plus the text). Kept when the field's value changed (to what was asked, or to the app's own reformatting
 * of it).</li>
 * <li>{@code ime}: the TVPilot IME commits the text into the field (replace selects everything first), for
 * fields that refuse set_text. It is the active input method only for this call ({@link ImeSwitch}).</li>
 * </ol>
 * There is no {@code input text} rung: the contract's {@code field.method} has no value for it, and it cannot
 * type Unicode anyway. Password and PIN fields are refused before anything happens (policy-blocked). submit is
 * a commit action: the safety floor classifies the field first; then the field's editor action through the
 * TVPilot IME (after set_text too, when the local ADB link is up), else ENTER. Typed text is never logged, never put in change.action, never sent over ADB.
 */
public final class TypeTool implements Tool {
    static final long ATTACH_WAIT_MS = 2500;
    static final long POLL_MS = 50;
    static final int KEYCODE_ENTER = 66;

    /**
     * Debug only (set over adb through DumpReceiver's type_skip extra, guarded by android.permission.DUMP):
     * "set_text" skips that rung, to verify the IME rung on fields that accept set_text.
     */
    public static volatile String debugSkip = "";

    private final TvState tv;
    /** Over the local ADB link; null in builds without an IME or a link. */
    private final ImeSwitch ime;

    public TypeTool(TvState tv, ImeSwitch ime) {
        this.tv = tv;
        this.ime = ime;
    }

    /** Which rung the ladder takes first for a field, given what it advertises (pure; tested). */
    static List<String> ladder(Snapshot.Item field, boolean imeAvailable) {
        if (field.has(UiNode.ACT_SET_TEXT)) return imeAvailable ? Arrays.asList("set_text", "ime") : Arrays.asList("set_text");
        return imeAvailable ? Arrays.asList("ime") : Arrays.<String>asList();
    }

    /** The value the field should hold after typing. */
    static String expected(Snapshot.Item field, String text, boolean append) {
        String cur = field.value == null ? "" : field.value;
        return append ? cur + text : text;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        final String text;
        final int ref;
        final Long epoch;
        final boolean append;
        final boolean submit;
        final boolean confirmed;
        final boolean screenshot;
        try {
            Args a = new Args("tv_type", arguments, "text", "ref", "epoch", "mode", "submit", "confirmed", "screenshot");
            Object t = arguments.get("text");
            if (!(t instanceof String)) throw a.bad("text is required (a string, up to 500 characters)");
            text = (String) t;
            if (text.codePointCount(0, text.length()) > InfoTool.TYPE_TEXT_MAX_CHARS) {
                throw a.bad("text must be at most " + InfoTool.TYPE_TEXT_MAX_CHARS + " characters");
            }
            ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
            int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
            epoch = e == 0 ? null : (long) e;
            append = "append".equals(a.oneOf("mode", "replace", Arrays.asList("replace", "append"), false));
            submit = a.bool("submit", false);
            confirmed = a.bool("confirmed", false);
            screenshot = a.bool("screenshot", false);
            if (epoch != null && ref == 0) throw a.bad("epoch goes with ref");
            if (append && text.isEmpty()) throw a.bad("append needs text");
        } catch (TvState.Failure f) {
            return f.result;
        }
        final Snapshot.Item[] field = new Snapshot.Item[1];
        final String[] method = {null};
        final String[] typed = {""};
        TvState.Check check = run -> {
            Snapshot s = run.before;
            Snapshot.Item t;
            if (ref != 0) {
                try {
                    t = FocusTools.resolve(tv, s, ref, epoch);
                } catch (TvState.Failure f) {
                    return f.result;
                }
                if (!t.editable) {
                    return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Element [" + ref + "] is not a text field. "
                            + "Pass the ref of a text_field element from the latest snapshot.");
                }
            } else {
                t = s.focused();
                if (t == null || !t.editable) {
                    return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "No text field has focus. Pass the ref of a "
                            + "text_field element from the latest snapshot (and its epoch).");
                }
            }
            ToolResult blocked = SafetyFloor.typingBlocked(t);
            if (blocked != null) return blocked; // before anything else, whatever confirmed says
            if (!t.enabled) {
                return ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref + "] is disabled.");
            }
            field[0] = t;
            List<String> rungs = ladder(t, ime != null);
            if (rungs.isEmpty()) {
                return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "Text field [" + t.ref + "] does not accept "
                        + "text from accessibility, and this daemon build has no keyboard to type with. Use the "
                        + "on-screen keyboard with tv_key, or a deep link.");
            }
            if (rungs.equals(Arrays.asList("ime")) && !tv.adb.status().connected()) {
                return TvState.localAdbMissing(tv.adbStatus()); // the keyboard is switched over the local link
            }
            if (!submit) return null;
            String retry = "call tv_type again with the same text, ref " + t.ref + ", epoch " + s.epochId
                    + ", submit: true and confirmed: true";
            // The approval covers this text only: a confirmed retry with other text is asked about again.
            String slot = "ref " + t.ref + " " + (append ? "append " : "replace ") + Confirmations.digest(text);
            return tv.confirmations.gate("tv_type", slot, s, t, confirmed, "Type into [" + t.ref
                    + "] and submit", retry, tv.device.uptimeMs(), SafetyFloor.classifySubmit(s, t));
        };
        int chars = text.codePointCount(0, text.length());
        String desc = (text.isEmpty() ? "Cleared" : (append ? "Appended " : "Typed ") + chars + " characters into");
        TvState.Run run0 = new TvState.Run(desc + " text field");
        TvState.Settle settle = submit ? new TvState.Settle(300, 3000, null) : new TvState.Settle(150, 1000, null);
        return tv.action(run0, check, run -> {
            Snapshot.Item t = field[0];
            String want = expected(t, text, append);
            boolean imeAvailable = ime != null && tv.adb != null && tv.adb.status().connected();
            boolean sent = false;
            for (String rung : ladder(t, imeAvailable)) {
                if (rung.equals("set_text") && imeAvailable && debugSkip.contains("set_text")) continue;
                if (rung.equals("set_text")) {
                    if (!tv.device.setText(t.windowId, t.nodeId, want)) continue;
                    sent = true;
                    tv.settle(new TvState.Settle(150, 1000, null), tv.device.uptimeMs());
                    String now = valueOf(tv.look(), t);
                    if (now != null && (now.equals(want) || !now.equals(t.value))) {
                        method[0] = "set_text";
                        typed[0] = now;
                        if (submit) submitAfterSetText(t, t.windowPackage != null ? t.windowPackage
                                : run.before.packageName);
                        break;
                    }
                } else {
                    String pkg = t.windowPackage != null ? t.windowPackage : run.before.packageName;
                    String now = viaIme(t, pkg, text, append, submit);
                    method[0] = "ime";
                    typed[0] = now == null ? want : now;
                    sent = true;
                    break;
                }
            }
            if (method[0] == null) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref + "] did "
                        + "not take the text" + (sent ? "; it may hold part of it. Call tv_snapshot to check." : ". "
                        + "Nothing was typed.") + " Try selecting it first with tv_select, or use a deep link.",
                        false, sent), sent);
            }
            run.action = desc + " [" + t.ref + "] (" + method[0] + ")" + (submit ? ", then submitted" : "");
            return true;
        }, settle, screenshot, null, sc -> {
            Snapshot.Item t = field[0];
            @SuppressWarnings("unchecked")
            Map<String, Object> change = (Map<String, Object>) sc.get("change");
            boolean gone = Boolean.TRUE.equals(change.get("epoch_changed"))
                    || ((List<?>) change.get("removed_refs")).contains(t.ref);
            String v = t.sensitive ? UiNode.mask(typed[0]) : typed[0];
            sc.put("field", Json.obj("ref", gone ? null : (Object) t.ref, "value", InfoTool.clip(v, 500),
                    "method", method[0]));
        });
    }

    /** The field's value in s (same ref in the same epoch, else the same node), or null if it is gone. */
    static String valueOf(Snapshot s, Snapshot.Item t) {
        Snapshot.Item it = s.items.get(t.ref);
        if (it != null && it.editable && t.nodeId.equals(it.nodeId)) return it.value;
        for (Snapshot.Item i : s.items.values()) {
            if (i.editable && i.windowId == t.windowId && t.nodeId.equals(i.nodeId)) return i.value;
        }
        return null;
    }

    /** True when the focused element of s is the field t (same node in the same window). */
    static boolean hasFocus(Snapshot s, Snapshot.Item t) {
        Snapshot.Item f = s.focused();
        return f != null && f.windowId == t.windowId && t.nodeId.equals(f.nodeId);
    }

    /**
     * Submits a field that took the text through set_text: the field's own editor action (search, go...)
     * through the TVPilot IME, as the on-screen keyboard's action key does, else ENTER. Search overlays such as
     * the launcher's (com.google.android.katniss) handle the editor action, while an injected ENTER can be taken
     * by the user's keyboard or close the overlay. Debug: type_skip "ime_submit" forces ENTER.
     */
    private void submitAfterSetText(Snapshot.Item t, String pkg) throws Exception {
        boolean imeAvailable = ime != null && tv.adb != null && tv.adb.status().connected();
        if (imeAvailable && !debugSkip.contains("ime_submit")) {
            focusForSubmit(t);
            if (submitViaIme(t, pkg)) return;
            // The keyboard never attached to the field, nothing was sent: fall back to ENTER.
        }
        enter(t);
    }

    /**
     * The editor action through the TVPilot IME (always switched back). False, with nothing sent, when the IME
     * did not attach to the target field.
     */
    private boolean submitViaIme(Snapshot.Item t, String pkg) throws Exception {
        boolean submitted;
        boolean restored;
        tv.device.imeArm(true);
        try {
            try {
                submitted = imeSubmitSteps(t, pkg);
            } catch (TvState.Failure f) {
                if (!ime.restore()) throw notRestored(f);
                throw f;
            } catch (Exception | Error e) {
                ime.restore();
                throw e;
            }
            restored = ime.restore();
        } finally {
            tv.device.imeArm(false);
        }
        if (!restored) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The text was typed" + (submitted
                    ? " and submitted" : ", but not submitted") + "." + RESTORE_FAILED, false, true), true);
        }
        return submitted;
    }

    /** Activate, attach, check the editor is the target's, editor action. False: not attached, nothing sent. */
    private boolean imeSubmitSteps(Snapshot.Item t, String pkg) throws Exception {
        long since = tv.device.uptimeMs();
        try {
            ime.activate();
        } catch (IOException e) {
            return false;
        }
        if (!await(since)) return false;
        Device.ImeEditor ed = tv.device.imeEditor();
        if (ed == null || ed.refusal(pkg) != null || !hasFocus(tv.look(), t)) return false;
        if (!tv.device.imeSubmit(pkg)) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but the "
                    + "field closed its input before it could be submitted. Call tv_snapshot.", false, true), true);
        }
        return true;
    }

    /** ENTER on the field (focused first, and checked): submits single-line fields through their editor action. */
    private void enter(Snapshot.Item t) throws Exception {
        if (tv.keySender == null) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.PERMISSION_MISSING, "The text was typed, but submitting "
                    + "needs the daemon's local ADB link, which is not connected. Call tv_info.", false, true), true);
        }
        focusForSubmit(t);
        try {
            tv.keySender.send(KEYCODE_ENTER, 1, false);
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The text was typed, but sending ENTER "
                    + "failed; it may have been pressed. Call tv_snapshot before anything else.", false, true), true);
        }
    }

    /** Gives the field input focus (and checks it took) before submitting: never submit something else. */
    private void focusForSubmit(Snapshot.Item t) throws Exception {
        if (!hasFocus(tv.look(), t)) {
            tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS);
            tv.settle(new TvState.Settle(100, 600, null), tv.device.uptimeMs());
            if (!hasFocus(tv.look(), t)) {
                // ENTER goes to whatever has focus: never press it on something else.
                throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but [" + t.ref
                        + "] did not take focus, so it was not submitted (nothing was pressed). Call tv_snapshot, "
                        + "then select the field and press CENTER or use the on-screen keyboard's search key.",
                        false, true), true);
            }
        }
    }

    /**
     * The IME rung: switch to the TVPilot IME, attach it to the field, commit, (submit), and always switch back.
     * Returns the field's value read afterwards, or null if it could not be read.
     */
    private String viaIme(Snapshot.Item t, String pkg, String text, boolean append, boolean submit) throws Exception {
        if (!t.focused && !tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS)) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref + "] did "
                    + "not take focus. Nothing was typed. Select it with tv_select first, or use a deep link.",
                    false, false));
        }
        String now;
        boolean restored;
        tv.device.imeArm(true); // ours on purpose: the IME must not switch itself away now
        try {
            try {
                now = imeSteps(t, pkg, text, append, submit);
            } catch (TvState.Failure f) {
                if (!ime.restore()) throw notRestored(f);
                throw f;
            } catch (Exception | Error e) {
                ime.restore(); // the user's keyboard comes back, whatever happened
                throw e;
            }
            restored = ime.restore();
        } finally {
            tv.device.imeArm(false); // if ours is still the default, it switches itself away at the next field
        }
        if (!restored) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The text was typed" + (submit
                    ? " and submitted" : "") + "." + RESTORE_FAILED, false, true), true);
        }
        return now;
    }

    static final String RESTORE_FAILED = " But the TV's own keyboard could not be switched back from the TVPilot "
            + "keyboard: tell the user, and call tv_info, which switches it back when it can.";

    /** f with the restore failure added to its message. */
    @SuppressWarnings("unchecked")
    private static TvState.Failure notRestored(TvState.Failure f) {
        Map<String, Object> e = (Map<String, Object>) f.result.structured.get("error");
        String message = e.get("message") + RESTORE_FAILED;
        e.put("message", message);
        return new TvState.Failure(f.result.withText(message), f.observe);
    }

    /** Activate, attach, check the editor, commit, (submit): viaIme switches back afterwards. */
    private String imeSteps(Snapshot.Item t, String pkg, String text, boolean append, boolean submit)
            throws Exception {
        long since = tv.device.uptimeMs();
        try {
            ime.activate();
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The daemon could not switch to its "
                    + "keyboard. Nothing was typed. Call tv_info, then retry.", false, false));
        }
        if (!await(since)) {
            // A field that is focused but not yet an input target starts input when clicked.
            tv.device.nodeAction(t.windowId, t.nodeId, UiNode.ACT_CLICK);
            if (!await(since)) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref
                        + "] did not accept keyboard input. Nothing was typed. Select it with tv_select first, "
                        + "or use a deep link.", false, false));
            }
        }
        refuseEditor(t, pkg);
        refuseOtherField(t);
        if (!tv.device.imeCommit(text, append, pkg)) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref
                    + "] closed its input before the text arrived. Nothing was typed. Call tv_snapshot.",
                    false, false));
        }
        tv.settle(new TvState.Settle(150, 1000, null), tv.device.uptimeMs());
        String now = valueOf(tv.look(), t);
        if (submit && !tv.device.imeSubmit(pkg)) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but the "
                    + "field closed its input before it could be submitted. Call tv_snapshot.", false, true), true);
        }
        return now;
    }

    /**
     * Fails (nothing typed) unless the editor the IME attached to is the target's kind of field: never a
     * password or PIN editor (the tree can miss what EditorInfo says), never another app's editor.
     */
    private void refuseEditor(Snapshot.Item t, String pkg) throws TvState.Failure {
        Device.ImeEditor ed = tv.device.imeEditor();
        String why = ed == null ? "package" : ed.refusal(pkg);
        if (why == null) return;
        if (why.equals("password")) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.POLICY_BLOCKED, "The keyboard landed on a password "
                    + "or PIN field. Nothing was typed. TVPilot never types into password or PIN fields. Ask the user "
                    + "to enter it with the remote."));
        }
        throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Keyboard input went to another field "
                + "than [" + t.ref + "]. Nothing was typed. Call tv_snapshot, select the field with tv_select, and "
                + "retry.", false, false));
    }

    /**
     * Fails (nothing typed) unless the field with input focus, the one the keyboard attached to, is the target
     * node itself: focus can move to another ordinary field of the same app (an app moving it on open, a
     * click that landed elsewhere), which the editor checks cannot tell apart.
     */
    private void refuseOtherField(Snapshot.Item t) throws Exception {
        if (hasFocus(tv.look(), t)) return;
        throw new TvState.Failure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Keyboard input went to another field "
                + "than [" + t.ref + "] (focus moved). Nothing was typed. Call tv_snapshot, select the field with "
                + "tv_select, and retry.", false, false));
    }

    private boolean await(long since) throws InterruptedException {
        long deadline = tv.device.uptimeMs() + ATTACH_WAIT_MS;
        while (true) {
            if (tv.device.imeAttached(since)) return true;
            if (tv.device.uptimeMs() >= deadline) return false;
            tv.device.sleep(POLL_MS);
        }
    }
}
