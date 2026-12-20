package app.androidtv.mcpserver.core.relay;

/** What the relay link is doing, for the server's screen and the log. Immutable. */
public final class RelayStatus {
    public enum State { OFF, NOT_PAIRED, PAIRING, CONNECTING, CONNECTED, OFFLINE }

    public final State state;
    /** PAIRING: the code to show, null while asking the relay for one. */
    public final RelayPairing.Code code;
    /** The TV's name on the relay when paired, else null. */
    public final String name;
    public final String accountLabel;
    /** NOT_PAIRED/OFFLINE: why, or null. */
    public final String reason;

    private RelayStatus(State state, RelayPairing.Code code, RelayStore.Credentials c, String reason) {
        this.state = state;
        this.code = code;
        this.name = c == null ? null : c.name;
        this.accountLabel = c == null ? null : c.accountLabel;
        this.reason = reason;
    }

    /** Nothing running: OFF when paired (remote control off), else NOT_PAIRED. */
    static RelayStatus idle(RelayStore.Credentials c) {
        return c == null ? new RelayStatus(State.NOT_PAIRED, null, null, null) : new RelayStatus(State.OFF, null, c, null);
    }

    static RelayStatus notPaired(String reason) {
        return new RelayStatus(State.NOT_PAIRED, null, null, reason);
    }

    static RelayStatus pairing(RelayPairing.Code code) {
        return new RelayStatus(State.PAIRING, code, null, null);
    }

    static RelayStatus connecting(RelayStore.Credentials c) {
        return new RelayStatus(State.CONNECTING, null, c, null);
    }

    static RelayStatus connected(RelayStore.Credentials c) {
        return new RelayStatus(State.CONNECTED, null, c, null);
    }

    static RelayStatus offline(RelayStore.Credentials c, String reason) {
        return new RelayStatus(State.OFFLINE, null, c, reason);
    }

    /** One line for the screen. Never holds the pairing code (the screen shows it big). */
    public String text() {
        switch (state) {
            case OFF: return "Off (paired as " + name + ")";
            case NOT_PAIRED: return "Not paired" + (reason == null ? "" : " (" + reason + ")");
            case PAIRING: return code == null ? "Pairing: getting a code" : "Pairing: waiting for approval on the phone";
            case CONNECTING: return "Connecting as " + name;
            case CONNECTED: return "Connected as " + name + " (" + accountLabel + ")";
            default: return "Offline: " + reason;
        }
    }
}
