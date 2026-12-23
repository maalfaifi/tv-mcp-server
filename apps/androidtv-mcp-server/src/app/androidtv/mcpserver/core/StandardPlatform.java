package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Collections;

/**
 * What a normal app can do with the server's AccessibilityService and AudioManager ({@link InputBackend}), without
 * Developer options. The default.
 */
public final class StandardPlatform implements Platform {
    /** Null in builds and tests without it. */
    private final InputBackend input;
    private final Keys keys;
    private final Media media;
    private final Volume volume;
    private final StandardScreenshots screenshots;
    private final Keyboard keyboard;

    /** codec: image encoder; null: no screenshots. */
    public StandardPlatform(ScreenReader screen, InputBackend input, ScreenCapture.Codec codec, Log log) {
        this.input = input;
        keys = new StandardKeys(screen, input);
        media = new StandardMedia(keys, input, screen.device);
        volume = new StandardVolume(input);
        screenshots = new StandardScreenshots(screen.device, input, codec, log);
        keyboard = new StandardKeyboard(input);
    }

    @Override
    public Keys keys() {
        return keys;
    }

    @Override
    public Media media() {
        return media;
    }

    @Override
    public Volume volume() {
        return volume;
    }

    @Override
    public Screenshots screenshots() {
        return screenshots;
    }

    @Override
    public Keyboard keyboard() {
        return keyboard;
    }

    @Override
    public boolean hasKeys() {
        return input != null;
    }

    @Override
    public boolean hasScreenshots() {
        return screenshots.supported();
    }

    @Override
    public void start() {}

    @Override
    public Status status() {
        return new Status(false, screenshots.available(), media.readable(), keyboard.available(), input == null
                ? Collections.emptyList() : Collections.singletonList("Keys now: accessibility. " + coverage()));
    }

    /** Server-authored: what it can and cannot do, or null without input. */
    public String coverage() {
        if (input == null) return null;
        return "BACK/HOME global actions, " + (keys.dpad() ? "D-pad and CENTER global actions"
                : "arrows move focus along the accessibility tree and CENTER clicks the focused element (not in opaque "
                        + "apps)")
                + ", media keys and volume via AudioManager; no long presses, MENU, channels, SEARCH, CAPTIONS, INFO, "
                + "GUIDE, SETTINGS or DEL, no seeking; playback only tells that something plays audio"
                + (screenshots.supported() ? "" : "; no screenshots")
                + (keyboard.available() ? "" : "; no typing into fields that refuse set-text") + ".";
    }

    @Override
    public String why(Gap gap) {
        switch (gap) {
            case SCREENSHOT:
            case ATTACHED_SCREENSHOT:
                return "it needs Android 11 or newer";
            case PLAYBACK_STATE:
                return "This server can tell that something plays audio, not that it is paused.";
            case SEEKING:
                return "Android does not let this server reach the app's media session";
            default:
                return "typing like a keyboard needs Android 13 or newer";
        }
    }

    @Override
    public ToolResult unsupported(String what, String why, boolean committed) {
        return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, what + " is not supported on this TV"
                + (why == null ? "" : " (" + why + ")")
                + (committed ? ". Earlier steps of this call went through: call tv_snapshot. " : ". Nothing was sent. ")
                + "Act by ref with tv_select / tv_focus where possible.", false, committed);
    }

    @Override
    public ToolFailure failure(IOException e, String what, boolean committedBefore) {
        if (e instanceof Refusal) return ((Refusal) e).failure(this, committedBefore);
        return new ToolFailure(ToolResult.error(ErrorCode.INTERNAL, capitalized(what) + " failed; it may have "
                + "reached the TV. Call tv_snapshot before anything else.", false, true), true);
    }

    @Override
    public ToolResult readFailure(IOException e, String what) {
        if (e instanceof Refusal) return failure(e, what, false).result;
        return ToolResult.error(ErrorCode.INTERNAL, capitalized(what) + " failed. Retry once; if it fails again, call "
                + "tv_info.");
    }

    public static String capitalized(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
