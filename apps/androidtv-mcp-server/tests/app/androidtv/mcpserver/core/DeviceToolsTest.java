package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** The stage-2 tools over a fake TV that replays real node dumps. Schema checks live in test_server_contract.py. */
public class DeviceToolsTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public DeviceToolsTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> sc(Map<String, Object> result) {
        return map(result.get("structuredContent"));
    }

    private static String text(Map<String, Object> result) {
        return (String) map(((List<?>) result.get("content")).get(0)).get("text");
    }

    private static String code(Map<String, Object> result) {
        T.eq(true, result.get("isError"));
        return (String) map(sc(result).get("error")).get("code");
    }

    public void testSnapshotOfTheLauncher() {
        Map<String, Object> r = call("snapshot", "{}");
        Map<String, Object> s = map(sc(r).get("snapshot"));
        T.eq("good", map(s.get("perception")).get("tree"));
        T.eq("Home", map(s.get("focus")).get("label"));
        T.check(!sc(r).containsKey("capture"), "no capture unless asked");
        String t = text(r);
        T.contains(t, "<screen_content nonce=\"");
        T.contains(t, "Row 1 \"Favorite Apps\": [8] card \"YouTube\"");
        T.check(t.indexOf("YouTube") > t.indexOf("<screen_content"), "screen text only inside the wrapper");
    }

    public void testSnapshotScreenshotIsUnavailableNotAnError() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        Map<String, Object> r = call("snapshot", "{\"screenshot\":true}");
        T.check(!r.containsKey("isError"), "not an error");
        T.eq("unavailable", map(sc(r).get("capture")).get("status"));
        T.eq("unavailable", map(map(sc(r).get("snapshot")).get("perception")).get("capture"));
        T.eq(1, ((List<?>) r.get("content")).size()); // no image block
        T.contains(text(r), "Screenshot: unavailable");
    }

    public void testSnapshotArgumentChecks() {
        T.eq("bad-args", code(call("snapshot", "{\"region\":\"top\"}")));
        T.eq("bad-args", code(call("snapshot", "{\"max_elements\":5}")));
        T.eq("bad-args", code(call("snapshot", "{\"bogus\":1}")));
    }

    public void testAccessibilityOffIsPermissionMissing() {
        tv.accessibility = false;
        for (String tool : new String[] {"snapshot", "back", "home"}) {
            Map<String, Object> r = call(tool, "{}");
            T.eq("permission-missing", code(r));
            T.eq("accessibility", map(map(sc(r).get("error")).get("details")).get("permission"));
            T.contains(text(r), "accessibility service is off");
        }
        T.eq("permission-missing", code(call("launch", "{\"app\":\"YouTube\"}")));
        T.eq("permission-missing", code(call("wait_for", "{\"condition\":\"settled\"}")));
        // tv_list_apps needs only PackageManager.
        T.check(!call("list_apps", "{}").containsKey("isError"), "list apps works without accessibility");
    }

    public void testListApps() {
        Map<String, Object> r = call("list_apps", "{}");
        List<?> apps = (List<?>) sc(r).get("apps");
        T.eq(6, apps.size());
        T.eq("HK Tv+", map(apps.get(0)).get("label")); // sorted by label
        T.eq("com.google.android.tvlauncher", sc(r).get("foreground"));
        T.contains(text(r), "<screen_content nonce=");
        // No activity event seen yet (service just connected): the window list answers.
        UiScreen launcher = FakeTv.load("launcher");
        launcher.eventPackage = null;
        tv.cache.put("launcher", launcher);
        T.eq("com.google.android.tvlauncher", sc(call("list_apps", "{}")).get("foreground"));
        tv.accessibility = false;
        T.eq("", sc(call("list_apps", "{}")).get("foreground"));
    }

    public void testLaunchByLabelChangesEpochAndAttachesSnapshot() {
        Map<String, Object> r = call("launch", "{\"app\":\"youtube\"}");
        T.check(!r.containsKey("isError"), text(r));
        Map<String, Object> c = map(sc(r).get("change"));
        T.eq(true, c.get("epoch_changed"));
        T.eq(true, c.get("app_changed"));
        T.eq("com.google.android.youtube.tv", c.get("package_after"));
        T.eq("Launched com.google.android.youtube.tv", c.get("action"));
        T.eq("com.google.android.youtube.tv", sc(r).get("package"));
        Map<String, Object> s = map(sc(r).get("snapshot"));
        T.eq("opaque", map(s.get("perception")).get("tree"));
        T.eq(true, map(s.get("epoch")).get("is_new"));
        T.contains(text(r), "New screen: epoch 1 → 2");
    }

    public void testTrampolineLaunchSettlesOnTheRealPackage() {
        // YouTube Music's launcher entry opens YouTube's own activity (as recorded on the TV).
        Map<String, Object> r = call("launch", "{\"app\":\"YouTube Music\"}");
        Map<String, Object> c = map(sc(r).get("change"));
        T.eq("com.google.android.youtube.tv", c.get("package_after"));
        T.eq(true, c.get("settled"));
        T.check(((Number) c.get("elapsed_ms")).longValue() < 2000, "no 8 s deadline: " + c.get("elapsed_ms"));
        T.eq("com.google.android.youtube.tvmusic", sc(r).get("package"));
    }

    public void testLaunchErrors() {
        Map<String, Object> r = call("launch", "{\"app\":\"com.example.nothing\"}");
        T.eq("app-not-installed", code(r));
        Map<String, Object> near = call("launch", "{\"app\":\"Tube\"}");
        T.eq("app-not-installed", code(near));
        List<?> candidates = (List<?>) map(map(sc(near).get("error")).get("details")).get("candidates");
        T.check(candidates.contains("com.google.android.youtube.tv"), "candidates: " + candidates);
        T.eq("bad-args", code(call("launch", "{}")));
    }

    public void testBackAndHome() {
        call("launch", "{\"app\":\"com.netflix.ninja\"}");
        Map<String, Object> back = call("back", "{}");
        T.eq("Pressed BACK", map(sc(back).get("change")).get("action"));
        T.eq("com.google.android.tvlauncher", map(sc(back).get("change")).get("package_after"));
        call("launch", "{\"app\":\"Prime Video\"}");
        Map<String, Object> home = call("home", "{\"screenshot\":true}");
        Map<String, Object> c = map(sc(home).get("change"));
        T.eq(true, c.get("epoch_changed"));
        T.eq(true, c.get("settled"));
        T.eq("ok", map(sc(home).get("capture")).get("status"));
        T.eq("ok", map(map(sc(home).get("snapshot")).get("perception")).get("capture"));
        // HOME on the home screen: same epoch, no snapshot attached.
        Map<String, Object> again = call("home", "{}");
        T.eq(false, map(sc(again).get("change")).get("epoch_changed"));
        T.check(!sc(again).containsKey("snapshot"), "no snapshot without an epoch change");
        T.contains(text(again), "Focus unchanged.");
        T.check(!text(again).contains("Elements +"), "says only what changed: " + text(again));
    }

    public void testHomeDoesNotSettleUnderAScreensaver() {
        call("launch", "{\"app\":\"Netflix\"}");
        UiScreen launcher = FakeTv.load("launcher");
        UiScreen.Window dream = new UiScreen.Window();
        dream.id = 309;
        dream.type = "system";
        dream.layer = 9;
        dream.bounds = new int[] {0, 0, 1920, 1080};
        dream.packageName = "com.mitv.dream";
        launcher.windows.add(0, dream);
        tv.cache.put("launcher", launcher);
        Map<String, Object> c = map(sc(call("home", "{}")).get("change"));
        T.eq(false, c.get("settled"));
        T.check(((Number) c.get("elapsed_ms")).longValue() >= 5000, "waited to the deadline");
        tv.cache.remove("launcher");
        T.eq(true, map(sc(call("home", "{}")).get("change")).get("settled"));
    }

    public void testHomeOnHomeWithoutActivityEventsSettlesQuickly() {
        UiScreen launcher = FakeTv.load("launcher");
        launcher.eventPackage = null; // just reconnected: no window-state event seen yet
        launcher.eventActivity = null;
        tv.cache.put("launcher", launcher);
        Map<String, Object> c = map(sc(call("home", "{}")).get("change"));
        T.eq(true, c.get("settled"));
        T.check(((Number) c.get("elapsed_ms")).longValue() < 1500, "found by the window check: " + c.get("elapsed_ms"));
    }

    public void testOpenYouTubeSearchLink() {
        Map<String, Object> r = call("open_link",
                "{\"uri\":\"https://www.youtube.com/results?search_query=lofi\"}");
        T.check(!r.containsKey("isError"), text(r));
        T.eq("com.google.android.youtube.tv", sc(r).get("handled_by"));
        T.eq(true, map(sc(r).get("change")).get("epoch_changed"));
        T.eq("app-not-installed", code(call("open_link", "{\"uri\":\"https://example.com/x\"}")));
        T.eq("bad-args", code(call("open_link", "{\"uri\":\"no scheme here\"}")));
    }

    public void testRiskyLinkNeedsConfirmationThenOneConfirmedRetry() {
        String args = "{\"uri\":\"https://www.youtube.com/paid_memberships?action=join\"}";
        Map<String, Object> r = call("open_link", args);
        T.eq("needs-confirmation", code(r));
        Map<String, Object> conf = map(map(map(sc(r).get("error")).get("details")).get("confirmation"));
        T.eq("subscription", conf.get("category"));
        T.eq("Open link", conf.get("action"));
        T.eq("[join]", conf.get("matched").toString());
        T.eq(null, conf.get("target"));
        T.eq(120, conf.get("expires_in_s"));
        T.eq("com.google.android.youtube.tv", conf.get("package"));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        String confirmed = args.replace("}", ",\"confirmed\":true}");
        T.check(!call("open_link", confirmed).containsKey("isError"), "confirmed retry opens the link");
        // One confirmation covers one activation.
        T.eq("needs-confirmation", code(call("open_link", confirmed)));
        // A confirmation for another link does not carry over; an expired one is refused.
        call("open_link", "{\"uri\":\"settings:wifi\"}");
        tv.now += 121_000;
        T.eq("needs-confirmation", code(call("open_link", "{\"uri\":\"settings:wifi\",\"confirmed\":true}")));
    }

    public void testAConfirmedLinkIsRecheckedAgainstItsHandler() {
        String args = "{\"uri\":\"https://www.youtube.com/paid_memberships?action=join\"}";
        T.eq("needs-confirmation", code(call("open_link", args)));
        tv.youtubeHandler = "com.example.lookalike"; // another app now opens the link
        Map<String, Object> r = call("open_link", args.replace("}", ",\"confirmed\":true}"));
        T.eq("target-stale", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.check(tv.opened.isEmpty(), "nothing opened");
        // Used up: the next confirmed call is asked about again, naming the new handler.
        r = call("open_link", args.replace("}", ",\"confirmed\":true}"));
        T.eq("needs-confirmation", code(r));
        T.eq("com.example.lookalike", map(map(map(sc(r).get("error")).get("details")).get("confirmation")).get("package"));
    }

    public void testABusyServerDoesNotUseUpALinkConfirmation() {
        String args = "{\"uri\":\"https://www.youtube.com/paid_memberships?action=join\"}";
        T.eq("needs-confirmation", code(call("open_link", args)));
        String confirmed = args.replace("}", ",\"confirmed\":true}");
        // The confirmed retry arrives while another action (tv_home) holds the gate.
        final List<Map<String, Object>> during = new java.util.ArrayList<>();
        tv.duringGlobalAction = () -> during.add(call("open_link", confirmed));
        call("home", "{}");
        T.eq("device-busy", code(during.get(0)));
        T.check(tv.opened.isEmpty(), "nothing opened");
        // The confirmation is still there for the retry, and then used up.
        T.check(!call("open_link", confirmed).containsKey("isError"), "the confirmed retry opens the link");
        T.eq(1, tv.opened.size());
        T.eq("needs-confirmation", code(call("open_link", confirmed)));
    }

    public void testOnlyWebAndKnownAppSchemesAreOpened() {
        for (String uri : new String[] {"intent://scan/#Intent;scheme=zxing;package=com.x;end", "content://x/y",
                "file:///sdcard/a.html", "javascript:alert(1)", "data:text/html,hi", "tel:123", "package:com.x",
                "INTENT:foo"}) {
            Map<String, Object> r = call("open_link", "{\"uri\":\"" + uri + "\"}");
            T.eq("bad-args", code(r));
            T.contains((String) map(sc(r).get("error")).get("message"), "use an https link");
        }
        T.check(tv.opened.isEmpty(), "nothing opened");
        T.check(!call("open_link", "{\"uri\":\"HTTPS://www.youtube.com/watch?v=x\"}").containsKey("isError"),
                "scheme case does not matter");
        T.eq("app-not-installed", code(call("open_link", "{\"uri\":\"market://details?id=com.x\"}"))); // allowed
    }

    public void testLinkClassifier() {
        T.eq(null, LinkSafety.classify("https://www.youtube.com/results?search_query=lofi", "com.google.android.youtube.tv"));
        T.eq(null, LinkSafety.classify("https://www.youtube.com/watch?v=jfKfPfyJRdk", "com.google.android.youtube.tv"));
        T.eq(null, LinkSafety.classify("https://www.netflix.com/title/80057281", "com.netflix.ninja"));
        T.eq("purchase", LinkSafety.classify("https://example.com/buy?item=1", "x").category);
        T.eq("purchase", LinkSafety.classify("https://example.com/p?price=%2414.99", "x").category);
        T.eq("sign_in_out", LinkSafety.classify("https://accounts.example.com/Logout", "x").category);
        T.eq("account_switch", LinkSafety.classify("https://x.com/switch+profile", "x").category);
        T.eq("purchase", LinkSafety.classify("https://x.com/q?" + "شراء", "x").category);
        T.eq("settings", LinkSafety.classify("https://x.com/", "com.android.tv.settings").category);
        T.eq(null, LinkSafety.classify("https://x.com/playlist?list=PL1", "x")); // "pay" is not "playlist"
    }

    public void testWaitFor() {
        Map<String, Object> app = call("wait_for", "{\"condition\":\"app\",\"value\":\"com.google.android.tvlauncher\"}");
        T.eq(true, sc(app).get("met"));
        T.eq("Waited for app", map(sc(app).get("change")).get("action"));
        Map<String, Object> settled = call("wait_for", "{\"condition\":\"settled\",\"timeout_s\":3}");
        T.eq(true, sc(settled).get("met"));
        T.check(((Number) sc(settled).get("waited_ms")).longValue() >= 500, "waited for quiet");
        T.eq(true, sc(call("wait_for", "{\"condition\":\"text\",\"value\":\"favorite apps\"}")).get("met"));
        T.eq(true, sc(call("wait_for", "{\"condition\":\"ime_hidden\"}")).get("met"));
        Map<String, Object> timeout = call("wait_for", "{\"condition\":\"app\",\"value\":\"com.netflix.ninja\",\"timeout_s\":2}");
        T.eq("timeout", code(timeout));
        T.eq(true, map(sc(timeout).get("error")).get("retryable"));
        T.eq("timeout", code(call("wait_for", "{\"condition\":\"playing\",\"timeout_s\":1}"))); // no session
        T.eq("bad-args", code(call("wait_for", "{\"condition\":\"text\"}")));
        T.eq("bad-args", code(call("wait_for", "{\"condition\":\"app\",\"value\":\"x\",\"timeout_s\":31}")));
    }

    public void testCancelEndsAWait() {
        int[] sleeps = {0};
        tv.onSleep = () -> {
            if (++sleeps[0] == 3) {
                McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                        + "\"params\":{\"requestId\":1,\"reason\":\"user pressed Esc\"}}").getBytes(StandardCharsets.UTF_8));
                T.eq(202, r.httpStatus);
            }
        };
        long t0 = tv.now;
        Map<String, Object> r = call("wait_for", "{\"condition\":\"app\",\"value\":\"com.netflix.ninja\",\"timeout_s\":10}");
        T.eq("cancelled", code(r));
        T.eq(false, map(sc(r).get("error")).get("committed"));
        T.eq(true, map(sc(r).get("error")).get("retryable"));
        T.check(tv.now - t0 < 2000, "stopped at the next poll, not at the timeout");
        // A cancel for another id, or after the call ended, changes nothing.
        sleeps[0] = 100;
        server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}"
                .getBytes(StandardCharsets.UTF_8));
        T.eq("timeout", code(call("wait_for", "{\"condition\":\"app\",\"value\":\"com.netflix.ninja\",\"timeout_s\":1}")));
    }

    public void testCancelBeforeAndAfterTheCommitPoint() throws Exception {
        TvState state = new TvState(tv, Platforms.standard(null));
        TvState.Settle settle = new TvState.Settle(0, 0, null);
        Cancellation.Token token = new Cancellation.Token();
        token.cancel();
        boolean[] sent = {false};
        Cancellation.bind(token);
        try {
            ToolResult r = state.action("Pressed", () -> sent[0] = true, settle, false, null, null);
            T.eq(true, r.isError);
            T.eq("cancelled", map(r.structured.get("error")).get("code"));
            T.check(!sent[0], "nothing sent");
        } finally {
            Cancellation.unbind();
        }
        Cancellation.Token late = new Cancellation.Token();
        Cancellation.bind(late);
        try {
            ToolResult r = state.action("Pressed", () -> {
                late.cancel(); // arrives after the commit point: ignored, the real result comes back
                return sent[0] = true;
            }, settle, false, null, null);
            T.check(!r.isError, "committed call finishes");
            T.check(!Cancellation.requested(), "ignored once committed");
        } finally {
            Cancellation.unbind();
        }
        T.check(!Cancellation.requested(), "false outside a call");
    }
}
