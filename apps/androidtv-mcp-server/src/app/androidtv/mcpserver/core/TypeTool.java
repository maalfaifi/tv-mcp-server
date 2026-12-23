package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * tv_type: Unicode text (Arabic included) into a text field, without the on-screen keyboard. The ladder:
 * <ol>
 * <li>{@code set_text}: accessibility ACTION_SET_TEXT on the field, when it advertises it (append = its current
 * value plus the text). Kept when the field's value changed (to what was asked, or to the app's own reformatting
 * of it).</li>
 * <li>{@code ime}: the platform's {@link Keyboard} commits the text into the field (replace selects everything
 * first), for fields that refuse set_text.</li>
 * </ol>
 * There is no {@code input text} rung: the contract's {@code field.method} has no value for it, and it cannot
 * type Unicode anyway. Password and PIN fields are refused before anything happens (policy-blocked). submit is
 * a commit action: the safety floor classifies the field first; then the field's own editor action through the
 * keyboard (after set_text too, when there is one), else its accessibility enter action, else the ENTER key. Typed
 * text is never logged, never put in change.action, never part of a command.
 */
public final class TypeTool implements Tool {
    static final long ATTACH_WAIT_MS = 2500;
    static final long POLL_MS = 50;
    static final int KEYCODE_ENTER = 66;

    /**
     * Debug only (set through DumpReceiver's type_skip extra, guarded by android.permission.DUMP):
     * "set_text" skips that rung, to verify the IME rung on fields that accept set_text; "ime_submit" and
     * "node_submit" skip those ways to submit after set_text.
     */
    public static volatile String debugSkip = "";

    private final TvState tv;

