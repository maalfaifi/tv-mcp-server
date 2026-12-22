package app.androidtv.mcpserver.core.legacy;

/**
 * What the server's own screen says and does about USB debugging: the owner turns it on by hand, this explains how
 * and then brings up the link. Used from the main thread, except {@link #use}.
 */
public final class AdbSetup {
    private static final String ADDS =
            "every remote key, seeking, playback details and, before Android 11, screenshots";

    /** The running server's link, or null while it is stopped. */
    private volatile LocalAdb link;
    /** Whether this TV is offered the setup; an existing link works either way. */
    public final boolean offered;
    /** The link has its answer for this visit to the screen: no more tries, which could repeat the prompt. */
    private boolean done;
    /** The owner went to Settings from here, so asking the TV again is their wish. */
    private boolean asked;

    public AdbSetup(boolean offered) {
        this.offered = offered;
    }

    /** The link to set up; null when the server stops. */
    public void use(LocalAdb link) {
        this.link = link;
    }

    /** For the server's status line, or null while the server is stopped. */
    public String status() {
        LocalAdb l = link;
        return l == null ? null : "Local ADB: " + l.status().state;
    }

    /** The screen comes to the front. */
    public void visit() {
        done = false;
    }

    /** The owner goes to Settings to turn USB debugging on. */
    public void asked() {
        asked = true;
    }

    /**
     * Once a second while the screen is in front. With USB debugging on it connects the link, which shows "Allow USB
     * debugging?" when the key is new; with it off, or on a TV that is not offered this, it never does.
     */
    public void refresh(boolean usbDebugging) {
        LocalAdb l = link;
        if (l == null || !offered || !usbDebugging || done) return;
        if (asked) l.retryNow(); // skips the wait after an earlier refusal
        else l.connectInBackground();
        asked = false;
        String state = l.status().state;
        done = LocalAdb.CONNECTED.equals(state) || LocalAdb.UNAUTHORIZED.equals(state);
    }

    /** What it is for and what is left to do by hand, or that it is connected. */
    public String explanation(boolean developerOptions, boolean usbDebugging) {
        LocalAdb l = link;
        if (l != null && l.status().connected()) {
            return "Connected. Your AI has " + ADDS + ".\nTo stop, turn USB debugging off in Developer options.";
        }
        if (usbDebugging && l == null) return "USB debugging is on. Start the server to connect.";
        String allow = "At “Allow USB debugging?” tick “Always allow”, then press Allow.";
        if (usbDebugging) {
            return "USB debugging is on. " + allow + "\nNo question? Turn on network debugging too, if Developer "
                    + "options lists it, then come back here.";
        }
        String build = "In About, press Build 7 times to unlock Developer options.";
        String usb = "In Developer options, turn on USB debugging.";
        String back = "Come back here. " + allow;
        return "Optional: adds " + ADDS + ".\n"
                + (developerOptions ? "1. " + usb + "\n2. " + back : "1. " + build + "\n2. " + usb + "\n3. " + back);
    }
}
