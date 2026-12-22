package app.androidtv.mcpserver.core;

import java.io.IOException;

/**
 * A capability's own error (refused, or {@link Unsupported}). Its words are chosen when it becomes the tool's error:
 * only then is it known whether earlier sends of the call went through.
 */
public class Refusal extends IOException {
    private static final long serialVersionUID = 1L;

    /** The error in the words of the platform in use; committed: earlier sends of the call went through. */
    interface Wording {
        ToolResult result(Platform platform, boolean committed);
    }

    private final transient Wording wording;
    /** Earlier presses of this send went through. */
    private final boolean committed;

    Refusal(String message, boolean committed, Wording wording) {
        super(message);
        this.committed = committed;
        this.wording = wording;
    }

    /** The tool failure for it; committedBefore: earlier sends of the call went through. */
    public final TvState.Failure failure(Platform platform, boolean committedBefore) {
        boolean any = committed || committedBefore;
        return new TvState.Failure(wording.result(platform, any), any);
    }
}
