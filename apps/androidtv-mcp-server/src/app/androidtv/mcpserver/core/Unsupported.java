package app.androidtv.mcpserver.core;

/** Something the platform cannot do: what and why. The platform in use words the error and the fix. */
public final class Unsupported extends Refusal {
    private static final long serialVersionUID = 1L;

    /** Nothing was sent. */
    public Unsupported(String what, String why) {
        this(what, why, 0);
    }

    /** After this many presses of the same send went through. */
    Unsupported(String what, String why, int pressed) {
        super(what + ": " + why, pressed, (platform, any) -> platform.unsupported(what, why, any));
    }

    /** Nothing was sent; the reason depends on the platform in use. */
    public Unsupported(String what, Platform.Gap gap) {
        super(what + ": " + gap, 0, (platform, any) -> platform.unsupported(what, platform.why(gap), any));
    }
}
