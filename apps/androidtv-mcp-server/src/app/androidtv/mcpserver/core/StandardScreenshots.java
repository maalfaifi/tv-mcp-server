package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * Screenshots through the AccessibilityService, from Android 11. Android draws secure windows black in them. It refuses
 * a request that follows the last one too closely (1 s on Android 11, 333 ms from 12); a refused request does
 * not count, so this asks again until one is taken.
 */
final class StandardScreenshots implements Screenshots {
    /** Bound of one capture, waiting for its turn included. */
    static final long TIMEOUT_MS = 5000;
    static final long RETRY_MS = 50;
    private static final long POLL_MS = 5;

    private final Device device;
    private final InputBackend input;
    private final ScreenCapture.Codec codec;
    private final Log log;

    /** input and codec are null in builds and tests without them. */
    StandardScreenshots(Device device, InputBackend input, ScreenCapture.Codec codec, Log log) {
        this.device = device;
        this.input = input;
        this.codec = codec;
        this.log = log;
    }

    /** Whether this TV has them, whatever works now. */
    boolean supported() {
        return input != null && codec != null && input.sdk() >= InputBackend.SDK_SCREENSHOT;
    }

    @Override
    public boolean available() {
        return supported() && device.accessibility();
    }

    @Override
    public ScreenCapture.Shot take(int maxSide, boolean png) throws IOException {
        long startedAt = System.nanoTime();
        return ScreenCapture.shot(capture(maxSide), maxSide, png, codec, startedAt);
    }

    @Override
    public int[] signature() throws IOException {
        ScreenCapture.Frame f = capture(ScreenCapture.SIGNATURE_SIDE);
        return f == null ? null : ScreenCapture.signature(f);
    }

    /** The screen now, or null when it is a secure window. */
    private ScreenCapture.Frame capture(int minSide) throws IOException {
        if (!supported()) throw new Unsupported("Taking a screenshot", Platform.Gap.SCREENSHOT);
        if (!device.accessibility()) throw StandardKeys.accessibilityOff(0);
        long deadline = device.uptimeMs() + TIMEOUT_MS;
        while (true) {
            try {
                return await(input.screenshot(minSide), deadline);
            } catch (InputBackend.ScreenshotFailed e) {
                if (!device.accessibility() || e.code == InputBackend.SCREENSHOT_NO_ACCESS) {
                    throw StandardKeys.accessibilityOff(0);
                }
                if (e.code == InputBackend.SCREENSHOT_SECURE) return null;
                if (e.code != InputBackend.SCREENSHOT_TOO_SOON) throw failed(e);
                pause(RETRY_MS, deadline);
            }
        }
    }

    private ScreenCapture.Frame await(CompletableFuture<ScreenCapture.Frame> answer, long deadline)
            throws IOException {
        while (!answer.isDone()) pause(POLL_MS, deadline);
        try {
            return answer.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof InputBackend.ScreenshotFailed) throw (InputBackend.ScreenshotFailed) e.getCause();
            throw failed(new IOException(e.getCause()));
        } catch (InterruptedException e) {
            throw interrupted();
        }
    }

    /** Waits a moment, unless there is no point in waiting any longer. */
    private void pause(long ms, long deadline) throws IOException {
        if (Cancellation.requested()) throw new Refusal("cancelled", 0, (platform, any) -> Cancellation.result());
        if (!device.accessibility()) throw StandardKeys.accessibilityOff(0);
        if (device.uptimeMs() >= deadline) {
            throw new Refusal("timed out", 0, (platform, any) -> ToolResult.error(ErrorCode.TIMEOUT,
                    "The TV did not deliver a screenshot in time. Retry once; if it fails again, use tv_snapshot."));
        }
        try {
            device.sleep(ms);
        } catch (InterruptedException e) {
            throw interrupted();
        }
    }

    private IOException failed(IOException e) {
        log.info("screenshot failed: " + e.getMessage());
        return e;
    }

    private static IOException interrupted() {
        Thread.currentThread().interrupt();
        return new IOException("interrupted");
    }
}
