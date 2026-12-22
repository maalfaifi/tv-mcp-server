package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;

/**
 * "Allow full access": turns on Developer options and USB debugging through Settings, then accepts the TV's
 * "Allow USB debugging?" prompt for the server's own ADB key, so the local ADB link (decision A6) connects.
 *
 * <p>Started only by an explicit press of the button on the server's own screen, after a confirmation, and run
 * in the server's own process with its AccessibilityService. It is not an MCP tool and no MCP or relay request
 * can start it. The SafetyFloor guards agent actions (tool calls) and is not involved here: this code clicks
 * Settings rows the owner asked for. Its own rule, mandatory: the prompt is accepted only when the fingerprint it
 * shows equals the server's key fingerprint ({@link app.androidtv.mcpserver.core.legacy.adb.AdbKeys#fingerprint});
 * otherwise, or when it cannot be read, the prompt is left untouched for the user.
 *
 * <p>Steps, each skipped when already done: (1) Developer options (About, press Build 7 times); (2) USB debugging
 * (Developer options, the switch, OK on its dialog); (3) the prompt (fingerprint check, tick "Always allow",
 * Allow) and the link connecting. Per-step timeouts and an overall one ({@link #OVERALL_MS}); {@link #cancel}
 * from any thread. A PIN/password field or a screen from another app stops it. It never leaves the user in
 * Settings without a message: it ends on the server's screen, except when it leaves the prompt to the user.
 */
public final class FullAccessSetup {
    public enum Step {
        ACCESSIBILITY, DEVELOPER_OPTIONS, USB_DEBUGGING, AUTHORIZE, DONE
    }

    public enum Outcome {
        /** The local ADB link is connected. */
        CONNECTED,
        /** Stopped; the message says what to do by hand. */
        FAILED,
        /** Stopped by {@link #cancel}. */
        CANCELLED,
        /** The prompt is on screen and was not touched (fingerprint mismatch or unreadable). */
        PROMPT_LEFT_TO_USER
    }

    public static final class Result {
        public final Outcome outcome;
        /** The step it ended in ({@link Step#DONE} when connected). */
        public final Step step;
        /** Server-authored text for the screen; never screen text. */
        public final String message;

        Result(Outcome outcome, Step step, String message) {
            this.outcome = outcome;
            this.step = step;
            this.message = message;
        }

        public boolean connected() {
            return outcome == Outcome.CONNECTED;
        }
    }

    /** Progress for the screen. */
    public interface Listener {
        void progress(Step step, String text);
    }

    /** The server's key fingerprint, as the prompt shows it. */
    public interface Fingerprint {
        String get() throws IOException;
    }

    public static final long OVERALL_MS = 60_000;
    /** Settings to show its page (window up, tree with text), and then a row to appear (scrolling included). */
    static final long FIND_MS = 8_000;
    static final long POLL_MS = 250;
    /** Pace of the Build presses (TvSettings counts each click). */
    static final long BUILD_PACE_MS = 300;
    static final int BUILD_PRESSES = 7;
    static final long DEV_FLIP_MS = 3_000;
    /** USB debugging's confirmation dialog to appear after the switch. */
    static final long DIALOG_MS = 5_000;
    static final long ADB_FLIP_MS = 5_000;
    /** The prompt to appear and the link to connect after Allow. */
    static final long AUTHORIZE_MS = 30_000;
    /** Nothing listening on 5555 this long after USB debugging is on: that path is not available here. */
    static final long NO_PORT_MS = 12_000;
    /** After a row press opens the next page. */
    static final long HOP_SETTLE_MS = 700;
    static final long CHECKBOX_SETTLE_MS = 300;
    /** Look this long before scrolling a list for a row. */
    static final long SCROLL_AFTER_MS = 800;
    static final int MAX_SCROLLS = 10;
    /** Opens of a page's own intent before navigating from the main Settings list. */
    static final int INTENT_ATTEMPTS = 2;

