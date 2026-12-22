package app.androidtv.mcpserver.core;

import java.io.IOException;

/** Screen pixels. */
public interface Screenshots {
    /** Whether a screenshot can be taken now. */
    boolean available();

    /** A screenshot; throws {@link Refusal} when the platform has none, else link failures. */
    ScreenCapture.Shot take(int maxSide, boolean png) throws IOException;

    /** A cheap fingerprint for {@link ScreenStill}, or null when the screen cannot be seen. */
    int[] signature() throws IOException;
}
