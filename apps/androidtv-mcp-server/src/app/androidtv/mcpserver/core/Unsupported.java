package app.androidtv.mcpserver.core;

/** Something the platform cannot do: what and why. The platform in use words the error and the fix. */
public final class Unsupported extends Refusal {
    private static final long serialVersionUID = 1L;
    private final String what;
    private final String why;
    /** Set instead of why when the reason depends on the platform in use. */
    private final Platform.Gap gap;

    public Unsupported(String what, String why, boolean committed) {
        super(what + ": " + why, committed);
        this.what = what;
        this.why = why;
        this.gap = null;
    }

    /** Nothing was sent. */
    public Unsupported(String what, Platform.Gap gap) {
        super(what + ": " + gap, false);
        this.what = what;
        this.why = null;
        this.gap = gap;
    }

    @Override
    ToolResult result(Platform platform) {
        return platform.unsupported(what, gap == null ? why : platform.why(gap), committed);
    }
}