    static final String BY_HAND_DEVELOPER = "Turn on Developer options by hand: Settings → Device Preferences → About → "
            + "press Build 7 times.";
    static final String BY_HAND_USB = "Turn on USB debugging by hand: Settings → Device Preferences → Developer options "
            + "→ USB debugging → OK.";
    public static final String BY_HAND_ACCESSIBILITY = "Turn on the accessibility service first: Settings → Device "
            + "Preferences → Accessibility → AskRemote → on.";

    private final FullAccessDevice device;
    private final LocalAdb link;
    private final Fingerprint fingerprint;
    private final Listener listener;
    private volatile boolean cancelled;
    private volatile Step step = Step.ACCESSIBILITY;
    private long deadline;
    /** The server's fingerprint, read at the start of the prompt step; for messages. */
    private String expected;

    public FullAccessSetup(FullAccessDevice device, LocalAdb link, Fingerprint fingerprint, Listener listener) {
        this.device = device;
        this.link = link;
        this.fingerprint = fingerprint;
        this.listener = listener;
    }

    /** Stops the run at its next look or wait. */
    public void cancel() {
        cancelled = true;
    }

    public Step step() {
        return step;
    }

    /** Runs every step on the caller's thread; never throws. */
    public Result run() {
        deadline = device.uptimeMs() + OVERALL_MS;
        Result r;
        try {
            r = steps();
        } catch (Stop s) {
            r = s.result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            r = new Result(Outcome.CANCELLED, step, "Setup was interrupted.");
        } catch (RuntimeException e) {
            r = new Result(Outcome.FAILED, step, "Setup failed unexpectedly (" + e.getClass().getSimpleName() + "). "
                    + byHand(step));
        }
        if (r.outcome != Outcome.PROMPT_LEFT_TO_USER) device.returnToApp();
        return r;
    }

    private Result steps() throws Stop, InterruptedException {
        step = Step.ACCESSIBILITY;
        if (link.status().connected()) return done("Full access is already on: the local ADB link is connected.");
        if (!device.accessibility()) throw fail(BY_HAND_ACCESSIBILITY);
        step = Step.DEVELOPER_OPTIONS;
        if (!device.developerOptionsEnabled()) developerOptions();
        step = Step.USB_DEBUGGING;
        if (!device.adbEnabled()) usbDebugging();
        step = Step.AUTHORIZE;
        authorize();
        return done("Full access is on: the server is connected to the TV's own ADB.");
    }

    private Result done(String message) {
        step = Step.DONE;
        listener.progress(Step.DONE, message);
        return new Result(Outcome.CONNECTED, Step.DONE, message);
    }

    // ---- Step 1: Developer options ----

    private void developerOptions() throws Stop, InterruptedException {
        listener.progress(step, "Turning on Developer options: opening About");
        Page about = openAndFind(FullAccessDevice.Page.DEVICE_INFO, FullAccessLabels.BUILD,
                FullAccessLabels.DEVICE_PREFERENCES, FullAccessLabels.ABOUT);
        listener.progress(step, "Turning on Developer options: pressing Build " + BUILD_PRESSES + " times");
        for (int i = 0; i < BUILD_PRESSES && !device.developerOptionsEnabled(); i++) {
            Found build = findOnPage(about, FullAccessLabels.BUILD);
            if (build == null) throw fail("The Build row went away after " + i + " presses. " + BY_HAND_DEVELOPER);
            if (!device.click(build.windowId, build.target.id)) {
                throw fail("The Build row could not be pressed. " + BY_HAND_DEVELOPER);
            }
            sleep(BUILD_PACE_MS);
        }
        if (!waitFor(device::developerOptionsEnabled, DEV_FLIP_MS, about)) {
            throw fail("Pressing Build " + BUILD_PRESSES + " times did not turn on Developer options (a restricted "
                    + "profile or a TV that needs something else). " + BY_HAND_DEVELOPER);
        }
    }

    // ---- Step 2: USB debugging ----

