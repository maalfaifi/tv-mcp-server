package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;

/**
 * A scripted Android TV Settings for {@link FullAccessSetup}: About (Build row), Developer options (USB debugging
 * and its "Allow USB debugging?" dialog), the main list with Device Preferences, and SystemUI's prompt for an ADB
 * key. It is also the local ADB link: once USB debugging is on, a connect shows the prompt; Allow (with the
 * server's key) connects. A fake clock moves only in {@link #sleep}. Labels in English, or Arabic (with the bidi
 * marks AOSP's Arabic strings carry).
 */
final class SettingsTv implements FullAccessDevice, LocalAdb {
    static final String SETTINGS = "com.android.tv.settings";
    static final String SYSTEMUI = "com.android.systemui";
    static final String LAUNCHER = "com.google.android.tvlauncher";
    static final String SERVER_FP = "DD:E5:FD:8C:99:44:7D:15:C2:03:4E:A5:38:FA:4E:C7";
    static final String OTHER_FP = "0A:1B:2C:3D:4E:5F:60:71:82:93:A4:B5:C6:D7:E8:F9";
    static final String BUILD_DISPLAY = "QP1A.190711.020 release-keys";

    enum Screen { NONE, MAIN, DEVICE_PREFS, ABOUT, DEVELOPER, ADB_DIALOG, LAUNCHER, PIN }

    // Knobs.
    boolean arabic;
    boolean accessibility = true;
    boolean devEnabled;
    boolean adbEnabled;
    /** Build presses still needed (TvSettings counts down from 7). */
    int buildCountdown = 7;
    /** The About intent resolves (else only the main list works). */
    boolean deviceInfoIntent = true;
    boolean developmentIntent = true;
    /** Rows of About before Build that push it off screen until one scroll forward. */
    boolean buildBelowFold;
    /** Fingerprint the prompt shows; null shows none. */
    String promptFingerprint = SERVER_FP;
    /** The prompt shows "Always allow" already ticked. */
    boolean alwaysAllowTicked;
    /** After this many Build presses a PIN screen comes up (0: never). */
    int pinAfterBuildPresses;
    /** After this many Build presses the launcher comes up (the user left Settings). */
    int launcherAfterBuildPresses;
    /** adbd listens on 5555 once USB debugging is on. */
    boolean portOpens = true;
    /** The prompt never appears (hidden). */
    boolean promptHidden;
    /** Every wait lasts this many times longer (a slow TV). */
    int slowdown = 1;
    /** The user (or something) dismisses the prompt as it appears. */
    boolean promptDenied;

    // Observed.
    Screen screen = Screen.NONE;
    int buildPresses;
    int okPresses;
    int usbPresses;
    int checkboxPresses;
    int allowPresses;
    int scrolls;
    int returns;
    final List<Page> opened = new ArrayList<>();
    long now = 1000;
    boolean scrolled;
    boolean alwaysAllow;
    /** Link state. */
    String linkState = UNAVAILABLE;
    boolean promptShown;
    boolean allowedWithAlways;

    // ---- FullAccessDevice ----

    @Override
    public boolean accessibility() {
        return accessibility;
    }

    @Override
    public UiScreen capture() {
        if (!accessibility) return null;
        UiScreen s = new UiScreen();
        if (promptShown && !promptHidden) s.windows.add(window(2, SYSTEMUI, prompt(), true));
        UiNode page = page();
        if (page != null) {
            s.windows.add(window(1, screen == Screen.LAUNCHER ? LAUNCHER : SETTINGS, page,
                    !(promptShown && !promptHidden)));
        }
        return s;
    }

