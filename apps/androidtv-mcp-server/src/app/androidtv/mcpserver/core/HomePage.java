package app.androidtv.mcpserver.core;

import java.io.File;
import java.io.IOException;

import app.androidtv.mcpserver.core.relay.AppRelease;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayPairing;
import app.androidtv.mcpserver.core.relay.RelayStatus;

/**
 * Everything the server's own screen decides: which panel, its words, what its buttons do and where the focus goes. The
 * activity draws what this says and forwards presses. One instance per opened screen; used on the main thread, except
 * {@link #unpair}.
 */
public final class HomePage {
    /** The second press of a risky button must come within this. */
    static final long CONFIRM_MS = 5000;
    /** What the website asks for after a scan (relay pages/pair.ts). */
    private static final int CODE_TAIL = 4;
    private static final String TURN_ON_ACCESSIBILITY = "Turn on AskRemote under Accessibility. Already on? Turn it "
            + "off, then on. Not listed? Choose it under Accessibility shortcut, then hold Down and Back.";

    /** A state's shape. */
    public enum Sign { READY, WAITING, OFF, PROBLEM }

    /** What a button is for. */
    public enum Role {
        MAIN, PLAIN,
        /** Takes access away. */
        RISKY,
        /** A risky button waiting for its second press. */
        ARMED
    }

    /** A button to move the focus to. */
    public enum Focus { REMOTE, ACCESSIBILITY, MORE, REFRESH }

    public static final class Button {
        public final String text;
        public final Role role;

        private Button(String text, Role role) {
            this.text = text;
            this.role = role;
        }
    }

    /** The status in the header. */
    public static final class Pill {
        public final Sign sign;
        public final String text;

        private Pill(Sign sign, String text) {
            this.sign = sign;
            this.text = text;
        }
    }

    /** A risky button: its first press arms it, a second one in time counts. */
    private static final class Risky {
        private final String text;
        private final String armedText;
        /** Uptime until which a press counts; 0 when not armed. */
        private long armedUntil;

        Risky(String text, String armedText) {
            this.text = text;
            this.armedText = armedText;
        }

        /** True for the press that counts. */
        boolean press(long now) {
            boolean counts = now <= armedUntil;
            armedUntil = counts ? 0 : now + CONFIRM_MS;
            return counts;
        }

        Button button(long now) {
            return now <= armedUntil ? new Button(armedText, Role.ARMED) : new Button(text, Role.RISKY);
        }
    }

    /** Whether there is a relay: without one, no remote control. */
    private final boolean relay;
    private boolean optionsOpen;
    private boolean setupOpen;
    /** Why the setup's Settings page did not open, or null. */
    private String setupNote;
    private boolean accessibilityOn;
    /** What to do in Settings, after the accessibility button opened it. */
    private String accessibilityNote;
    private String shownNote;
    private volatile String remoteNote;
    /** Pairing starts by itself at most once per screen. */
    private boolean autoPairTried;
    /** Whether the TV was paired at the last look, to move the focus when that changes; null until known. */
    private Boolean shownPaired;
    private String tokenNote;
    /** The version to update to, or null. */
    private String update;
    private String updateNote;
    private final Risky newToken = new Risky("New token", "Press again: all clients lose access");
    private final Risky unpair = new Risky("Unpair", "Press again: unpair this TV");

    public HomePage(boolean relay) {
        this.relay = relay;
        optionsOpen = !relay;
    }

    /** With remote control, until the link's state is known: see {@link #remoteFocus}. */
    public Focus firstFocus() {
        return relay ? Focus.MORE : Focus.REFRESH;
    }

    // Update.

    /** What the relay offers (null: unknown, or it could not be asked) and what is installed. */
    public void released(String version, String installed) {
        if (version != null) update = AppRelease.newer(version, installed) ? version : null;
    }

    /** The header's update button, or null while there is no newer version. */
    public Button updateButton() {
        return update == null ? null : new Button("\uD83D\uDD04 Update to " + update, Role.PLAIN);
    }

    /** The update button was pressed; downloading: the TV's Downloader app took the address. */
    public void updatePressed(String url, boolean downloading) {
        updateNote = downloading ? null
                : "To update, install the Downloader app on this TV, then enter " + host(url) + " in it.";
    }

    /** What to do after the update button could not do it, or null. */
    public String updateNote() {
        return updateNote;
    }

    // More options.