    private void usbDebugging() throws Stop, InterruptedException {
        listener.progress(step, "Turning on USB debugging: opening Developer options");
        Page dev = openAndFind(FullAccessDevice.Page.DEVELOPMENT, FullAccessLabels.USB_DEBUGGING,
                FullAccessLabels.DEVICE_PREFERENCES, FullAccessLabels.DEVELOPER_OPTIONS);
        Found row = findOnPage(dev, FullAccessLabels.USB_DEBUGGING);
        if (row == null) throw fail("The USB debugging row went away. " + BY_HAND_USB);
        if (checked(row.target)) {
            throw fail("USB debugging shows as on but the TV reports it off. " + BY_HAND_USB);
        }
        listener.progress(step, "Turning on USB debugging");
        if (!device.click(row.windowId, row.target.id)) throw fail("USB debugging could not be pressed. " + BY_HAND_USB);
        long until = device.uptimeMs() + DIALOG_MS;
        while (!device.adbEnabled()) {
            if (device.uptimeMs() > until) {
                throw fail("USB debugging's confirmation (\"Allow USB debugging?\", OK) did not appear. " + BY_HAND_USB);
            }
            UiScreen s = look(dev);
            Found ok = dialogOk(s, dev.pkg);
            if (ok != null) {
                listener.progress(step, "Confirming \"Allow USB debugging?\" in Settings");
                if (!device.click(ok.windowId, ok.target.id)) throw fail("OK could not be pressed. " + BY_HAND_USB);
                if (!waitFor(device::adbEnabled, ADB_FLIP_MS, dev)) {
                    throw fail("USB debugging did not turn on after OK. " + BY_HAND_USB);
                }
                return;
            }
            sleep(POLL_MS);
        }
    }

    /** OK in a Settings window that asks "Allow USB debugging?" (TvSettings' AdbDialog), or null. */
    static Found dialogOk(UiScreen s, String pkg) {
        for (UiScreen.Window w : s.windows) {
            if (w.root == null || (pkg != null && !pkg.equals(w.packageName))) continue;
            if (all(w, FullAccessLabels.ALLOW_USB_DEBUGGING_TITLE).isEmpty()) continue;
            List<Found> ok = all(w, FullAccessLabels.DIALOG_OK);
            if (!ok.isEmpty()) return ok.get(0);
        }
        return null;
    }

    // ---- Step 3: the prompt and the link ----

    private void authorize() throws Stop, InterruptedException {
        listener.progress(step, "Connecting to the TV's own ADB");
        try {
            expected = fingerprint.get();
        } catch (IOException e) {
            throw fail("The server's ADB key could not be read: " + e.getMessage() + ".");
        }
        link.retryNow();
        long until = Math.min(deadline, device.uptimeMs() + AUTHORIZE_MS);
        long unavailableSince = -1;
        boolean allowed = false;
        while (true) {
            LocalAdb.Status st = link.status();
            if (st.connected()) return;
            long now = device.uptimeMs();
            if (LocalAdb.UNAUTHORIZED.equals(st.state)) {
                throw fail(allowed ? "The TV closed the connection even after Allow. " + byHand(step)
                        : "The \"Allow USB debugging?\" prompt was denied or dismissed. Press Allow full access again, "
                                + "or " + lower(byHand(step)));
            }
            if (LocalAdb.UNAVAILABLE.equals(st.state)) {
                if (unavailableSince < 0) unavailableSince = now;
                if (now - unavailableSince >= NO_PORT_MS) {
                    throw fail("USB debugging is on, but nothing answers on the TV's ADB port 5555. This TV may need "
                            + "network debugging turned on as well (Developer options), or it only offers Android 11+ "
                            + "\"Wireless debugging\" with pairing, which this setup does not cover.");
                }
            } else {
                unavailableSince = -1;
            }
            if (LocalAdb.WAITING_FOR_USER.equals(st.state) && !allowed) {
                UiScreen.Window prompt = prompt(device.capture());
                if (prompt != null) {
                    accept(prompt);
                    allowed = true;
                    listener.progress(step, "Allowed the server's key; waiting for the connection");
                }
            }
            link.connectInBackground(); // a probe while waiting, a retry when the port was not up yet
            if (device.uptimeMs() > until) {
                throw fail(allowed ? "The key was allowed but the link did not connect yet; it keeps trying. Check "
                        + "the status above in a minute."
                        : "The \"Allow USB debugging?\" prompt did not appear (the screensaver may hide it). "
                                + byHand(step));
            }
            sleep(POLL_MS);
        }
    }

