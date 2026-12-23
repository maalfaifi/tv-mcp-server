package app.androidtv.mcpserver.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import app.androidtv.mcpserver.core.HomePage.Focus;
import app.androidtv.mcpserver.core.HomePage.Role;
import app.androidtv.mcpserver.core.HomePage.Sign;
import app.androidtv.mcpserver.core.relay.RelayHttp;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayStatus;
import app.androidtv.mcpserver.core.relay.RelayStore;
import app.androidtv.mcpserver.core.relay.WebSocketClient;

/** What the server's own screen says and does, against a real RelayLink with a scripted relay. */
public class HomePageTest {
    private static final long NOW = 100_000;
    private static final WebSocketClient.Dialer NO_NETWORK = (host, port, tls, timeoutMs) -> {
        throw new IOException("no network");
    };

    private final FakeRelayHttp http = new FakeRelayHttp();
    private final File dir;
    private final RelayStore store;
    private final HomePage page = new HomePage(true);

    public HomePageTest() throws Exception {
        dir = Files.createTempDirectory("tvmcp-homepage").toFile();
        dir.deleteOnExit();
        store = new RelayStore(dir, RelayStore.Cipher.NONE);
    }

    private static void forever() throws InterruptedException {
        new CountDownLatch(1).await();
    }

    /** Network I/O that does not end until the link stops. */
    private static <R> R hang() throws IOException {
        try {
            forever();
        } catch (InterruptedException e) {
            // Stopped.
        }
        throw new IOException("stopped");
    }

    /** Never retries: its first pause lasts. */
    private RelayLink link(String url, RelayHttp relayHttp, WebSocketClient.Dialer dialer) {
        RelayLink.Options o = new RelayLink.Options();
        o.dialer = dialer;
        o.sleeper = ms -> forever();
        return new RelayLink(url, store, relayHttp, rpc -> null, Json.obj(), o, Log.NONE);
    }

    private RelayLink link() {
        return link("https://relay.test", http, NO_NETWORK);
    }