    @Override
    public boolean click(int windowId, String nodeId) {
        if (nodeId == null) return false;
        switch (nodeId) {
            case "build":
                buildPresses++;
                if (buildCountdown > 0 && --buildCountdown == 0) devEnabled = true;
                if (pinAfterBuildPresses > 0 && buildPresses == pinAfterBuildPresses) screen = Screen.PIN;
                if (launcherAfterBuildPresses > 0 && buildPresses == launcherAfterBuildPresses) screen = Screen.LAUNCHER;
                return true;
            case "version":
                return true;
            case "devprefs":
                screen = Screen.DEVICE_PREFS;
                return true;
            case "about":
                screen = Screen.ABOUT;
                return true;
            case "devopts":
                screen = Screen.DEVELOPER;
                return true;
            case "usb":
                usbPresses++;
                if (adbEnabled) adbEnabled = false; // a press on an on switch turns it off: must never happen
                else screen = Screen.ADB_DIALOG;
                return true;
            case "ok":
                okPresses++;
                adbEnabled = true;
                screen = Screen.DEVELOPER;
                return true;
            case "cancel":
                screen = Screen.DEVELOPER;
                return true;
            case "always":
                checkboxPresses++;
                alwaysAllow = !alwaysAllow;
                return true;
            case "allow":
                allowPresses++;
                promptShown = false;
                allowedWithAlways = alwaysAllow;
                linkState = WAITING_FOR_USER; // the MiTV's waiting connection never answers: a probe connects
                allowedKey = SERVER_FP.equals(promptFingerprint);
                return true;
            default:
                return false;
        }
    }

    private boolean allowedKey;

    @Override
    public boolean scrollForward(int windowId, String nodeId) {
        scrolls++;
        if (scrolled) return false;
        scrolled = true;
        return true;
    }

    @Override
    public String open(Page page) {
        opened.add(page);
        if (page == Page.DEVICE_INFO) {
            if (!deviceInfoIntent) return null;
            screen = Screen.ABOUT;
        } else if (page == Page.DEVELOPMENT) {
            if (!developmentIntent) return null;
            screen = devEnabled ? Screen.DEVELOPER : Screen.MAIN;
        } else {
            screen = Screen.MAIN;
        }
        scrolled = false;
        return SETTINGS;
    }

    @Override
    public boolean developerOptionsEnabled() {
        return devEnabled;
    }

    @Override
    public boolean adbEnabled() {
        return adbEnabled;
    }

    @Override
    public String buildDisplay() {
        return BUILD_DISPLAY;
    }

    @Override
    public void returnToApp() {
        returns++;
        screen = Screen.NONE;
    }

    @Override
    public long uptimeMs() {
        return now;
    }

    @Override
    public void sleep(long ms) {
        now += ms * slowdown;
    }

    // ---- LocalAdb ----

    int retries;

    @Override
    public Status status() {
        return new Status(linkState, "fake");
    }

    @Override
    public void connectInBackground() {
        if (CONNECTED.equals(linkState)) return;
        if (WAITING_FOR_USER.equals(linkState)) {
            if (allowPresses > 0 && allowedKey) linkState = CONNECTED; // the probe
            return;
        }
        if (!adbEnabled || !portOpens) {
            linkState = UNAVAILABLE;
            return;
        }
        if (promptDenied) {
            linkState = UNAUTHORIZED;
            return;
        }
        linkState = WAITING_FOR_USER;
        promptShown = true;
        alwaysAllow = alwaysAllowTicked;
    }

    @Override
    public void retryNow() {
        retries++;
        connectInBackground();
    }

    @Override
    public byte[] run(String service, long timeoutMs, int maxBytes) throws IOException {
        throw new NotConnected(status());
    }

    @Override
    public Pipe open(String service, long timeoutMs) throws IOException {
        throw new NotConnected(status());
    }

    // ---- Screens ----

    private String t(String en, String ar) {
        return arabic ? "‏" + ar : en;
    }

