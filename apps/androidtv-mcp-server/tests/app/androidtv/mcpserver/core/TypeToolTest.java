package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LegacyPlatform;

/** tv_type's ladder (set_text, then the server IME), masking, Arabic, submit and the IME switch-back. */
public class TypeToolTest {
    static final String ARABIC = "موسيقى هادئة";
    private final FieldTv tv = new FieldTv();
    private final McpServer server;

    public TypeToolTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private Map<String, Object> type(String args) {
        return call("type", args);
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private static Map<String, Object> field(Map<String, Object> r) {
        T.check(!r.containsKey("isError"), "success: " + r);
        return map(sc(r).get("field"));
    }

    private static String code(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return (String) map(sc(r).get("error")).get("code");
    }

    /** Ref of the element whose resource id is id, from a fresh snapshot. */
    private int ref(String id) {
        for (Object o : (List<?>) map(sc(call("snapshot", "{}")).get("snapshot")).get("elements")) {
            Map<String, Object> e = map(o);
            if (id.equals(e.get("resource_id"))) return ((Number) e.get("ref")).intValue();
        }
        throw new AssertionError("no " + id);
    }

    public void testSetTextFirst() {
        int q = ref("q");
        Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + q + ",\"epoch\":1}");
        T.eq(Json.obj("ref", q, "value", "lofi", "method", "set_text"), field(r));
        String action = (String) map(sc(r).get("change")).get("action");
        T.eq("Typed 4 characters into [" + q + "] (set_text)", action);
        T.contains((String) map(((List<?>) r.get("content")).get(0)).get("text"), "\nField [" + q + "] = \"lofi\"\n");
        T.eq("lofi", tv.values.get("q"));
        T.eq(LATIN_ONLY, tv.adb.ran); // the keyboard was never switched
    }

    static final List<String> LATIN_ONLY = Arrays.asList();

    public void testArabicRoundTripsExactly() throws Exception {
        int q = ref("q");
        Map<String, Object> r = type("{\"text\":\"" + ARABIC + "\",\"ref\":" + q + "}");
        T.eq(ARABIC, field(r).get("value"));
        T.eq(ARABIC, tv.values.get("q"));
        // Through the wire and back, code point for code point.
        Map<String, Object> back = map(Json.parse(Json.write(sc(r)).getBytes(StandardCharsets.UTF_8)));
        T.eq(ARABIC, map(back.get("field")).get("value"));
        T.eq(12, ARABIC.codePointCount(0, ARABIC.length()));
        T.eq("Typed 12 characters into [" + q + "] (set_text)", map(sc(r).get("change")).get("action"));
    }

    public void testAppendReadsTheCurrentValue() {
        tv.values.put("q", "lofi");
        int q = ref("q");
        T.eq("lofi beats", field(type("{\"text\":\" beats\",\"ref\":" + q + ",\"mode\":\"append\"}")).get("value"));
        T.eq(Arrays.asList("lofi beats"), tv.typedLog);
    }

