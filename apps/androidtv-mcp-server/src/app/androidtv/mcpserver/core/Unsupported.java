package app.androidtv.mcpserver.core;

/** Something the platform cannot do: what and why. The platform in use words the error and the fix. */
public final class Unsupported extends Refusal {
    private static final long serialVersionUID = 1L;

    public Unsupported(String what, String why, boolean committed) {
        super(what + ": " + why, committed, (platform, any) -> platform.unsupported(what, why, any));
    }

    /** Nothing was sent; the reason depends on the platform in use. */
    public Unsupported(String what, Platform.Gap gap) {
        super(what + ": " + gap, false, (platform, any) -> platform.unsupported(what, platform.why(gap), any));
    }
}