    /** The "Allow USB debugging?" prompt window (its title, or an Always-allow checkbox), or null. */
    static UiScreen.Window prompt(UiScreen s) {
        if (s == null) return null;
        for (UiScreen.Window w : s.windows) {
            if (w.root == null) continue;
            if (!all(w, FullAccessLabels.ALWAYS_ALLOW).isEmpty()) return w;
            if (!all(w, FullAccessLabels.ALLOW_USB_DEBUGGING_TITLE).isEmpty()
                    && !FullAccessLabels.fingerprints(allText(w.root)).isEmpty()) {
                return w;
            }
        }
        return null;
    }

    /**
     * Ticks "Always allow" and presses Allow, only after reading exactly one fingerprint in the prompt and finding
     * it equal to the server's; read again right before Allow. Anything else leaves the prompt untouched.
     */
    private void accept(UiScreen.Window prompt) throws Stop, InterruptedException {
        checkFingerprint(prompt);
        Found box = first(prompt, FullAccessLabels.ALWAYS_ALLOW);
        UiNode check = box == null ? null : checkable(prompt.root, box.match);
        if (check == null) throw leave("The prompt has no \"Always allow from this computer\" box this setup can read.");
        if (!check.checked) {
            if (!device.click(prompt.id, check.id)) throw leave("\"Always allow\" could not be ticked.");
            sleep(CHECKBOX_SETTLE_MS);
            prompt = sameWindow(device.capture(), prompt.id);
            if (prompt == null) throw leave("The prompt changed while ticking \"Always allow\".");
            checkFingerprint(prompt);
            box = first(prompt, FullAccessLabels.ALWAYS_ALLOW);
            check = box == null ? null : checkable(prompt.root, box.match);
            if (check == null || !check.checked) throw leave("\"Always allow\" did not stay ticked.");
        }
        Found allow = first(prompt, FullAccessLabels.ALLOW);
        if (allow == null) throw leave("The prompt's Allow button was not found.");
        if (!device.click(prompt.id, allow.target.id)) throw leave("Allow could not be pressed.");
    }

    private void checkFingerprint(UiScreen.Window prompt) throws Stop {
        List<String> shown = FullAccessLabels.fingerprints(allText(prompt.root));
        if (shown.size() != 1) {
            throw leave(shown.isEmpty() ? "The prompt's key fingerprint could not be read, so it was not accepted."
                    : "The prompt shows more than one fingerprint, so it was not accepted.");
        }
        if (!shown.get(0).equals(expected)) {
            throw leave("The prompt is for another key (fingerprint " + shown.get(0) + "), not the server's, so it was "
                    + "not accepted. Press Allow full access again afterwards.");
        }
    }

    private static UiScreen.Window sameWindow(UiScreen s, int id) {
        if (s == null) return null;
        for (UiScreen.Window w : s.windows) if (w.id == id && w.root != null) return w;
        return null;
    }

    // ---- Pages and rows ----

    /** A Settings page on screen: the package that shows it. */
    static final class Page {
        final String pkg;

        Page(String pkg) {
            this.pkg = pkg;
        }
    }

    /** A matched node in a window: the node that matched and the node to act on (its clickable row). */
    static final class Found {
        final int windowId;
        final UiNode match;
        final UiNode target;

        Found(int windowId, UiNode match, UiNode target) {
            this.windowId = windowId;
            this.match = match;
            this.target = target;
        }
    }