    private UiNode page() {
        switch (screen) {
            case MAIN:
                return list(row("network", t("Network & Internet", "الشبكة والإنترنت"), null),
                        row("devprefs", t("Device Preferences", "تفضيلات الأجهزة"), null));
            case DEVICE_PREFS:
                return devEnabled
                        ? list(row("about", t("About", "لمحة"), null),
                                row("devopts", t("Developer options", "خيارات مطور البرامج"), null))
                        : list(row("about", t("About", "لمحة"), null));
            case ABOUT: {
                List<UiNode> rows = new ArrayList<>();
                rows.add(row("model", t("Model", "الطراز"), "MiTV-MOOQ0"));
                rows.add(row("version", t("Version", "الإصدار"), "10"));
                if (!buildBelowFold || scrolled) rows.add(row("build", t("Build", "الإصدار"), BUILD_DISPLAY));
                return list(rows.toArray(new UiNode[0]));
            }
            case DEVELOPER:
                return list(row("bugreport", t("Take bug report", "أخذ تقرير خطأ"), null),
                        switchRow("usb", t("USB debugging", "تصحيح أخطاء USB"), adbEnabled));
            case ADB_DIALOG: {
                UiNode root = node(null, null, false);
                root.children.add(node("guidance_title", t("Allow USB debugging?", "هل تريد السماح بتصحيح أخطاء USB؟"),
                        false));
                UiNode ok = node(null, null, true);
                ok.id = "ok";
                ok.children.add(node("guidedactions_item_title", t("OK", "حسنًا"), false));
                UiNode cancel = node(null, null, true);
                cancel.id = "cancel";
                cancel.children.add(node("guidedactions_item_title", t("Cancel", "إلغاء"), false));
                root.children.add(ok);
                root.children.add(cancel);
                return root;
            }
            case LAUNCHER:
                return list(row("youtube", "YouTube", null));
            case PIN: {
                UiNode root = node(null, t("Enter PIN", "أدخل رقم التعريف الشخصي"), false);
                UiNode field = node("pin_entry", null, true);
                field.editable = true;
                root.children.add(field);
                return root;
            }
            default:
                return null;
        }
    }

    private UiNode prompt() {
        UiNode root = node(null, null, false);
        root.children.add(node("android:id/alertTitle", t("Allow USB debugging?", "هل تريد السماح بتصحيح أخطاء USB؟"),
                false));
        String fp = promptFingerprint == null ? "" : "\n" + (arabic ? "‎" + promptFingerprint + "‎"
                : promptFingerprint);
        root.children.add(node("android:id/message",
                t("The computer's RSA key fingerprint is:", "الملف المرجعي الرئيسي لـ RSA في هذا الكمبيوتر هو:") + fp,
                false));
        UiNode box = node("android:id/alwaysUse", t("Always allow from this computer", "السماح دائمًا من هذا الكمبيوتر"),
                true);
        box.id = "always";
        box.checkable = true;
        box.checked = alwaysAllow;
        root.children.add(box);
        UiNode cancel = node("android:id/button2", t("Cancel", "إلغاء"), true);
        cancel.id = "deny";
        root.children.add(cancel);
        UiNode allow = node("android:id/button1", t("Allow", "سماح"), true);
        allow.id = "allow";
        root.children.add(allow);
        return root;
    }

    private static UiScreen.Window window(int id, String pkg, UiNode root, boolean focused) {
        UiScreen.Window w = new UiScreen.Window();
        w.id = id;
        w.packageName = pkg;
        w.root = root;
        w.focused = focused;
        w.active = focused;
        return w;
    }

    private static UiNode list(UiNode... rows) {
        UiNode l = node("list", null, false);
        l.scrollable = true;
        l.actions = UiNode.ACT_SCROLL_FORWARD;
        l.bounds = new int[] {0, 0, 900, 1080};
        for (UiNode r : rows) l.children.add(r);
        if (!rows[0].children.isEmpty()) rows[0].focused = true;
        return l;
    }

    /** A leanback preference row: a clickable container with title and summary TextViews. */
    private static UiNode row(String id, String title, String summary) {
        UiNode r = node(null, null, true);
        r.id = id;
        r.focusable = true;
        r.children.add(node("android:id/title", title, false));
        if (summary != null) r.children.add(node("android:id/summary", summary, false));
        return r;
    }

    private static UiNode switchRow(String id, String title, boolean on) {
        UiNode r = row(id, title, null);
        UiNode sw = node("android:id/switch_widget", null, false);
        sw.checkable = true;
        sw.checked = on;
        r.children.add(sw);
        return r;
    }

    private static int ids;

    private static UiNode node(String viewId, String text, boolean clickable) {
        UiNode n = new UiNode();
        n.id = "n" + (++ids);
        n.viewId = viewId;
        n.text = text;
        n.clickable = clickable;
        if (clickable) n.actions |= UiNode.ACT_CLICK;
        return n;
    }
}
