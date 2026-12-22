package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.T;

/** The server's own screen and USB debugging: when it connects (and so may show the TV's prompt), and what it says. */
public class AdbSetupTest {
    /** Counts the requests that skip a refusal's back-off. */
    private static final class Link implements LocalAdb {
        String state = UNAVAILABLE;
        int connects;
        int retries;

        @Override public Status status() { return new Status(state, "x"); }
        @Override public void connectInBackground() { connects++; }
        @Override public void retryNow() { retries++; }
        @Override public byte[] run(String service, long timeoutMs, int maxBytes) { throw new AssertionError(); }
        @Override public Pipe open(String service, long timeoutMs) { throw new AssertionError(); }
    }

    private final Link link = new Link();

    private AdbSetup setup(boolean offered) {
        AdbSetup s = new AdbSetup(offered);
        s.use(link);
        s.visit();
        return s;
    }

    public void testNeverConnectsWithUsbDebuggingOff() {
        AdbSetup s = setup(true);
        s.asked();
        for (int i = 0; i < 5; i++) s.refresh(false);
        T.eq(0, link.connects + link.retries);
        T.eq(true, s.needed());
    }

    public void testComingBackWithUsbDebuggingOnBringsUpThePrompt() {
        AdbSetup s = setup(true);
        s.refresh(false);
        link.state = LocalAdb.UNAUTHORIZED; // refused earlier: only the owner's own request skips the wait
        s.asked();
        s.visit();
        s.refresh(true);
        T.eq(1, link.retries);
        s.visit();
        s.refresh(true);
        T.eq(1, link.retries);
    }

    public void testTriesUntilTheLinkHasItsAnswer() {
        AdbSetup s = setup(true);
        for (String state : new String[] {LocalAdb.UNAVAILABLE, LocalAdb.CONNECTING, LocalAdb.WAITING_FOR_USER}) {
            link.state = state; // the port opens late; while waiting, this only looks whether the owner allowed it
            int before = link.connects;
            s.refresh(true);
            T.eq(before + 1, link.connects);
        }
        link.state = LocalAdb.UNAUTHORIZED;
        s.refresh(true);
        int answered = link.connects;
        for (int i = 0; i < 100; i++) s.refresh(true);
        T.eq(answered, link.connects); // refused: not asked again while the screen stays open
        s.visit();
        s.refresh(true);
        T.eq(answered + 1, link.connects);
    }

    public void testNeededUntilConnectedWithoutFlicker() {
        AdbSetup s = setup(true);
        link.state = LocalAdb.CONNECTING;
        s.refresh(true);
        T.eq(false, s.needed()); // an earlier setup is likely about to work
        link.state = LocalAdb.UNAVAILABLE;
        s.refresh(true);
        T.eq(true, s.needed());
        link.state = LocalAdb.CONNECTING;
        s.refresh(true);
        T.eq(true, s.needed());
        link.state = LocalAdb.CONNECTED;
        s.refresh(true);
        T.eq(false, s.needed());
        T.eq("Local ADB: connected", s.status());
        s.use(null);
        s.refresh(true);
        T.eq(false, s.needed());
        T.eq(null, s.status());
    }

    public void testNotOfferedMeansNoButtonAndNoPrompt() {
        AdbSetup s = setup(false);
        s.refresh(true);
        T.eq(false, s.needed());
        T.eq(0, link.connects + link.retries);
        link.state = LocalAdb.CONNECTED;
        T.eq("Local ADB: connected", s.status()); // an existing link still shows
    }

    public void testSaysOnlyWhatIsLeft() {
        String all = AdbSetup.explanation(false, false);
        T.contains(all, "1. In About, press Build 7 times");
        T.contains(all, "3. Come back here.");
        String usb = AdbSetup.explanation(true, false);
        T.contains(usb, "1. In Developer options, turn on USB debugging");
        T.check(!usb.contains("Build"), usb);
        String allow = AdbSetup.explanation(true, true);
        T.contains(allow, "Always allow");
        T.contains(allow, "network debugging");
        T.check(!allow.contains("Build"), allow);
    }
}