    private RelayLink paired(boolean on, WebSocketClient.Dialer dialer) throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        store.setEnabled(on);
        RelayLink link = link("https://relay.test", http, dialer);
        link.startIfEnabled();
        return link;
    }

    private RelayLink off() throws Exception {
        return paired(false, NO_NETWORK);
    }

    private RelayLink offline() throws Exception {
        RelayLink link = paired(true, NO_NETWORK);
        await(link, s -> s.state == RelayStatus.State.OFFLINE);
        return link;
    }

    private static void await(RelayLink link, Predicate<RelayStatus> condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.test(link.status())) {
            if (System.nanoTime() > deadline) throw new AssertionError("timed out: " + link.status().text());
            Thread.sleep(2);
        }
    }

    private HomePage.Remote look(RelayLink link) {
        return page.remote(link, NOW);
    }

    private static void pill(Sign sign, String text, HomePage.Pill p) {
        T.eq(sign, p.sign);
        T.eq(text, p.text);
    }

    private static void button(Role role, String text, HomePage.Button b) {
        T.eq(role, b.role);
        T.eq(text, b.text);
    }

    // Local network and options.

    public void testOptionsStartOpenOnlyWithoutARelay() {
        HomePage local = new HomePage(false);
        T.eq(true, local.optionsOpen());
        T.eq("Fewer options", local.optionsButton());
        T.eq(Focus.REFRESH, local.firstFocus());
        T.eq(false, page.optionsOpen());
        T.eq("More options", page.optionsButton());
        T.eq(Focus.MORE, page.firstFocus());
        page.toggleOptions();
        T.eq(true, page.optionsOpen());
        pill(Sign.READY, "On your local network", local.localPill(true));
        pill(Sign.OFF, "Server not running", local.localPill(false));
    }

    public void testServerStatus() {
        T.eq("Running", page.serverStatus(true, null, "10.0.0.2", null));
        T.eq("Stopped (no network) · ADB off", page.serverStatus(false, null, null, "ADB off"));
        T.eq("Failed: port in use", page.serverStatus(false, "port in use", "10.0.0.2", null));
        T.eq("Stop server", page.serverButton(true));
        T.eq("Start server", page.serverButton(false));
    }

    public void testNewTokenNeedsASecondPressWithinFiveSeconds() throws Exception {
        String token = Secrets.token(dir);
        button(Role.RISKY, "New token", page.tokenButton(NOW));
        T.eq(false, page.newToken(dir, NOW));
        button(Role.ARMED, "Press again: all clients lose access", page.tokenButton(NOW + 5000));
        button(Role.RISKY, "New token", page.tokenButton(NOW + 5001));
        T.eq(false, page.newToken(dir, NOW + 5001));
        T.eq(token, Secrets.token(dir));
        T.eq(true, page.newToken(dir, NOW + 10_001));
        T.check(!token.equals(Secrets.token(dir)), "replaced");
        button(Role.RISKY, "New token", page.tokenButton(NOW + 10_001));
        T.eq("Running\nNew token created. Register every client again.",
                page.serverStatus(true, null, "10.0.0.2", null));
        page.newToken(dir, NOW + 20_000);
        T.eq("Running", page.serverStatus(true, null, "10.0.0.2", null));
    }

    // Accessibility and the platform's setup.

    public void testAccessibilityNoteScrollsOnceAndLeavesWhenOn() {
        HomePage.Accessibility a = page.accessibility(false, false);
        T.eq(true, a.button);
        T.eq(null, a.note);
        page.accessibilityOpened(null);
        a = page.accessibility(false, true);
        T.eq("Turn on AskRemote under Accessibility. Already on? Turn it off, then on. Not listed? Choose it under "
                + "Accessibility shortcut, then hold Down and Back.", a.note);
        T.eq(true, a.newNote);
        T.eq(null, a.focus);
        T.eq(false, page.accessibility(false, true).newNote);
        page.accessibilityOpened("No such page.");
        a = page.accessibility(false, true);
        T.check(a.note.startsWith("No such page.\nTurn on AskRemote"), a.note);
        T.eq(true, a.newNote);
        a = page.accessibility(true, true);
        T.eq(false, a.button);
        T.eq(null, a.note);
        T.eq(Focus.MORE, a.focus);
        T.eq(null, page.accessibility(true, false).focus);
    }

    public void testSetupNoteLastsUntilThePageOpensOrCloses() {
        page.showSetup(true);
        T.eq(true, page.setupOpen());
        T.eq("Why", page.setupText("Why"));
        page.setupOpened("Could not open it");
        T.eq("Why\nCould not open it", page.setupText("Why"));
        page.showSetup(false);
        T.eq(false, page.setupOpen());
        T.eq("Why", page.setupText("Why"));
    }

    // Remote control.

    public void testServerNotRunning() {
        HomePage.Remote r = look(null);
        pill(Sign.OFF, "Server not running", r.pill);
        T.eq(false, r.pairing);
        T.eq("Server not running", r.title);
        T.eq("Remote control needs it: More options, then Start server.", r.detail);
        T.eq(null, r.button);
        T.eq(false, r.paired);
        T.eq(null, page.remoteFocus(r, true));
    }

    public void testPairingStartsByItselfOncePerScreen() throws Exception {
        RelayLink link = link(); // the relay does not answer: the code ends
        HomePage.Remote r = look(link);
        T.eq(true, r.pairing);
        await(link, s -> s.state == RelayStatus.State.NOT_PAIRED);
        r = look(link);
        T.eq(1L, http.count("/tv/init"));
        pill(Sign.OFF, "Not paired", r.pill);
        T.eq("····-", r.codeHead);
        T.eq("····", r.codeTail);
        T.eq(null, r.qr);
        T.eq(link.status().text() + ". Press New code for a code.", r.detail);
        button(Role.MAIN, "New code", r.button);
        page.remotePressed(link);
        await(link, s -> s.state == RelayStatus.State.NOT_PAIRED);
        T.eq(2L, http.count("/tv/init"));
    }

    public void testGettingACode() {
        HomePage.Remote r = look(link("https://relay.test", (path, body, bearer) -> hang(), NO_NETWORK));
        pill(Sign.WAITING, "Getting a code", r.pill);
        T.eq("····", r.codeTail);
        T.eq("Pairing: getting a code", r.detail);
    }

    public void testShowsTheCodeWithItsLastFourLettersApart() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 1));
        RelayLink link = link();
        look(link);
        await(link, s -> s.code != null);
        HomePage.Remote r = look(link);
        pill(Sign.WAITING, "Waiting for your phone", r.pill);
        T.eq("BCDF-", r.codeHead);
        T.eq("GHJK", r.codeTail);
        T.eq("https://relay.test/pair?code=BCDFGHJK", r.qr);
        T.eq("Or open relay.test/pair and type the whole code.", r.detail);
        button(Role.MAIN, "New code", r.button);
        T.eq(false, r.paired);
        T.eq(Focus.REMOTE, page.remoteFocus(r, false));
        T.eq(null, page.remoteFocus(r, true));
    }

    public void testRemoteControlOff() throws Exception {
        RelayLink link = off();
        HomePage.Remote r = look(link);
        T.eq(0L, http.count("/tv/init"));
        T.eq(false, r.pairing);
        T.eq(true, r.paired);
        pill(Sign.OFF, "Remote control off", r.pill);
        T.eq("Remote control is off", r.title);
        T.eq("Off (paired as Living Room)", r.detail);
        button(Role.MAIN, "Turn on remote control", r.button);
        T.eq(Focus.REMOTE, page.remoteFocus(r, false));
    }

    public void testConnecting() throws Exception {
        RelayLink link = paired(true, (host, port, tls, timeoutMs) -> hang());
        await(link, s -> s.state == RelayStatus.State.CONNECTING);
        HomePage.Remote r = look(link);
        pill(Sign.WAITING, "Connecting", r.pill);
        T.eq("Connecting\u2026", r.title);
        T.eq("Connecting as Living Room", r.detail);
        button(Role.PLAIN, "Turn off remote control", r.button);
    }

    public void testOfflineOffersToTurnOffWithoutFocusingIt() throws Exception {
        RelayLink link = offline();
        HomePage.Remote r = look(link);
        pill(Sign.PROBLEM, "Offline", r.pill);
        T.eq("Living Room is offline", r.title);
        T.eq("Offline: cannot reach the relay (IOException)", r.detail);
        button(Role.PLAIN, "Turn off remote control", r.button);
        page.accessibility(false, false);
        T.eq(Focus.ACCESSIBILITY, page.remoteFocus(r, false));

        HomePage again = new HomePage(true);
        again.accessibility(true, false);
        T.eq(Focus.MORE, again.remoteFocus(again.remote(link, NOW), false));
    }

    public void testConnected() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        store.setEnabled(true);
        FakeWsServer relay = new FakeWsServer();
        RelayLink link = link(relay.url("http"), http, WebSocketClient.dialer((host, session) -> false));
        link.startIfEnabled();
        relay.accept().upgrade();
        await(link, s -> s.state == RelayStatus.State.CONNECTED);
        HomePage.Remote r = look(link);
        link.stop();
        pill(Sign.READY, "Ready", r.pill);
        T.eq("Living Room is ready", r.title);
        T.eq("Connected as Living Room (Sam)", r.detail);
        button(Role.PLAIN, "Turn off remote control", r.button);
    }

    public void testMainButtonTurnsAPairedTvOnAndOff() throws Exception {
        RelayLink link = off();
        page.remotePressed(link);
        T.eq(true, store.enabled());
        await(link, s -> s.state == RelayStatus.State.OFFLINE);
        page.remotePressed(link);
        T.eq(false, store.enabled());
        T.eq(RelayStatus.State.OFF, link.status().state);
    }

    public void testFocusFollowsPairingOnlyFromTheMainButton() throws Exception {
        RelayLink link = off();
        page.remoteFocus(look(null), false);
        T.eq(Focus.REMOTE, page.remoteFocus(look(link), false));
        link.unpair();
        T.eq(null, page.remoteFocus(look(link), false)); // the focus is elsewhere: it stays
        store.saveCredentials(FakeRelayHttp.credentials());
        link.stop();
        T.eq(Focus.REMOTE, page.remoteFocus(look(link), true));
        T.eq(null, page.remoteFocus(look(link), true));
    }

    public void testFocusWaitsWhileTheSetupPageIsOpen() throws Exception {
        RelayLink link = off();
        page.showSetup(true);
        T.eq(null, page.remoteFocus(look(link), false));
        page.showSetup(false);
        T.eq(Focus.REMOTE, page.remoteFocus(look(link), false));
    }

    public void testUnpairNeedsASecondPressWithinFiveSeconds() throws Exception {
        RelayLink link = off();
        button(Role.RISKY, "Unpair", page.remote(link, NOW).unpair);
        T.eq(false, page.unpairPressed(NOW));
        button(Role.ARMED, "Press again: unpair this TV", page.remote(link, NOW + 5000).unpair);
        button(Role.RISKY, "Unpair", page.remote(link, NOW + 5001).unpair);
        T.eq(true, page.unpairPressed(NOW + 5000));
        page.unpair(link);
        HomePage.Remote r = page.remote(link, NOW + 5000);
        T.eq(false, r.paired);
        T.eq("Not paired. Press New code for a code.\nUnpaired. Press New code to pair again.", r.detail);
        button(Role.RISKY, "Unpair", r.unpair);
        T.eq(0L, http.count("/tv/init")); // the look at a paired TV used up the one by itself
    }

    // The link's state is not what is stored: it changed between the look and the press, or storage failed.

    public void testNewCodeOnAPairedTvShowsThePairing() throws Exception {
        RelayLink link = link();
        store.saveCredentials(FakeRelayHttp.credentials());
        page.remotePressed(link);
        T.eq(RelayStatus.State.OFF, link.status().state);
        button(Role.MAIN, "Turn on remote control", look(link).button);
    }

    public void testOffersOnlyANewerVersion() {
        page.released("0.4.1", "0.4.1");
        T.eq(null, page.updateButton());
        page.released("0.4.0", "0.4.1");
        T.eq(null, page.updateButton());
        page.released(null, "0.4.1");
        T.eq(null, page.updateButton());
        page.released("0.4.2", "0.4.1");
        button(Role.PLAIN, "\uD83D\uDD04 Update to 0.4.2", page.updateButton());
        page.released(null, "0.4.1"); // a later look that got no answer
        button(Role.PLAIN, "\uD83D\uDD04 Update to 0.4.2", page.updateButton());
    }

    public void testUpdateWithoutTheDownloaderSaysWhatToDo() {
        page.updatePressed("https://relay.test/apk", false);
        T.eq("To update, install the Downloader app on this TV, then enter relay.test/apk in it.", page.updateNote());
        page.updatePressed("https://relay.test/apk", true);
        T.eq(null, page.updateNote());
    }

    public void testNewCodeRightAfterPairingConnects() throws Exception {
        RelayLink link = link();
        store.saveCredentials(FakeRelayHttp.credentials());
        store.setEnabled(true);
        page.remotePressed(link);
        await(link, s -> s.state == RelayStatus.State.OFFLINE); // tried to connect
        T.eq(true, store.enabled());
        link.stop();
    }

    public void testTurnOffWorksWithoutCredentials() throws Exception {
        RelayLink link = offline();
        store.deleteCredentials();
        page.remotePressed(link);
        T.eq(RelayStatus.State.NOT_PAIRED, link.status().state);
        T.eq(false, store.enabled());
        button(Role.MAIN, "New code", look(link).button);
        link.stop();
    }

    public void testTurnOnWithoutCredentialsShowsNotPaired() throws Exception {
        RelayLink link = off();
        store.deleteCredentials();
        page.remotePressed(link);
        T.eq(RelayStatus.State.NOT_PAIRED, link.status().state);
        T.eq(false, store.enabled());
    }

    public void testPairingByItselfOnAPairedTvShowsThePairing() throws Exception {
        RelayLink link = link();
        store.saveCredentials(FakeRelayHttp.credentials());
        button(Role.MAIN, "Turn on remote control", look(link).button);
    }
}
