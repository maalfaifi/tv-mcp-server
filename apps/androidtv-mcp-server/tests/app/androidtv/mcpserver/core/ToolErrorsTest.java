package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** How tools fail, whichever step fails: the whole error, and nothing logged as an internal one. */
public class ToolErrorsTest {
    private static final String OFF = "The AskRemote accessibility service is off, so the server cannot read the screen "
            + "or act. Tell the user to enable it on the TV: Settings > Device Preferences > Accessibility > AskRemote. "
            + "Then call tv_info to check.";

    private final FakeTv tv = new FakeTv();
    private final List<String> warnings = new ArrayList<>();
    private final McpServer server;

    public ToolErrorsTest() throws Exception {
        server = ServerFactory.mcpServer(RealContract.bundle(), "0.3.0", RealContract::mitv, tv,
                Platforms.legacy(null, Platforms.parts(tv.adb, tv.codec)), new Log() {
                    @Override public void info(String msg) {}

                    @Override public void warn(String msg, Throwable t) {
                        warnings.add(msg);
                    }
                });
    }

    private Map<String, Object> call(String name, String args) {
        return map(server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
                + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8)).body.get("result"));
    }

    private static String error(String code, String message, boolean committed, String details) {
        return "{\"error\":{\"code\":\"" + code + "\",\"message\":" + Json.write(message) + ",\"retryable\":false,"
                + "\"committed\":" + committed + (details == null ? "" : ",\"details\":" + details) + "}}";
    }

    private void fails(String expected, Map<String, Object> result) {
        T.eq(true, result.get("isError"));
        T.eq(expected, Json.write(result.get("structuredContent")));
        T.eq(new ArrayList<>(), warnings);
    }

    public void testWithoutAccessibilityEveryToolThatNeedsItSaysSo() {
        tv.accessibility = false;
        String expected = error("permission-missing", OFF, false, "{\"permission\":\"accessibility\"}");
        String[][] calls = {{"snapshot", "{}"}, {"back", "{}"}, {"home", "{}"}, {"key", "{\"key\":\"UP\"}"},
                {"key", "{\"keys\":[\"UP\",\"CENTER\"]}"}, {"focus", "{\"ref\":1}"}, {"select", "{\"ref\":1}"}, {"select", "{}"},
                {"type", "{\"text\":\"a\"}"}, {"media", "{\"action\":\"play\"}"}, {"volume", "{\"action\":\"up\"}"},
                {"launch", "{\"app\":\"Netflix\"}"}, {"open_link", "{\"uri\":\"https://youtube.com/\"}"},
                {"wait_for", "{\"condition\":\"settled\"}"}};
        for (String[] c : calls) fails(expected, call(c[0], c[1]));
    }

    public void testBadArgumentsComeBeforeEverythingElse() {
        tv.accessibility = false;
        String[][] calls = {
                {"back", "{\"screenshot\":1}", "back: screenshot must be true or false."},
                {"home", "{\"x\":1}", "home: unknown argument \"x\"; allowed: screenshot."},
                {"list_apps", "{\"x\":1}", "list_apps: unknown argument \"x\"; allowed: none."},
                {"focus", "{}", "focus: ref is required."},
                {"select", "{\"epoch\":1}", "select: epoch goes with ref."},
                {"type", "{}", "type: text is required (a string, up to 500 characters)."},
                {"media", "{\"action\":\"seek_to\"}", "media: seek_to needs seconds."},
                {"volume", "{\"action\":\"set\"}", "volume: set needs level (0-100)."},
                {"launch", "{}", "launch: app is required."},
                {"open_link", "{\"uri\":\"x\"}",
                        "open_link: uri needs a scheme, e.g. https://www.youtube.com/results?search_query=lofi."},
                {"wait_for", "{\"condition\":\"app\"}", "wait_for: condition app needs value."},
                {"snapshot", "{\"region\":\"x\"}", "snapshot: region must be one of all, focus, dialog, ime."},
                {"screenshot", "{\"format\":\"x\"}", "screenshot: format must be one of jpeg, png."}};
        for (String[] c : calls) fails(error("bad-args", c[2], false, null), call(c[0], c[1]));
    }

    public void testTheServiceGoingOffDuringAnActionIsCommitted() {
        tv.duringGlobalAction = () -> tv.accessibility = false;
        fails(error("permission-missing", OFF + " The action was sent; look before retrying.", true, null),
                call("back", "{}"));
    }

    public void testTheServiceGoingOffWhileFocusMovesByNode() {
        tv.acceptNodeActions = true;
        tv.onNodeAction = done -> tv.accessibility = false;
        fails(error("permission-missing", OFF, false, "{\"permission\":\"accessibility\"}"), call("focus", "{\"ref\":3}"));
    }

    public void testTheServiceGoingOffWhileWaiting() {
        tv.onSleep = () -> tv.accessibility = false;
        fails(error("permission-missing", OFF, false, "{\"permission\":\"accessibility\"}"),
                call("wait_for", "{\"condition\":\"text\",\"value\":\"never there\"}"));
    }

    public void testAnUnknownAppNamesSimilarOnes() {
        fails(error("app-not-installed", "No launcher app has that package or label. Call tv_list_apps and use an exact "
                + "package; never guess package names.", false,
                "{\"candidates\":[\"com.netflix.ninja\"]}"), call("launch", "{\"app\":\"netfl\"}"));
    }

    // ------------------------------------------------------------- which app is in front, read from the windows

    private UiScreen.Window window(String type, String pkg, int layer, int width) {
        UiScreen.Window w = new UiScreen.Window();
        w.id = 100 + layer;
        w.type = type;
        w.packageName = pkg;
        w.layer = layer;
        w.bounds = new int[] {0, 0, width, 1080};
        return w;
    }

    /** Windows over the current screen, which no event named. */
    private UiScreen over(UiScreen.Window... windows) {
        UiScreen s = tv.capture();
        s.eventPackage = null;
        s.windows.clear();
        for (UiScreen.Window w : windows) s.windows.add(w);
        return s;
    }

    private String foreground() {
        return String.valueOf(call("list_apps", "{}").get("content")).replaceAll("(?s).*Foreground: (\\S+)\\. Launch.*", "$1");
    }

    public void testWithoutEventsTheTopMostLargeAppWindowIsInFront() {
        over(window("app", "a.below", 1, 1920), window("app", "a.top", 2, 960), window("app", "a.small", 3, 959),
                window("app", null, 4, 1920), window("system", "a.system", 5, 1920));
        T.eq("a.top", foreground());
        over(window("system", "a.system", 5, 1920));
        T.eq("unknown", foreground());
    }

    /** How long HOME takes to settle on the launcher under this window. */
    private long homeUnder(UiScreen.Window w) {
        over(window("app", FakeTv.LAUNCHER, 1, 1920), w).eventPackage = FakeTv.LAUNCHER;
        long t0 = tv.now;
        call("home", "{}");
        return tv.now - t0;
    }

    public void testHomeSettlesOnlyWithTheLauncherOnTop() {
        T.eq(500L, homeUnder(window("ime", "a.keyboard", 9, 1920)));
        T.eq(500L, homeUnder(window("system", "a.small", 9, 959)));
        T.eq(5000L, homeUnder(window("system", "a.screensaver", 9, 1920)));
        T.eq(5000L, homeUnder(window("overlay", null, 9, 1920)));
    }
}
