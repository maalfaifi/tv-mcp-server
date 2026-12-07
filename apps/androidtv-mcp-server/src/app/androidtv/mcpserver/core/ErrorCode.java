package app.androidtv.mcpserver.core;

/** The closed list of tool error codes (protocol/README.md section 10.2), with their default flags. */
public enum ErrorCode {
    BAD_ARGS("bad-args", false),
    TARGET_STALE("target-stale", false),
    TARGET_NOT_FOUND("target-not-found", false),
    FOCUS_FAILED("focus-failed", false),
    ACTION_UNSUPPORTED("action-unsupported", false),
    NOT_ACTIONABLE("not-actionable", false),
    TIMEOUT("timeout", true),
    CANCELLED("cancelled", true),
    APP_NOT_INSTALLED("app-not-installed", false),
    CAPTURE_BLOCKED("capture-blocked", false),
    PERMISSION_MISSING("permission-missing", false),
    DEVICE_BUSY("device-busy", true),
    INTERNAL("internal", false),
    POLICY_BLOCKED("policy-blocked", false),
    NEEDS_CONFIRMATION("needs-confirmation", false);

    public final String wire;
    public final boolean retryable;

    ErrorCode(String wire, boolean retryable) {
        this.wire = wire;
        this.retryable = retryable;
    }

    /** The code with this wire name. */
    public static ErrorCode fromWire(String wire) {
        for (ErrorCode c : values()) if (c.wire.equals(wire)) return c;
        throw new IllegalArgumentException(wire);
    }
}
