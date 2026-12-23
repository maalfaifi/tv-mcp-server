package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;
import app.androidtv.mcpserver.core.legacy.ServerIme;

/**
 * A fake search screen for tv_type: a search field ("q", set_text works unless {@link #ignoreSetText}), a name
 * field that refuses set_text ("name", IME only), a password field ("pw"), and a "Sign in" button. It models
 * the secure settings the IME switch reads and writes over the local ADB link, and the server IME's input
 * connection (attached to the input-focused field while it is the default input method).
 */
public final class FieldTv implements Device {
    static final String PKG = "com.example.search";
    static final String ACTIVITY = PKG + ".SearchActivity";
    public static final String OURS = "app.androidtv.mcpserver/.android.legacy.TvmcpIme";
    public static final String LATIN = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME";
    public static final String BRIDGE = "com.google.android.tv.remote.service/.ImeBridgeService";

    final Map<String, String> values = new LinkedHashMap<>();
    /** The field with input focus. */
    String focused = "q";
    long focusedAt;
    /** Fields with focus advertise the enter action (Android 11+), and refuse it. */
    boolean nodeEnter;
    boolean nodeEnterRefused;
    /** The search field advertises set_text but silently ignores it (as some Leanback fields do). */
    boolean ignoreSetText;
    boolean accessibility = true;
    /** The accessibility service goes off right after a field took text. */
    boolean accessibilityOffAfterText;
    /** No field ever attaches to the IME. */
    boolean imeRefuses;
    String nameHint = "Your name";
    /** ACTION_FOCUS returns false. */
    boolean focusRefused;
    /** ACTION_FOCUS returns true but focus does not move. */
    boolean focusIgnored;
    /** The field keyboard input really goes to (null: the focused one), e.g. a password field next to it. */
    String imeLandsOn;
    /** The field input focus moves to when our keyboard becomes active (the app moves it), or null. */
    String focusJumpsTo;
    /** The field input focus moves to once a keyboard typed (the app moves it), or null. */
    String focusJumpsAfterTyping;
    /** The package the attached editor reports. */
    String editorPackage = PKG;
    public String defaultIme = LATIN;
    public String enabledImes = LATIN + ":" + BRIDGE;
    long imeSetAt = -1;
    /** "ime set" to anything but ours has no effect (the switch back fails). */
    boolean restoreBroken;
    /** Every value the fake ever saw typed (to check secrets never pass). */
    final List<String> typedLog = new ArrayList<>();
    final List<String> submitted = new ArrayList<>();
    final List<String> actions = Collections.synchronizedList(new ArrayList<>());
    public final FakeLocalAdb adb = new FakeLocalAdb();
    long now = 7_000_000;
    long lastChange = now;

    public FieldTv() {
        values.put("q", "");
        values.put("name", "Old");
        values.put("pw", "");
        adb.output = service -> {
            if (service.equals("exec:settings get secure default_input_method")) return FakeLocalAdb.utf8(defaultIme + "\n");
            if (service.equals("exec:settings get secure enabled_input_methods")) return FakeLocalAdb.utf8(enabledImes + "\n");
            if (service.startsWith("exec:ime enable ")) {
                enabledImes += ":" + unquote(service.substring("exec:ime enable ".length()));
                return FakeLocalAdb.utf8("Input method " + OURS + ": now enabled for user #0\n");
            }
            if (service.startsWith("exec:ime set ")) {
                String id = unquote(service.substring("exec:ime set ".length()));
                if (restoreBroken && !id.equals(OURS)) return FakeLocalAdb.utf8("Unknown input method\n");
                if (!Arrays.asList(enabledImes.replaceAll(";[^:]*", "").split(":")).contains(id)) {
                    return FakeLocalAdb.utf8("Unknown input method " + id + " cannot be selected for user #0\n");
                }
                defaultIme = id;
                if (defaultIme.equals(OURS)) imeSetAt = now;
                if (defaultIme.equals(OURS) && focusJumpsTo != null) focused = focusJumpsTo;
                return FakeLocalAdb.utf8("Input method " + defaultIme + " selected for user #0\n");
            }
            if (service.equals("shell:input keyevent 66")) submitted.add(focused + ":enter");
            return new byte[0];
        };
    }

    private UiNode field(String id, int top, String hint) {
        UiNode n = new UiNode();
        n.id = id;
        n.className = "android.widget.EditText";
        n.packageName = PKG;
        n.viewId = PKG + ":id/" + id;
        n.bounds = new int[] {200, top, 1200, top + 80};
        n.editable = true;
        n.focusable = true;
        n.clickable = true;
        n.focused = id.equals(focused);
        n.hint = hint;
        n.inputType = 0x01;
        n.actions = UiNode.ACT_FOCUS | UiNode.ACT_CLICK | (id.equals("name") ? 0 : UiNode.ACT_SET_TEXT)
                | (nodeEnter && n.focused ? UiNode.ACT_IME_ENTER : 0);
        String v = values.get(id);
        n.showingHint = v.isEmpty();
        n.text = v.isEmpty() ? hint : v;
        if (id.equals("pw")) {
            n.password = true;
            n.inputType = 0x81;
            n.text = UiNode.mask(v); // masked on the device, as NodeCapture does
        }
        return n;
    }