    public TypeTool(TvState tv) {
        this.tv = tv;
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
        Args a = new Args("type", arguments, "text", "ref", "epoch", "mode", "submit", "confirmed", "screenshot");
        if (!(arguments.get("text") instanceof String)) throw a.bad("text is required (a string, up to 500 characters)");
        String text = (String) arguments.get("text");
        if (text.codePointCount(0, text.length()) > InfoTool.TYPE_TEXT_MAX_CHARS) {
            throw a.bad("text must be at most " + InfoTool.TYPE_TEXT_MAX_CHARS + " characters");
        }
        int ref = a.integer("ref", 0, 1, RefRegistry.MAX_REF);
        int e = a.integer("epoch", 0, 1, Integer.MAX_VALUE);
        Long epoch = e == 0 ? null : (long) e;
        boolean append = "append".equals(a.oneOf("mode", "replace", Arrays.asList("replace", "append"), false));
        boolean submit = a.bool("submit", false);
        boolean confirmed = a.bool("confirmed", false);
        boolean screenshot = a.bool("screenshot", false);
        if (epoch != null && ref == 0) throw a.bad("epoch goes with ref");
        if (append && text.isEmpty()) throw a.bad("append needs text");
        return new Typing(tv, text, ref, epoch, append, submit, confirmed).screenshot(screenshot).run();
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

    private static final class Typing extends Action {
        private final Keyboard kb;
        private final Keys keys;
        private final String text;
        /** 0: the focused field. */
        private final int ref;
        private final Long epoch;
        private final boolean append;
        private final boolean submit;
        private final boolean confirmed;
        /** What was asked, for the description. */
        private final String asked;
        /** Set by the check, with the package that holds it. */
        private Snapshot.Item field;
        private String pkg;
        /** The rung that worked, and the field's value after it. */
        private String method;
        private String typed;

        Typing(TvState tv, String text, int ref, Long epoch, boolean append, boolean submit, boolean confirmed) {
            super(tv, asked(text, append) + " text field", submit ? new Settle(300, 3000, null)
                    : new Settle(150, 1000, null));
            kb = tv.platform.keyboard();
            keys = tv.platform.keys();
            this.text = text;
            this.ref = ref;
            this.epoch = epoch;
            this.append = append;
            this.submit = submit;
            this.confirmed = confirmed;
            asked = asked(text, append);
        }

        private static String asked(String text, boolean append) {
            return text.isEmpty() ? "Cleared"
                    : (append ? "Appended " : "Typed ") + text.codePointCount(0, text.length()) + " characters into";
        }

        @Override
        void check() throws ToolFailure {
            Snapshot.Item t = find();
            ToolFailure.throwIf(SafetyFloor.typingBlocked(t)); // before anything else, whatever confirmed says
            if (!t.enabled) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + t.ref + "] is disabled."));
            }
            field = t;
            pkg = t.windowPackage != null ? t.windowPackage : before.packageName;
            if (ladder(t, kb.available()).isEmpty()) {
                throw new ToolFailure(tv.platform.unsupported("Typing into [" + t.ref + "]", "it does not accept text from "
                        + "accessibility, and " + tv.platform.why(Platform.Gap.KEYBOARD), false));
            }
            if (!submit) return;
            String retry = "call tv_type again with the same text, ref " + t.ref + ", epoch " + before.epochId
                    + ", submit: true and confirmed: true";
            // The approval covers this text only: a confirmed retry with other text is asked about again.
            String slot = "ref " + t.ref + " " + (append ? "append " : "replace ") + Confirmations.digest(text);
            ToolFailure.throwIf(tv.confirmations.gate("type", slot, before, t, confirmed, "Type into [" + t.ref
                    + "] and submit", retry, tv.device.uptimeMs(), SafetyFloor.classifySubmit(before, t)));
        }

        private Snapshot.Item find() throws ToolFailure {
            Snapshot.Item t = ref != 0 ? FocusTools.resolve(tv, before, ref, epoch) : before.focused();
            if (t != null && t.editable) return t;
            throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, ref != 0
                    ? "Element [" + ref + "] is not a text field. Pass the ref of a text_field element from the latest snapshot."
                    : "No text field has focus. Pass the ref of a text_field element from the latest snapshot (and its "
                            + "epoch)."));
        }

        @Override
        void act() throws Exception {
            String want = expected(field, text, append);
            boolean imeAvailable = kb.available();
            boolean sent = false;
            for (String rung : ladder(field, imeAvailable)) {
                if (rung.equals("set_text")) {
                    if (imeAvailable && debugSkip.contains("set_text")) continue;
                    if (!tv.device.setText(field.windowId, field.nodeId, want)) continue;
                    sent = true;
                    tv.screen.settle(new Settle(150, 1000, null));
                    String now = valueOf(tv.look(true), field);
                    if (now == null || !now.equals(want) && now.equals(field.value)) continue;
                    typed = now;
                    if (submit) submitAfterSetText();
                } else {
                    String now = viaIme();
                    typed = now == null ? want : now;
                }
                method = rung;
                break;
            }
            if (method == null) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + field.ref + "] did "
                        + "not take the text" + (sent ? "; it may hold part of it. Call tv_snapshot to check." : ". "
                        + "Nothing was typed.") + " Try selecting it first with tv_select, or use a deep link.",
                        false, sent), sent);
            }
            description = asked + " [" + field.ref + "] (" + method + ")" + (submit ? ", then submitted" : "");
        }

        @Override
        void addTo(Map<String, Object> structured) {
            @SuppressWarnings("unchecked")
            Map<String, Object> change = (Map<String, Object>) structured.get("change");
            boolean gone = Boolean.TRUE.equals(change.get("epoch_changed"))
                    || ((List<?>) change.get("removed_refs")).contains(field.ref);
            String v = field.sensitive ? UiNode.mask(typed) : typed;
            structured.put("field", Json.obj("ref", gone ? null : (Object) field.ref, "value", Text.clip(v, 500),
                    "method", method));
        }

        /**
         * Submits a field that took the text through set_text: its own editor action (search, go...) as the on-screen
         * keyboard's action key does, else its accessibility enter action, else the ENTER key. Search overlays such as the
         * launcher's (com.google.android.katniss) handle the editor action, while an ENTER key can be taken by the user's
         * keyboard or close the overlay.
         */
        private void submitAfterSetText() throws Exception {
            if (kb.available() && !debugSkip.contains("ime_submit")) {
                focusForSubmit();
                boolean submitted = with(this::imeSubmitSteps, done -> done ? " and submitted"
                        : ", but not submitted");
                if (submitted) return;
                // The keyboard never attached to the field, nothing was sent.
            }
            Snapshot.Item now = focusForSubmit();
            if (now.has(UiNode.ACT_IME_ENTER) && !debugSkip.contains("node_submit")
                    && tv.device.nodeAction(field.windowId, field.nodeId, UiNode.ACT_IME_ENTER)) return;
            try {
                keys.send(KEYCODE_ENTER, 1, false);
            } catch (Refusal e) {
                throw new ToolFailure(tv.platform.unsupported("Submitting the typed text", "the field has no enter "
                        + "action, and there is no ENTER key; use the on-screen keyboard's search key, or select a "
                        + "suggestion", true), true);
            } catch (IOException e) {
                throw new ToolFailure(ToolResult.error(ErrorCode.INTERNAL, "The text was typed, but sending ENTER "
                        + "failed; it may have been pressed. Call tv_snapshot before anything else.", false, true), true);
            }
        }

        /** What to do with the keyboard while it is active. */
        private interface Steps<R> {
            R run() throws Exception;
        }

        /**
         * Runs steps, then gives the user's keyboard back whatever happened. When that fails, the error says so along with
         * what was done ("The text was typed" + said).
         */
        private <R> R with(Steps<R> steps, Function<R, String> said) throws Exception {
            R done;
            try {
                done = steps.run();
            } catch (ToolFailure f) {
                if (!kb.restore()) throw notRestored(f);
                throw f;
            } catch (Exception | Error e) {
                kb.restore();
                throw e;
            }
            if (!kb.restore()) {
                throw new ToolFailure(ToolResult.error(ErrorCode.INTERNAL, "The text was typed" + said.apply(done) + "."
                        + RESTORE_FAILED, false, true), true);
            }
            return done;
        }

        /** Activate, attach, check the editor is the target's, editor action. False: not attached, nothing sent. */
        private boolean imeSubmitSteps() throws Exception {
            try {
                kb.activate();
            } catch (IOException e) {
                return false;
            }
            if (!await(0)) return false;
            TextInput.Editor ed = kb.editor();
            if (ed == null || ed.refusal(pkg) != null || !hasFocus(tv.look(true), field)) return false;
            submitByKeyboard();
            return true;
        }

        private void submitByKeyboard() throws ToolFailure {
            if (kb.submit(pkg)) return;
            throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but the "
                    + "field closed its input before it could be submitted. Call tv_snapshot.", false, true), true);
        }

        /**
         * Gives the field input focus (and checks it took) before submitting: never submit something else. Returns the
         * field as it is now.
         */
        private Snapshot.Item focusForSubmit() throws Exception {
            Snapshot s = tv.look(true);
            if (!hasFocus(s, field)) {
                tv.device.nodeAction(field.windowId, field.nodeId, UiNode.ACT_FOCUS);
                tv.screen.settle(new Settle(100, 600, null));
                s = tv.look(true);
                if (!hasFocus(s, field)) {
                    // The enter key goes to whatever has focus: never press it on something else.
                    throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but [" + field.ref
                            + "] did not take focus, so it was not submitted (nothing was pressed). Call tv_snapshot, "
                            + "then select the field and press CENTER or use the on-screen keyboard's search key.",
                            false, true), true);
                }
            }
            return s.focused();
        }

        /** The IME rung. Returns the field's value read afterwards, or null if it could not be read. */
        private String viaIme() throws Exception {
            // Focus that has to move first: input started before that is another field's.
            long since = field.focused ? 0 : tv.device.uptimeMs();
            if (!field.focused && !tv.device.nodeAction(field.windowId, field.nodeId, UiNode.ACT_FOCUS)) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + field.ref + "] did "
                        + "not take focus. Nothing was typed. Select it with tv_select first, or use a deep link.",
                        false, false));
            }
            return with(() -> imeSteps(since), done -> submit ? " and submitted" : "");
        }

        static final String RESTORE_FAILED = " But the TV's own keyboard could not be switched back from the server "
                + "keyboard: tell the user, and call tv_info, which switches it back when it can.";

        /** f with the restore failure added to its message. */
        private static ToolFailure notRestored(ToolFailure f) {
            return new ToolFailure(f.result.withMessage(f.result.message() + RESTORE_FAILED), f.observe);
        }

        /** Activate, attach (to input started at or after since), check the editor, commit, (submit). */
        private String imeSteps(long since) throws Exception {
            try {
                kb.activate();
            } catch (IOException e) {
                throw tv.platform.failure(e, "switching to the server keyboard", false);
            }
            if (!await(since)) {
                // A field that is focused but not yet an input target starts input when clicked.
                tv.device.nodeAction(field.windowId, field.nodeId, UiNode.ACT_CLICK);
                if (!await(since)) {
                    throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + field.ref
                            + "] did not accept keyboard input. Nothing was typed. Select it with tv_select first, "
                            + "or use a deep link.", false, false));
                }
            }
            refuseEditor(kb.editor());
            refuseOtherField();
            if (!kb.commit(text, append, pkg)) {
                throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Text field [" + field.ref
                        + "] closed its input before the text arrived. Nothing was typed. Call tv_snapshot.",
                        false, false));
            }
            tv.screen.settle(new Settle(150, 1000, null));
            Snapshot now = tv.look(true);
            if (submit) {
                refuseRiskyFocus(now);
                submitByKeyboard();
            }
            return valueOf(now, field);
        }

        /**
         * The safety floor once more, right before the keyboard submits: fails if focus left the field for something it
         * flags, which nobody was asked about.
         */
        private void refuseRiskyFocus(Snapshot now) throws ToolFailure {
            Snapshot.Item f = now.focused();
            if (f == null || hasFocus(now, field)) return;
            SafetyFloor.Flag flag = SafetyFloor.classifySubmit(now, f);
            if (flag == null) return;
            throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "The text was typed, but focus moved to ["
                    + f.ref + "], which " + SafetyFloor.describe(flag.category) + ", so it was not submitted (nothing was "
                    + "pressed). Call tv_snapshot before anything else.", false, true), true);
        }

        /**
         * Fails (nothing typed) unless the editor the IME attached to is the target's kind of field: never a
         * password or PIN editor (the tree can miss what EditorInfo says), never another app's editor.
         */
        private void refuseEditor(TextInput.Editor ed) throws ToolFailure {
            String why = ed == null ? "package" : ed.refusal(pkg);
            if (why == null) return;
            if (why.equals("password")) {
                throw new ToolFailure(ToolResult.error(ErrorCode.POLICY_BLOCKED, "The keyboard landed on a password "
                        + "or PIN field. Nothing was typed. tv-mcp-server never types into password or PIN fields. Ask the user "
                        + "to enter it with the remote."));
            }
            throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Keyboard input went to another field "
                    + "than [" + field.ref + "]. Nothing was typed. Call tv_snapshot, select the field with tv_select, and "
                    + "retry.", false, false));
        }

        /**
         * Fails (nothing typed) unless the field with input focus, the one the keyboard attached to, is the target
         * node itself: focus can move to another ordinary field of the same app (an app moving it on open, a
         * click that landed elsewhere), which the editor checks cannot tell apart.
         */
        private void refuseOtherField() throws Exception {
            if (hasFocus(tv.look(), field)) return;
            throw new ToolFailure(ToolResult.error(ErrorCode.NOT_ACTIONABLE, "Keyboard input went to another field "
                    + "than [" + field.ref + "] (focus moved). Nothing was typed. Call tv_snapshot, select the field with "
                    + "tv_select, and retry.", false, false));
        }

        private boolean await(long since) throws InterruptedException {
            long deadline = tv.device.uptimeMs() + ATTACH_WAIT_MS;
            while (true) {
                if (kb.attached(since)) return true;
                if (tv.device.uptimeMs() >= deadline) return false;
                tv.device.sleep(POLL_MS);
            }
        }
    }
}