    /**
     * Opens the page by its intent (twice: a cold first start can be slow or show the list late) and waits for the
     * row; else opens the main Settings list and follows the path (a hop not on screen is skipped: TVs differ),
     * then waits for the row. The failure names the row and the pages tried.
     */
    private Page openAndFind(FullAccessDevice.Page intent, FullAccessLabels.Target row, FullAccessLabels.Target... path)
            throws Stop, InterruptedException {
        String pageName = intent == FullAccessDevice.Page.DEVICE_INFO ? "About" : "Developer options";
        for (int attempt = 0; attempt < INTENT_ATTEMPTS; attempt++) {
            String pkg = device.open(intent);
            if (pkg == null) break;
            Page p = new Page(pkg);
            listener.progress(step, "Looking for " + row.name + " on " + pageName);
            if (waitForPage(p) && waitFind(p, row, FIND_MS) != null) return p;
        }
        String main = device.open(FullAccessDevice.Page.SETTINGS);
        if (main == null) throw fail(notFound(row, pageName) + " and Settings could not be opened. " + byHand(step));
        Page p = new Page(main);
        if (!waitForPage(p)) throw fail(notFound(row, pageName) + " and Settings did not open. " + byHand(step));
        StringBuilder via = new StringBuilder("Settings");
        for (FullAccessLabels.Target hop : path) {
            if (findOnPage(p, row) != null) return p;
            Found h = waitFind(p, hop, FIND_MS / 2);
            if (h == null) continue;
            listener.progress(step, "Opening " + hop.name);
            if (!device.click(h.windowId, h.target.id)) throw fail(hop.name + " could not be opened. " + byHand(step));
            via.append(" → ").append(hop.name);
            sleep(HOP_SETTLE_MS);
            waitForPage(p);
        }
        if (waitFind(p, row, FIND_MS) == null) {
            throw fail(notFound(row, pageName) + ", nor via " + via + ". " + byHand(step));
        }
        return p;
    }

    private static String notFound(FullAccessLabels.Target row, String pageName) {
        return "The \"" + row.name + "\" row was not found on " + pageName;
    }

    /** Waits until the page's package is the active window's and its tree shows text; true when it does. */
    private boolean waitForPage(Page p) throws Stop, InterruptedException {
        long until = device.uptimeMs() + FIND_MS;
        while (device.uptimeMs() <= until) {
            UiScreen s = capture();
            UiScreen.Window w = active(s);
            if (w != null && p.pkg.equals(w.packageName) && hasText(w.root)) return true;
            sleep(POLL_MS);
        }
        return false;
    }

    private static boolean hasText(UiNode n) {
        if (n == null) return false;
        if (n.visible && n.text != null && !n.text.trim().isEmpty()) return true;
        for (UiNode c : n.children) if (hasText(c)) return true;
        return false;
    }

    /**
     * Looks for the row, scrolling forward when it is not on screen: every scrollable list in the page's windows,
     * the focused one first, until one moves. A look with nothing to scroll (the tree still filling) does not end
     * scrolling; at most {@link #MAX_SCROLLS} attempts.
     */
    private Found waitFind(Page p, FullAccessLabels.Target row, long ms) throws Stop, InterruptedException {
        long start = device.uptimeMs();
        int attempts = 0;
        while (device.uptimeMs() - start <= ms) {
            UiScreen s = look(p);
            Found f = find(s, p.pkg, row);
            if (f != null) return f;
            if (device.uptimeMs() - start >= SCROLL_AFTER_MS && attempts < MAX_SCROLLS) {
                attempts++;
                scrollOnce(s, p.pkg);
            }
            sleep(POLL_MS);
        }
        return null;
    }

    /** Scrolls the first list of the page that moves; false when none did. */
    private boolean scrollOnce(UiScreen s, String pkg) {
        for (UiScreen.Window w : s.windows) {
            if (w.root == null || !pkg.equals(w.packageName)) continue;
            for (UiNode list : scrollables(w)) {
                if (device.scrollForward(w.id, list.id)) return true;
            }
        }
        return false;
    }

    /** One look for the row on the page (no wait). */
    private Found findOnPage(Page p, FullAccessLabels.Target row) throws Stop, InterruptedException {
        return find(look(p), p.pkg, row);
    }

    /** A fresh capture checked for things that must stop the setup. */
    private UiScreen look(Page p) throws Stop, InterruptedException {
        UiScreen s = capture();
        UiScreen.Window w = active(s);
        if (w == null || w.root == null) return s;
        if (hasSecretField(w.root)) {
            throw fail("A PIN or password prompt appeared, so setup stopped. " + byHand(step));
        }
        if (w.packageName != null && !w.packageName.equals(p.pkg)) {
            throw fail("Another screen came up (" + w.packageName + "), so setup stopped. " + byHand(step));
        }
        return s;
    }

