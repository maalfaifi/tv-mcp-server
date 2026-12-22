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
    /** How many presses of this send went through before it. */
    final int pressed;

    Refusal(String message, int pressed, Wording wording) {
        super(message);
        this.pressed = pressed;
        this.wording = wording;
    }

    /** The tool failure for it; committedBefore: earlier sends of the call went through. */
    public final TvState.Failure failure(Platform platform, boolean committedBefore) {
        boolean any = pressed > 0 || committedBefore;
        return new TvState.Failure(wording.result(platform, any), any);
    }
}