    public void testAccessibilityTurnedOffRightAfterTypingSaysTheTextWentThrough() {
        for (String field : new String[] {"q", "name"}) { // set_text, the server keyboard
            tv.accessibility = true;
            tv.accessibilityOffAfterText = false;
            int ref = ref(field);
            tv.accessibilityOffAfterText = true;
            Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + ref + "}");
            T.eq("permission-missing", code(r));
            T.eq(true, map(sc(r).get("error")).get("committed"));
            T.eq("lofi", tv.values.get(field));
        }
    }

    public void testEmptyReplaceClears() {
        tv.values.put("q", "old");
        int q = ref("q");
        Map<String, Object> r = type("{\"text\":\"\",\"ref\":" + q + "}");
        T.eq("", field(r).get("value"));
        T.eq("Cleared [" + q + "] (set_text)", map(sc(r).get("change")).get("action"));
    }

    public void testFieldThatIgnoresSetTextGetsTheImeAndTheKeyboardComesBack() {
        tv.ignoreSetText = true;
        int q = ref("q");
        Map<String, Object> r = type("{\"text\":\"" + ARABIC + "\",\"ref\":" + q + "}");
        T.eq("ime", field(r).get("method"));
        T.eq(ARABIC, field(r).get("value"));
        T.eq(Arrays.asList(
                "exec:settings get secure default_input_method",
                "exec:settings get secure enabled_input_methods",
                "exec:ime enable '" + FieldTv.OURS + "'",
                "exec:ime set '" + FieldTv.OURS + "'",
                "exec:settings get secure default_input_method",
                "exec:ime set '" + FieldTv.LATIN + "'",
                "exec:settings get secure default_input_method"), tv.adb.ran);
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.contains(tv.enabledImes, FieldTv.OURS);
    }

    public void testFieldWithoutSetTextUsesTheImeDirectly() {
        int name = ref("name");
        Map<String, Object> r = type("{\"text\":\" Smith\",\"ref\":" + name + ",\"mode\":\"append\"}");
        T.eq(Json.obj("ref", name, "value", "Old Smith", "method", "ime"), field(r));
        T.check(!tv.actions.contains("set_text name"), "never tried set_text on a field without it");
        T.check(tv.actions.contains("focus name"), "focused the field first");
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq("Appended 6 characters into [" + name + "] (ime)", map(sc(r).get("change")).get("action"));
    }

    public void testTheAccessibilityPathTypesWithSetTextOnly() {
        try {
            LegacyPlatform.override(LegacyPlatform.ACCESSIBILITY);
            tv.adb.ran.clear();
            Map<String, Object> r = type("{\"text\":\"x\",\"ref\":" + ref("name") + "}");
            T.eq("permission-missing", code(r));
            T.eq("local_adb", map(map(sc(r).get("error")).get("details")).get("permission"));
            T.eq("set_text", field(type("{\"text\":\"lofi\",\"ref\":" + ref("q") + "}")).get("method"));
            T.eq(0, tv.adb.ran.size()); // the keyboard is never switched
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
    }

    public void testImeRefusedStillRestoresTheKeyboard() {
        tv.imeRefuses = true;
        Map<String, Object> r = type("{\"text\":\"x\",\"ref\":" + ref("name") + "}");
        T.eq("not-actionable", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq("Old", tv.values.get("name"));
        T.eq(Arrays.asList(true, false), tv.armLog); // disarmed on failures too
    }

    public void testTheImeIsArmedOnlyWhileTyping() {
        T.eq("ime", field(type("{\"text\":\"Ann\",\"ref\":" + ref("name") + "}")).get("method"));
        T.eq(Arrays.asList(true, false), tv.armLog);
        // set_text never arms it.
        T.eq("set_text", field(type("{\"text\":\"x\",\"ref\":" + ref("q") + "}")).get("method"));
        T.eq(Arrays.asList(true, false), tv.armLog);
        // A failed switch back leaves it disarmed: it switches itself away at the next field.
        tv.restoreBroken = true;
        T.eq("internal", code(type("{\"text\":\"Bo\",\"ref\":" + ref("name") + "}")));
        T.eq(false, tv.armed);
    }

    public void testAFailedSwitchBackIsReported() {
        tv.restoreBroken = true;
        Map<String, Object> r = type("{\"text\":\"Ann\",\"ref\":" + ref("name") + "}");
        T.eq("internal", code(r));
        Map<String, Object> e = map(sc(r).get("error"));
        T.eq(true, e.get("committed"));
        T.contains((String) e.get("message"), "The text was typed. But the TV's own keyboard could not be switched back");
        T.check(sc(r).containsKey("change"), "with what happened");
        T.eq("Ann", tv.values.get("name"));
        // A failure that also could not switch back says both.
        tv.imeRefuses = true;
        Map<String, Object> r2 = type("{\"text\":\"x\",\"ref\":" + ref("name") + "}");
        T.eq("not-actionable", code(r2));
        T.contains((String) map(sc(r2).get("error")).get("message"), "Nothing was typed");
        T.contains((String) map(sc(r2).get("error")).get("message"), "could not be switched back");
    }

    public void testPasswordIsPolicyBlockedAndNothingHappens() {
        int pw = ref("pw");
        Map<String, Object> r = type("{\"text\":\"secret1\",\"ref\":" + pw + ",\"confirmed\":true}");
        T.eq("policy-blocked", code(r));
        T.check(tv.typedLog.isEmpty() && tv.actions.isEmpty() && tv.adb.ran.isEmpty(), "nothing typed or switched");
        T.check(!Json.write(r).contains("secret1"), "the text is never echoed");
        // Focused password field without a ref: the same.
        tv.focused = "pw";
        T.eq("policy-blocked", code(type("{\"text\":\"secret1\"}")));
        T.check(tv.typedLog.isEmpty(), "still nothing");
    }

    public void testImeNeverTypesIntoAPasswordEditorItLandsOn() {
        tv.imeLandsOn = "pw"; // the tree says "name", but the keyboard's editor is the password field
        Map<String, Object> r = type("{\"text\":\"secret1\",\"ref\":" + ref("name") + ",\"submit\":true}");
        T.eq("policy-blocked", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.check(tv.typedLog.isEmpty() && tv.submitted.isEmpty(), "nothing typed or submitted");
        T.eq("", tv.values.get("pw"));
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.check(!Json.write(r).contains("secret1"), "the text is never echoed");
    }

    public void testImeNeverTypesIntoAnotherAppsEditor() {
        tv.editorPackage = "com.example.other";
        Map<String, Object> r = type("{\"text\":\"x\",\"ref\":" + ref("name") + "}");
        T.eq("not-actionable", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.check(tv.typedLog.isEmpty(), "nothing typed");
        T.eq(FieldTv.LATIN, tv.defaultIme);
    }

    public void testImeNeverTypesIntoAnotherFieldOfTheSameApp() {
        tv.values.put("q", "kept");
        tv.focusJumpsTo = "q"; // an ordinary text field of the same app, not the target
        Map<String, Object> r = type("{\"text\":\"Ann\",\"ref\":" + ref("name") + ",\"submit\":true}");
        T.eq("not-actionable", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.contains((String) map(sc(r).get("error")).get("message"), "Nothing was typed");
        T.check(tv.typedLog.isEmpty() && tv.submitted.isEmpty(), "nothing typed or submitted");
        T.eq("kept", tv.values.get("q"));
        T.eq("Old", tv.values.get("name"));
        T.eq(FieldTv.LATIN, tv.defaultIme);
    }

    public void testImeFailsWhenTheFieldRefusesFocus() {
        tv.focused = "q";
        tv.focusRefused = true;
        Map<String, Object> r = type("{\"text\":\"x\",\"ref\":" + ref("name") + "}");
        T.eq("not-actionable", code(r));
        T.check(tv.typedLog.isEmpty() && tv.adb.ran.isEmpty(), "nothing typed, keyboard never switched");
    }

    public void testEditorRefusals() {
        T.eq(null, new TextInput.Editor(0x01, "a.b").refusal("a.b"));
        T.eq("password", new TextInput.Editor(0x81, "a.b").refusal("a.b")); // text password
        T.eq("password", new TextInput.Editor(0x91, "a.b").refusal("a.b")); // visible password
        T.eq("password", new TextInput.Editor(0xE1, "a.b").refusal("a.b")); // web password
        T.eq("password", new TextInput.Editor(0x12, "a.b").refusal("a.b")); // number password (PIN)
        T.eq(null, new TextInput.Editor(0x02, "a.b").refusal("a.b"));
        T.eq("package", new TextInput.Editor(0x01, "c.d").refusal("a.b"));
        T.eq("package", new TextInput.Editor(0x01, null).refusal("a.b"));
    }

    public void testSubmitAfterSetTextUsesTheEditorAction() {
        // Live run T9: the launcher's search overlay closed on ENTER; the keyboard's search action submits it.
        Map<String, Object> r = type("{\"text\":\"lofi\",\"submit\":true}"); // the focused search field
        T.eq("set_text", field(r).get("method"));
        T.eq(Arrays.asList("q:ime-action"), tv.submitted);
        T.eq("lofi", tv.values.get("q"));
        T.eq(Arrays.asList("lofi"), tv.typedLog); // typed once, by set_text; the IME only submitted
        T.contains((String) map(sc(r).get("change")).get("action"), ", then submitted");
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq(Arrays.asList(true, false), tv.armLog);
    }

    public void testSubmitAfterSetTextFallsBackToEnter() {
        tv.imeRefuses = true; // the keyboard never attaches: nothing sent through it
        Map<String, Object> r = type("{\"text\":\"lofi\",\"submit\":true}");
        T.eq("set_text", field(r).get("method"));
        T.eq(Arrays.asList("q:enter"), tv.submitted);
        T.eq(FieldTv.LATIN, tv.defaultIme);
        // The debug switch forces ENTER (TV comparisons), without touching the keyboard.
        tv.imeRefuses = false;
        tv.submitted.clear();
        tv.adb.ran.clear();
        TypeTool.debugSkip = "ime_submit";
        try {
            type("{\"text\":\"jazz\",\"submit\":true}");
        } finally {
            TypeTool.debugSkip = "";
        }
        T.eq(Arrays.asList("q:enter"), tv.submitted);
        T.check(!tv.adb.ran.contains("exec:ime set '" + FieldTv.OURS + "'"), "keyboard untouched");
    }

    public void testSubmitAfterSetTextNeverActsOnAnotherField() {
        tv.focusJumpsTo = "name"; // the keyboard lands on another field: no editor action there
        Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + ref("q") + ",\"submit\":true}");
        T.check(!tv.submitted.contains("name:ime-action"), "never submitted name: " + tv.submitted);
        T.eq(FieldTv.LATIN, tv.defaultIme);
        // It falls back to ENTER, which gives q focus back (and checks it) first.
        T.eq("set_text", field(r).get("method"));
        T.eq(Arrays.asList("q:enter"), tv.submitted);
    }

    public void testSubmitFocusesTheFieldBeforeEnter() {
        tv.focused = "name";
        Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + ref("q") + ",\"submit\":true}");
        T.eq("set_text", field(r).get("method"));
        T.check(tv.actions.contains("focus q"), "focused first");
        T.eq(Arrays.asList("q:ime-action"), tv.submitted);
    }

    public void testSubmitNeverPressesEnterWhenFocusDidNotMove() {
        tv.focused = "name";
        tv.focusIgnored = true; // ACTION_FOCUS says yes, focus stays on "name"
        Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + ref("q") + ",\"submit\":true}");
        T.eq("not-actionable", code(r));
        T.eq(true, map(sc(r).get("error")).get("committed")); // the text was typed
        T.check(tv.submitted.isEmpty(), "ENTER never pressed: " + tv.submitted);
        T.eq("lofi", tv.values.get("q"));
    }

    public void testSubmitThroughTheIme() {
        Map<String, Object> r = type("{\"text\":\"Ann\",\"ref\":" + ref("name") + ",\"submit\":true}");
        T.eq("ime", field(r).get("method"));
        T.eq(Arrays.asList("name:ime-action"), tv.submitted);
        T.eq(FieldTv.LATIN, tv.defaultIme);
    }

    public void testRiskySubmitNeedsConfirmationBeforeTyping() {
        tv.nameHint = "Promo code to subscribe";
        int name = ref("name");
        Map<String, Object> r = type("{\"text\":\"ABC\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true}");
        T.eq("needs-confirmation", code(r));
        T.check(tv.typedLog.isEmpty() && tv.adb.ran.isEmpty(), "nothing typed before asking");
        Map<String, Object> ok = type("{\"text\":\"ABC\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true,\"confirmed\":true}");
        T.eq("ABC", field(ok).get("value"));
        T.eq(Arrays.asList("name:ime-action"), tv.submitted);
        // Without submit nothing is classified.
        T.check(!type("{\"text\":\"D\",\"ref\":" + name + "}").containsKey("isError"), "plain typing");
    }

    public void testTheKeyboardNeverSubmitsSomethingRiskyFocusMovedTo() {
        tv.ignoreSetText = true;
        tv.nameHint = "Promo code to subscribe";
        tv.focusJumpsAfterTyping = "name";
        int q = ref("q");
        Map<String, Object> r = type("{\"text\":\"lofi\",\"ref\":" + q + ",\"submit\":true}");
        T.eq("not-actionable", code(r));
        Map<String, Object> e = map(sc(r).get("error"));
        T.eq(true, e.get("committed"));
        T.contains((String) e.get("message"), "looks like a subscription or trial, so it was not submitted");
        T.check(tv.submitted.isEmpty(), "nothing submitted");
        T.eq(FieldTv.LATIN, tv.defaultIme);
        // Text the user typed about a purchase is no reason to refuse, nor is a harmless field.
        tv.focusJumpsAfterTyping = null;
        T.eq("rent a car", field(type("{\"text\":\"rent a car\",\"ref\":" + q + ",\"submit\":true}")).get("value"));
        tv.nameHint = "Your name";
        tv.focusJumpsAfterTyping = "name";
        T.check(!type("{\"text\":\"lofi\",\"ref\":" + ref("q") + ",\"submit\":true}").containsKey("isError"), "harmless");
    }

    public void testAConfirmationCoversOnlyTheTextTheUserApproved() {
        tv.nameHint = "Promo code to subscribe";
        int name = ref("name");
        T.eq("needs-confirmation", code(type("{\"text\":\"ABC\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true}")));
        // The user said yes to "ABC"; a confirmed call with other text is asked about again, nothing typed.
        T.eq("needs-confirmation", code(type("{\"text\":\"XYZ\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true,"
                + "\"confirmed\":true}")));
        T.check(tv.typedLog.isEmpty() && tv.submitted.isEmpty(), "nothing typed or submitted");
        // Neither does append instead of replace.
        T.eq("needs-confirmation", code(type("{\"text\":\"XYZ\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true,"
                + "\"mode\":\"append\",\"confirmed\":true}")));
        T.check(tv.typedLog.isEmpty(), "still nothing");
        T.eq("XYZ", field(type("{\"text\":\"XYZ\",\"ref\":" + name + ",\"epoch\":1,\"submit\":true,"
                + "\"confirmed\":true}")).get("value"));
        T.eq(Confirmations.digest("ABC"), Confirmations.digest("ABC"));
        T.check(!Confirmations.digest("ABC").equals(Confirmations.digest("ABD")), "differs");
        T.check(!Confirmations.digest("secret").contains("secret"), "never the text itself");
    }

    public void testTargets() {
        T.eq("not-actionable", code(type("{\"text\":\"x\",\"ref\":" + ref("signin") + "}")));
        tv.focused = null;
        T.eq("not-actionable", code(type("{\"text\":\"x\"}")));
        T.eq("target-stale", code(type("{\"text\":\"x\",\"ref\":1,\"epoch\":9}")));
        T.eq("target-not-found", code(type("{\"text\":\"x\",\"ref\":99}")));
    }

    public void testBadArgs() {
        T.eq("bad-args", code(type("{}")));
        T.eq("bad-args", code(type("{\"text\":5}")));
        T.eq("bad-args", code(type("{\"text\":\"\",\"mode\":\"append\"}")));
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 501; i++) big.append('a');
        T.eq("bad-args", code(type("{\"text\":\"" + big + "\"}")));
        T.eq("bad-args", code(type("{\"text\":\"x\",\"mode\":\"insert\"}")));
    }

    public void testLadderDecisions() {
        Snapshot.Item f = new Snapshot.Item();
        f.actions = UiNode.ACT_SET_TEXT;
        T.eq(Arrays.asList("set_text", "ime"), TypeTool.ladder(f, true));
        T.eq(Arrays.asList("set_text"), TypeTool.ladder(f, false));
        f.actions = 0;
        T.eq(Arrays.asList("ime"), TypeTool.ladder(f, true));
        T.eq(Arrays.asList(), TypeTool.ladder(f, false));
        f.value = "ab";
        T.eq("abc", TypeTool.expected(f, "c", true));
        T.eq("c", TypeTool.expected(f, "c", false));
    }

    public void testTvInfoNeverRecoversTheKeyboardMidTyping() {
        // tv_info arrives while tv_type has our keyboard active (another client, same server).
        final java.util.function.Function<String, byte[]> real = tv.adb.output;
        final Map<?, ?>[] info = {null};
        tv.adb.output = service -> {
            byte[] out = real.apply(service);
            if (service.equals("exec:ime set '" + FieldTv.OURS + "'") && info[0] == null) info[0] = call("info", "{}");
            return out;
        };
        Map<String, Object> r = type("{\"text\":\"Ann\",\"ref\":" + ref("name") + "}");
        T.check(info[0] != null && !info[0].containsKey("isError"), "tv_info answered");
        T.eq("ime", field(r).get("method"));
        T.eq("Ann", tv.values.get("name")); // the keyboard stayed ours until the text was in
        T.eq(FieldTv.LATIN, tv.defaultIme);
    }

    public void testWhenIdleSkipsWhileAnActionRuns() {
        TvState state = new TvState(tv, Platforms.standard(null), Log.NONE);
        final int[] ran = {0};
        T.eq(true, state.gate.whenIdle(() -> T.eq(false, state.gate.whenIdle(() -> ran[0]++))));
        T.eq(0, ran[0]);
        T.eq(true, state.gate.whenIdle(() -> ran[0]++));
        T.eq(1, ran[0]);
    }

    public void testAnActionWaitsForHousekeepingInsteadOfDeviceBusy() throws Exception {
        TvState state = new TvState(tv, Platforms.standard(null), Log.NONE);
        java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread house = new Thread(() -> state.gate.whenIdle(() -> {
            inside.countDown();
            try {
                release.await(); // e.g. tv_info's IME recovery, a few ADB calls
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        house.start();
        inside.await();
        new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                // release now
            }
            release.countDown();
        }).start();
        ToolResult r = Actions.run(state, "Pressed BACK", () -> true);
        T.check(!r.isError, "the action ran once housekeeping was done: " + r.structured);
        house.join();
        // Another action holding the gate is still refused at once, and housekeeping skips it.
        final ToolResult[] inner = {null};
        final boolean[] idle = {true};
        Actions.run(state, "Pressed BACK", () -> {
            inner[0] = Actions.run(state, "Pressed HOME", () -> true);
            idle[0] = state.gate.whenIdle(() -> {});
            return true;
        });
        T.eq("device-busy", map(inner[0].structured.get("error")).get("code"));
        T.eq(false, idle[0]);
    }

    public void testSnapshotShowsOurKeyboardOnlyWhileTyping() {
        T.eq(false, map(map(sc(call("snapshot", "{}")).get("snapshot")).get("ime")).get("tvmcp_ime"));
        tv.defaultIme = FieldTv.OURS;
        T.eq(true, map(map(sc(call("snapshot", "{}")).get("snapshot")).get("ime")).get("tvmcp_ime"));
    }

    // ---------------------------------------------------------------------------------- without ADB

    private final FakeInput input = new FakeInput();

    /** This fake TV on the no-ADB platform alone. */
    private McpServer standard() throws Exception {
        return RealContract.server(tv, Platforms.standard(input));
    }

    private Map<String, Object> typeOn(McpServer s, String args) {
        return map(s.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\"type\","
                + "\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8)).body.get("result"));
    }

    public void testWithoutAKeyboardTheFieldsEnterActionSubmits() throws Exception {
        tv.nodeEnter = true;
        tv.focused = "name";
        Map<String, Object> r = typeOn(standard(), "{\"text\":\"" + ARABIC + "\",\"ref\":1,\"submit\":true}");
        T.eq("set_text", field(r).get("method"));
        T.eq(ARABIC, tv.values.get("q"));
        T.eq(Arrays.asList("set_text q", "focus q", "ime_enter q"), tv.actions); // focused first: it goes there only
        T.eq(Arrays.asList("q:node-enter"), tv.submitted);
        T.contains((String) map(sc(r).get("change")).get("action"), ", then submitted");
        T.eq(0, tv.adb.ran.size());
    }

    public void testAnEnterActionThatIsMissingOrRefusedIsNeverReportedAsSubmitted() throws Exception {
        for (boolean refused : new boolean[] {false, true}) {
            tv.nodeEnter = refused;
            tv.nodeEnterRefused = refused;
            Map<String, Object> r = typeOn(standard(), "{\"text\":\"lofi\",\"submit\":true}");
            T.eq("action-unsupported", code(r));
            T.eq(true, map(sc(r).get("error")).get("committed")); // the text is in
            T.eq("lofi", tv.values.get("q"));
            T.check(tv.submitted.isEmpty(), "not submitted: " + tv.submitted);
        }
    }

    public void testBeforeAndroid13AFieldWithoutSetTextIsRefused() throws Exception {
        Map<String, Object> r = typeOn(standard(), "{\"text\":\"x\",\"ref\":2}");
        T.eq("action-unsupported", code(r));
        T.contains((String) map(sc(r).get("error")).get("message"), "needs Android 13 or newer");
        T.check(tv.typedLog.isEmpty() && tv.actions.isEmpty(), "nothing touched");
    }

    public void testTheAccessibilityKeyboardTypesAndSubmitsWithoutSwitching() throws Exception {
        input.text = tv.direct;
        Map<String, Object> r = typeOn(standard(), "{\"text\":\"" + ARABIC + "\",\"ref\":2,\"submit\":true}");
        T.eq(Json.obj("ref", 2, "value", ARABIC, "method", "ime"), field(r));
        T.eq(Arrays.asList("name:ime-action"), tv.submitted);
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.check(tv.armLog.isEmpty() && tv.adb.ran.isEmpty(), "the server IME is not involved");
        // After set_text it presses the field's own action, not the plain enter.
        tv.nodeEnter = true;
        T.eq("set_text", field(typeOn(standard(), "{\"text\":\"lofi\",\"ref\":1,\"submit\":true}")).get("method"));
        T.eq(Arrays.asList("name:ime-action", "q:ime-action"), tv.submitted);
    }

    public void testTheAccessibilityKeyboardWaitsForInputInTheRightField() throws Exception {
        input.text = tv.direct;
        tv.focusedAt = 1; // connected to q for long
        tv.focusIgnored = true; // only a click moves it to name
        T.eq("Ann", field(typeOn(standard(), "{\"text\":\"Ann\",\"ref\":2}")).get("value"));
        T.eq(Arrays.asList("focus name", "click name"), tv.actions);
        T.eq("", tv.values.get("q")); // the old connection was never used
    }

    public void testTheAccessibilityKeyboardRefusesPasswordEditors() throws Exception {
        input.text = tv.direct;
        tv.imeLandsOn = "pw";
        T.eq("policy-blocked", code(typeOn(standard(), "{\"text\":\"secret1\",\"ref\":2,\"submit\":true}")));
        T.check(tv.typedLog.isEmpty() && tv.submitted.isEmpty(), "nothing typed or submitted");
    }

    public void testWithAdbTheAccessibilityKeyboardIsPreferred() throws Exception {
        input.text = tv.direct;
        McpServer both = RealContract.server(tv, Platforms.legacy(input, Platforms.parts(tv)));
        T.eq("ime", field(typeOn(both, "{\"text\":\"Ann\",\"ref\":2}")).get("method"));
        T.check(tv.adb.ran.isEmpty(), "no keyboard switch: " + tv.adb.ran);
    }
}
