package app.androidtv.mcpserver.core;

import java.io.IOException;

/** A capability's own error (refused, or {@link Unsupported}); committed if earlier sends went through. */
public class Refusal extends IOException {
    private static final long serialVersionUID = 1L;
    private final transient ToolResult result;
    final boolean committed;

    public Refusal(ToolResult result, boolean committed) {
        super(result.text);
        this.result = result;
        this.committed = committed;
    }

    Refusal(String message, boolean committed) {
        super(message);
        this.result = null;
        this.committed = committed;
    }

    /** The error, in the words of the platform in use. */
    ToolResult result(Platform platform) {
        return result;
    }

    /** The tool failure for it; committedBefore: earlier sends of the call went through. */
    public final TvState.Failure failure(Platform platform, boolean committedBefore) {
        return new TvState.Failure(result(platform), committed || committedBefore);
    }
}