    private UiScreen capture() throws Stop, InterruptedException {
        checkRunning();
        UiScreen s = device.capture();
        if (s == null) throw fail("The accessibility service went off. " + BY_HAND_ACCESSIBILITY);
        return s;
    }

    /** The row on the page's windows; for Build, the row that shows the build string, else the last match. */
    private Found find(UiScreen s, String pkg, FullAccessLabels.Target row) {
        List<Found> hits = new ArrayList<>();
        for (UiScreen.Window w : s.windows) {
            if (w.root == null || (pkg != null && !pkg.equals(w.packageName))) continue;
            hits.addAll(all(w, row));
        }
        if (hits.isEmpty()) return null;
        if (row != FullAccessLabels.BUILD) return hits.get(0);
        String display = device.buildDisplay();
        if (display != null && !display.isEmpty()) {
            for (Found f : hits) if (allText(f.target).contains(display)) return f;
        }
        return hits.get(hits.size() - 1);
    }

    /** Matches in the window, view-id matches first, then labels; each with its clickable row. */
    static List<Found> all(UiScreen.Window w, FullAccessLabels.Target t) {
        List<Found> byId = new ArrayList<>();
        List<Found> byLabel = new ArrayList<>();
        collect(w, w.root, new ArrayList<UiNode>(), t, byId, byLabel);
        byId.addAll(byLabel);
        return byId;
    }

    private static Found first(UiScreen.Window w, FullAccessLabels.Target t) {
        List<Found> l = all(w, t);
        return l.isEmpty() ? null : l.get(0);
    }

    private static void collect(UiScreen.Window w, UiNode n, List<UiNode> up, FullAccessLabels.Target t,
            List<Found> byId, List<Found> byLabel) {
        if (n == null || !n.visible) return;
        boolean id = t.idMatches(n);
        if (id || t.labelMatches(n)) {
            UiNode target = n;
            if (!clickable(n)) {
                for (int i = up.size() - 1; i >= 0; i--) {
                    if (clickable(up.get(i))) {
                        target = up.get(i);
                        break;
                    }
                }
            }
            (id ? byId : byLabel).add(new Found(w.id, n, target));
        }
        up.add(n);
        for (UiNode c : n.children) collect(w, c, up, t, byId, byLabel);
        up.remove(up.size() - 1);
    }

    private static boolean clickable(UiNode n) {
        return n.enabled && (n.clickable || n.has(UiNode.ACT_CLICK));
    }

    /** The checkable node for a matched checkbox label: itself, a descendant, else an ancestor. */
    private static UiNode checkable(UiNode root, UiNode match) {
        if (match.checkable) return match;
        UiNode down = firstCheckable(match);
        if (down != null) return down;
        List<UiNode> path = new ArrayList<>();
        if (!pathTo(root, match, path)) return null;
        for (int i = path.size() - 1; i >= 0; i--) if (path.get(i).checkable) return path.get(i);
        return null;
    }

    private static UiNode firstCheckable(UiNode n) {
        for (UiNode c : n.children) {
            if (c.checkable) return c;
            UiNode d = firstCheckable(c);
            if (d != null) return d;
        }
        return null;
    }

    private static boolean pathTo(UiNode n, UiNode target, List<UiNode> path) {
        path.add(n);
        if (n == target) return true;
        for (UiNode c : n.children) if (pathTo(c, target, path)) return true;
        path.remove(path.size() - 1);
        return false;
    }

    /** A switch in the row is on. */
    private static boolean checked(UiNode row) {
        if (row.checkable) return row.checked;
        UiNode c = firstCheckable(row);
        return c != null && c.checked;
    }

    /** The window with input focus, else the active one, else the top app window. */
    static UiScreen.Window active(UiScreen s) {
        if (s == null) return null;
        for (UiScreen.Window w : s.windows) if (w.focused && !"ime".equals(w.type)) return w;
        for (UiScreen.Window w : s.windows) if (w.active) return w;
        for (UiScreen.Window w : s.windows) if ("app".equals(w.type)) return w;
        return null;
    }