    public boolean optionsOpen() {
        return optionsOpen;
    }

    public void toggleOptions() {
        optionsOpen = !optionsOpen;
    }

    public String optionsButton() {
        return optionsOpen ? "Fewer options" : "More options";
    }

    // Local network.

    /** error, ip, platform: null for none. */
    public String serverStatus(boolean running, String error, String ip, String platform) {
        String state = running ? "Running" : error != null ? "Failed: " + error : "Stopped";
        return state + (ip == null ? " (no network)" : "")
                + (platform == null ? "" : " · " + platform)
                + (tokenNote == null ? "" : "\n" + tokenNote);
    }

    public String serverButton(boolean running) {
        return running ? "Stop server" : "Start server";
    }

    public Button tokenButton(long now) {
        return newToken.button(now);
    }

    /** A press of "New token"; true when it replaced the one in filesDir, or tried to. */
    public boolean newToken(File filesDir, long now) {
        if (!newToken.press(now)) {
            tokenNote = null;
            return false;
        }
        try {
            Secrets.regenerateToken(filesDir);
            tokenNote = "New token created. Register every client again.";
        } catch (IOException e) {
            tokenNote = "Could not replace the token: " + e.getMessage();
        }
        return true;
    }

    // Accessibility.

    public static final class Accessibility {
        /** The button is there while the service is off. */
        public final boolean button;
        /** Where the focus goes before the button leaves, or null. */
        public final Focus focus;
        /** Or null. */
        public final String note;
        /** The note was not there before: scroll to it. */
        public final boolean newNote;

        private Accessibility(boolean button, Focus focus, String note, boolean newNote) {
            this.button = button;
            this.focus = focus;
            this.note = note;
            this.newNote = newNote;
        }
    }

    /** The accessibility button opened the TV's Settings; problem: why it could not, or null. */
    public void accessibilityOpened(String problem) {
        accessibilityNote = problem == null ? TURN_ON_ACCESSIBILITY : problem + "\n" + TURN_ON_ACCESSIBILITY;
    }

    public Accessibility accessibility(boolean on, boolean buttonHasFocus) {
        accessibilityOn = on;
        if (on) accessibilityNote = null;
        boolean isNew = accessibilityNote != null && !accessibilityNote.equals(shownNote);
        shownNote = accessibilityNote;
        return new Accessibility(!on, on && buttonHasFocus ? Focus.MORE : null, accessibilityNote, isNew);
    }

    // The platform's setup.

    /** Its page is open, instead of the home page. */
    public boolean setupOpen() {
        return setupOpen;
    }

    public void showSetup(boolean open) {
        setupOpen = open;
        setupNote = null;
    }

    /** Its button opened the TV's Settings; problem: why it could not, or null. */
    public void setupOpened(String problem) {
        setupNote = problem;
    }

    public String setupText(String explanation) {
        return explanation + (setupNote == null ? "" : "\n" + setupNote);
    }

    // Remote control.

    /** The header without a relay. */
    public Pill localPill(boolean running) {
        return running ? new Pill(Sign.READY, "On your local network") : new Pill(Sign.OFF, "Server not running");
    }

    /** Remote control as the home page shows it: the pairing panel or the link's, and the buttons. */
    public static final class Remote {
        public Pill pill;
        /** The pairing panel, else the link's. */
        public boolean pairing;
        /** The link panel's title. */
        public String title;
        /** The line under either panel's main thing. */
        public String detail;
        /** The code to type, split where the letters the website asks for begin. */
        public String codeHead;
        public String codeTail;
        /** What the QR code says, or null for none. */
        public String qr;
        /** The main button, or null for none. */
        public Button button;
        public boolean paired;
        public Button unpair;
        private boolean turnsOff;
    }

    /**
     * The main button. Not paired: New code (a fresh one replaces one on screen). Paired: turns remote control on or
     * off.
     */
    public void remotePressed(RelayLink link) {
        RelayStatus s = link.status();
        try {
            try {
                if (s.name == null) {
                    link.pair();
                } else if (isOn(s)) {
                    link.disable();
                } else {
                    link.enable();
                }
            } catch (IllegalStateException e) {
                link.resync(); // paired or unpaired meanwhile: show that instead
            }
            remoteNote = null;
        } catch (IOException e) {
            remoteNote = "Could not change remote control: " + e.getMessage();
        }
    }