    @Override
    public UiScreen capture() {
        if (!accessibility) return null;
        UiScreen s = new UiScreen();
        s.eventPackage = PKG;
        s.eventActivity = ACTIVITY;
        String pkg = defaultIme.substring(0, defaultIme.indexOf('/'));
        s.imePackage = pkg;
        UiScreen.Window w = new UiScreen.Window();
        w.id = 3;
        w.packageName = PKG;
        w.bounds = new int[] {0, 0, 1920, 1080};
        w.focused = true;
        w.active = true;
        UiNode root = new UiNode();
        root.id = "root";
        root.className = "android.widget.FrameLayout";
        root.packageName = PKG;
        root.bounds = new int[] {0, 0, 1920, 1080};
        root.children.add(field("q", 100, "Search"));
        root.children.add(field("name", 250, nameHint));
        root.children.add(field("pw", 400, "Password"));
        UiNode b = new UiNode();
        b.id = "signin";
        b.className = "android.widget.Button";
        b.packageName = PKG;
        b.text = "Sign in";
        b.viewId = PKG + ":id/signin";
        b.bounds = new int[] {200, 550, 600, 630};
        b.focusable = true;
        b.clickable = true;
        b.actions = UiNode.ACT_FOCUS | UiNode.ACT_CLICK;
        root.children.add(b);
        w.root = root;
        s.windows.add(w);
        return s;
    }

    @Override public boolean accessibility() { return accessibility; }
    @Override public long uptimeMs() { return now; }
    @Override public long lastChangeMs() { return lastChange; }
    @Override public String ownPackage() { return OURS.substring(0, OURS.indexOf('/')); }
    @Override public String foregroundPackage() { return PKG; }
    @Override public void sleep(long ms) { now += ms; }
    @Override public List<App> launcherApps() { return new ArrayList<>(); }
    @Override public String appLabel(String p) { return PKG.equals(p) ? "Search" : null; }
    @Override public String launcherPackage() { return "com.google.android.tvlauncher"; }
    @Override public boolean launch(String p) { return false; }
    @Override public String resolveLink(String uri, String p) { return null; }
    @Override public void openLink(String uri, String handler) {}
    @Override public boolean globalAction(String which) { return true; }

    @Override
    public boolean nodeAction(int windowId, String nodeId, int action) {
        if (action == UiNode.ACT_IME_ENTER) {
            actions.add("ime_enter " + nodeId);
            if (nodeEnterRefused) return false;
            submitted.add(nodeId + ":node-enter");
            return true;
        }
        actions.add((action == UiNode.ACT_CLICK ? "click " : "focus ") + nodeId);
        if (action == UiNode.ACT_FOCUS && focusRefused) return false;
        if (action == UiNode.ACT_FOCUS && focusIgnored) return true;
        if (values.containsKey(nodeId)) {
            focused = nodeId;
            focusedAt = now;
        }
        lastChange = now;
        return true;
    }

    @Override
    public boolean setText(int windowId, String nodeId, String text) {
        actions.add("set_text " + nodeId);
        if (nodeId.equals("name")) return false; // does not advertise it either
        typedLog.add(text);
        if (!(ignoreSetText && nodeId.equals("q"))) values.put(nodeId, text);
        if (accessibilityOffAfterText) accessibility = false;
        lastChange = now;
        return true;
    }

    /** Whether tv_type has the IME armed now, and every change of it. */
    boolean armed;
    final List<Boolean> armLog = new ArrayList<>();
    /** What was typed or submitted through a keyboard connection, else {@link #setText}. */
    private final TextInput fields = new Fields();

    /** The accessibility service's connection (Android 13+): there while a field has focus, whatever the keyboard. */
    final TextInput direct = new TextInput() {
        @Override public boolean attached(long sinceMs) { return !imeRefuses && focused != null && focusedAt >= sinceMs; }
        @Override public Editor editor() { return attached(0) ? fields.editor() : null; }
        @Override public boolean commit(String text, boolean append, String pkg) { return attached(0) && fields.commit(text, append, pkg); }
        @Override public boolean submit(String pkg) { return attached(0) && fields.submit(pkg); }
    };

    public final ServerIme ime = new ServerIme() {
        @Override public String id() { return OURS; }

        @Override
        public void arm(boolean on) {
            armed = on;
            armLog.add(on);
        }

        @Override
        public boolean attached(long sinceMs) {
            // Unarmed, the real IME switches itself away instead of taking input.
            return !imeRefuses && armed && defaultIme.equals(OURS) && imeSetAt >= sinceMs && focused != null;
        }

        @Override public Editor editor() { return attached(0) ? fields.editor() : null; }
        @Override public boolean commit(String text, boolean append, String pkg) { return attached(0) && fields.commit(text, append, pkg); }
        @Override public boolean submit(String pkg) { return attached(0) && fields.submit(pkg); }
    };

    /** The field keyboard input goes to. */
    private String imeField() {
        return imeLandsOn != null ? imeLandsOn : focused;
    }

    private final class Fields implements TextInput {
        @Override public boolean attached(long sinceMs) { return true; }

        @Override
        public Editor editor() {
            return new Editor(imeField().equals("pw") ? 0x81 : 0x01, editorPackage);
        }

        @Override
        public boolean commit(String text, boolean append, String expectedPackage) {
            if (editor().refusal(expectedPackage) != null) return false; // as the real ones check
            typedLog.add(text);
            String f = imeField();
            values.put(f, append ? values.get(f) + text : text);
            if (focusJumpsAfterTyping != null) focused = focusJumpsAfterTyping;
            if (accessibilityOffAfterText) accessibility = false;
            lastChange = now;
            return true;
        }

        @Override
        public boolean submit(String expectedPackage) {
            if (editor().refusal(expectedPackage) != null) return false;
            submitted.add(imeField() + ":ime-action");
            return true;
        }
    }

    /** The id inside the single quotes ImeSwitch puts around it. */
    static String unquote(String arg) {
        if (!arg.startsWith("'") || !arg.endsWith("'") || arg.length() < 2) throw new AssertionError("unquoted: " + arg);
        return arg.substring(1, arg.length() - 1);
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