    /** Lists that can scroll forward: the focused node's scrollable ancestors first, then the rest, largest first. */
    static List<UiNode> scrollables(UiScreen.Window w) {
        List<UiNode> out = new ArrayList<>();
        if (w == null || w.root == null) return out;
        List<UiNode> path = new ArrayList<>();
        UiNode focused = focusedNode(w.root);
        if (focused != null && pathTo(w.root, focused, path)) {
            for (int i = path.size() - 1; i >= 0; i--) {
                if (path.get(i).has(UiNode.ACT_SCROLL_FORWARD)) out.add(path.get(i));
            }
        }
        List<UiNode> rest = new ArrayList<>();
        allScrollables(w.root, rest);
        rest.sort((a, b) -> Long.compare((long) b.width() * b.height(), (long) a.width() * a.height()));
        for (UiNode n : rest) if (!out.contains(n)) out.add(n);
        return out;
    }

    private static UiNode focusedNode(UiNode n) {
        if (n.focused) return n;
        for (UiNode c : n.children) {
            UiNode f = focusedNode(c);
            if (f != null) return f;
        }
        return null;
    }

    private static void allScrollables(UiNode n, List<UiNode> out) {
        if (n.visible && n.has(UiNode.ACT_SCROLL_FORWARD)) out.add(n);
        for (UiNode c : n.children) allScrollables(c, out);
    }

    private static boolean hasSecretField(UiNode n) {
        if (n.editable && n.isSensitive()) return true;
        for (UiNode c : n.children) if (hasSecretField(c)) return true;
        return false;
    }

    /** Text and descriptions of the subtree, one per line. */
    static String allText(UiNode n) {
        StringBuilder sb = new StringBuilder();
        appendText(n, sb);
        return sb.toString();
    }

    private static void appendText(UiNode n, StringBuilder sb) {
        if (n == null) return;
        if (n.text != null) sb.append(n.text).append('\n');
        if (n.contentDesc != null) sb.append(n.contentDesc).append('\n');
        for (UiNode c : n.children) appendText(c, sb);
    }

    // ---- Waiting, stopping ----

    interface Condition {
        boolean met();
    }

    /** Polls the condition until ms pass, checking the page each time; true when met. */
    private boolean waitFor(Condition c, long ms, Page page) throws Stop, InterruptedException {
        long until = device.uptimeMs() + ms;
        while (true) {
            if (c.met()) return true;
            if (device.uptimeMs() > until) return false;
            look(page);
            sleep(POLL_MS);
        }
    }

    private void sleep(long ms) throws Stop, InterruptedException {
        checkRunning();
        device.sleep(ms);
        checkRunning();
    }

    private void checkRunning() throws Stop {
        if (cancelled) throw new Stop(new Result(Outcome.CANCELLED, step, "Setup was cancelled. " + byHand(step)));
        if (device.uptimeMs() > deadline) {
            throw fail("Setup took over " + OVERALL_MS / 1000 + " s and stopped. " + byHand(step));
        }
    }

    private String byHand(Step s) {
        switch (s) {
            case ACCESSIBILITY:
                return BY_HAND_ACCESSIBILITY;
            case DEVELOPER_OPTIONS:
                return BY_HAND_DEVELOPER;
            case USB_DEBUGGING:
                return BY_HAND_USB;
            case AUTHORIZE:
                return "When \"Allow USB debugging?\" shows the server's key"
                        + (expected == null ? "" : " (fingerprint " + expected + ")")
                        + ", tick \"Always allow from this computer\" and press Allow.";
            default:
                return "";
        }
    }

    private static String lower(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private Stop fail(String message) {
        return new Stop(new Result(Outcome.FAILED, step, message));
    }

    private Stop leave(String message) {
        return new Stop(new Result(Outcome.PROMPT_LEFT_TO_USER, step, message + " The prompt is still on screen: "
                + "decide it yourself."));
    }

    /** Ends the run with a result. */
    static final class Stop extends Exception {
        private static final long serialVersionUID = 1L;
        final transient Result result;

        Stop(Result result) {
            super(result.message, null, false, false);
            this.result = result;
        }
    }
}