    /** A press of "Unpair"; true when {@link #unpair} is to be called. */
    public boolean unpairPressed(long now) {
        return unpair.press(now);
    }

    /** Calls the relay: not on the main thread. */
    public void unpair(RelayLink link) {
        try {
            link.unpair();
            remoteNote = "Unpaired. Press New code to pair again.";
        } catch (IOException e) {
            remoteNote = "Could not unpair: " + e.getMessage();
        }
    }

    /**
     * link: null while the server is not running. The first look with a link starts pairing on a TV that is not paired;
     * while the screen stays open, only New code makes more codes.
     */
    public Remote remote(RelayLink link, long now) {
        RelayStatus s = link == null ? null : link.status();
        if (s != null && !autoPairTried) {
            autoPairTried = true;
            if (s.state == RelayStatus.State.NOT_PAIRED) {
                try {
                    try {
                        link.pair();
                    } catch (IllegalStateException e) {
                        link.resync(); // paired meanwhile
                    }
                    s = link.status();
                } catch (IOException e) {
                    remoteNote = "Could not start pairing: " + e.getMessage();
                }
            }
        }
        return remote(s, now);
    }

    private Remote remote(RelayStatus s, long now) {
        Remote r = new Remote();
        r.paired = s != null && s.name != null;
        r.pairing = s != null && !r.paired;
        if (s == null) {
            r.pill = new Pill(Sign.OFF, "Server not running");
            r.title = "Server not running";
            r.detail = "Remote control needs it: More options, then Start server.";
        } else if (r.paired) {
            link(r, s);
        } else {
            pairing(r, s);
        }
        if (remoteNote != null) r.detail += "\n" + remoteNote;
        if (s != null) {
            r.turnsOff = r.paired && isOn(s);
            r.button = r.turnsOff ? new Button("Turn off remote control", Role.PLAIN)
                    : new Button(r.paired ? "Turn on remote control" : "New code", Role.MAIN);
        }
        r.unpair = unpair.button(now);
        return r;
    }

    /**
     * Where the focus goes once r is drawn, or null to leave it. First look, or just paired or unpaired: the main
     * action, never "Turn off" under a thumb about to press OK.
     */
    public Focus remoteFocus(Remote r, boolean buttonHasFocus) {
        if (r.button == null || setupOpen) return null;
        boolean moves = shownPaired == null || (r.paired != shownPaired && buttonHasFocus);
        shownPaired = r.paired;
        if (!moves) return null;
        return !r.turnsOff ? Focus.REMOTE : accessibilityOn ? Focus.MORE : Focus.ACCESSIBILITY;
    }

    private static boolean isOn(RelayStatus s) {
        return s.state != RelayStatus.State.OFF && s.state != RelayStatus.State.NOT_PAIRED;
    }

    private static void link(Remote r, RelayStatus s) {
        r.detail = s.text();
        switch (s.state) {
            case CONNECTED:
                r.pill = new Pill(Sign.READY, "Ready");
                r.title = s.name + " is ready";
                break;
            case CONNECTING:
                r.pill = new Pill(Sign.WAITING, "Connecting");
                r.title = "Connecting\u2026";
                break;
            case OFF:
                r.pill = new Pill(Sign.OFF, "Remote control off");
                r.title = "Remote control is off";
                break;
            default:
                r.pill = new Pill(Sign.PROBLEM, "Offline");
                r.title = s.name + " is offline";
        }
    }

    private static void pairing(Remote r, RelayStatus s) {
        RelayPairing.Code code = s.code;
        r.pill = s.state != RelayStatus.State.PAIRING ? new Pill(Sign.OFF, "Not paired")
                : new Pill(Sign.WAITING, code == null ? "Getting a code" : "Waiting for your phone");
        String letters = code == null ? "····-····" : code.userCode;
        int tail = Math.max(0, letters.length() - CODE_TAIL);
        r.codeHead = letters.substring(0, tail);
        r.codeTail = letters.substring(tail);
        r.detail = code != null ? "Or open " + host(code.verificationUri) + " and type the whole code."
                : s.state == RelayStatus.State.NOT_PAIRED ? s.text() + ". Press New code for a code." : s.text();
        r.qr = code == null ? null : code.verificationUriComplete;
    }

    /** "https://host/path" -> "host/path" for the screen. */
    private static String host(String url) {
        String h = url.replaceFirst("^https?://", "");
        return h.endsWith("/") ? h.substring(0, h.length() - 1) : h;
    }
}
