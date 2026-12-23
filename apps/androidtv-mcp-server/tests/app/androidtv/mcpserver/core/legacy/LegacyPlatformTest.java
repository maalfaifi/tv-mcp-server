package app.androidtv.mcpserver.core.legacy;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import app.androidtv.mcpserver.core.FakeCodec;
import app.androidtv.mcpserver.core.FakeInput;
import app.androidtv.mcpserver.core.FakeTv;
import app.androidtv.mcpserver.core.FieldTv;
import app.androidtv.mcpserver.core.InputBackend;
import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Platform;
import app.androidtv.mcpserver.core.Platforms;
import app.androidtv.mcpserver.core.Refusal;
import app.androidtv.mcpserver.core.StandardPlatform;
import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.ToolResult;
import app.androidtv.mcpserver.core.TvState;
import app.androidtv.mcpserver.core.Log;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/**
 * {@link LegacyPlatform} picks ADB for every capability when the link is connected and falls through to the standard
 * platform when it is not; debug overrides; the USB debugging error; the start-up keyboard recovery.
 */
public class LegacyPlatformTest {
    private final FieldTv tv = new FieldTv();
    private final FakeInput input = new FakeInput();
    private StandardPlatform standard;
    private final LegacyPlatform platform = platform(null);

    public LegacyPlatformTest() {
        LegacyPlatform.override(LegacyPlatform.AUTO);
    }

    private LegacyPlatform platform(File imeState) {
        LegacyPlatform.Parts parts = Platforms.parts(tv.adb, new FakeTv().codec);
        parts.ime = tv.ime;
        parts.imeState = imeState;
        return (LegacyPlatform) new TvState(tv, (screen, gate, log) -> {
            standard = new StandardPlatform(screen, input, parts.codec, log);
            return new LegacyPlatform(screen.device, gate, standard, parts);
        }, Log.NONE).platform;
    }

    private void link(String state) {
        tv.adb.status = new LocalAdb.Status(state, "x");
    }

    private void picksAdb() {
        T.check(platform.keys() instanceof InputCommand, "keys");
        T.check(platform.media() instanceof LegacyMedia, "media");
        T.check(platform.volume() instanceof LegacyVolume, "volume");
        T.check(platform.screenshots() instanceof Screencap, "screenshots");
        T.check(platform.keyboard() instanceof ImeSwitch, "keyboard");
    }

    private void fallsThrough() {
        T.check(platform.keys() == standard.keys(), "keys");
        T.check(platform.media() == standard.media(), "media");
        T.check(platform.volume() == standard.volume(), "volume");
        T.check(platform.screenshots() == standard.screenshots(), "screenshots");
        T.check(platform.keyboard() == standard.keyboard(), "keyboard");
        Platform.Status s = platform.status();
        T.check(!s.localAdb && !s.screenshots && !s.playbackState && !s.keyboard, "nothing that needs ADB");
    }

    public void testConnectedPicksAdbForEveryCapability() {
        picksAdb();
        Platform.Status s = platform.status();
        T.check(s.localAdb && s.screenshots && s.playbackState && s.keyboard, "everything works");
    }

    public void testFromAndroid11ScreenshotsNeedNoAdb() {
        input.sdk = 30;
        T.check(platform.screenshots() instanceof ScreenshotFallback, "the standard ones with the link up");
        link(LocalAdb.UNAVAILABLE);
        T.check(platform.screenshots() == standard.screenshots(), "and without it");
        T.check(platform.status().screenshots, "reported");
        try {
            LegacyPlatform.override(LegacyPlatform.ADB);
            T.check(platform.screenshots() instanceof Screencap, "the debug override still forces ADB");
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
    }

    public void testAdbStepsInOnlyWhenAndroidFailsToTakeAScreenshot() throws Exception {
        input.sdk = 30;
        tv.adb.output = s -> FakeCodec.raw(192, 108, false);
        T.eq("ok", platform.screenshots().take(960, false).status);
        T.eq(0, tv.adb.ran.size());
        input.screen = () -> FakeInput.fails(1); // internal error
        T.eq("ok", platform.screenshots().take(960, false).status);
        T.check(platform.screenshots().signature() != null, "settling too");
        T.eq(2, tv.adb.ran.size());
        input.screen = () -> FakeInput.fails(InputBackend.SCREENSHOT_SECURE);
        T.eq("blocked", platform.screenshots().take(960, false).status);
        input.screen = CompletableFuture::new; // no answer
        try {
            platform.screenshots().take(960, false);
            T.check(false, "a timeout");
        } catch (Refusal expected) {
            T.eq(2, tv.adb.ran.size()); // neither asked ADB
        }
    }

    public void testNotConnectedFallsThroughAndKicksAReconnect() {
        for (String state : new String[] {LocalAdb.UNAVAILABLE, LocalAdb.CONNECTING, LocalAdb.WAITING_FOR_USER,
                LocalAdb.UNAUTHORIZED}) {
            link(state);
            int before = tv.adb.connectCalls;
            platform.keys();
            T.check(tv.adb.connectCalls > before, "reconnect kicked in " + state);
            fallsThrough();
        }
    }

    public void testTheChoiceFollowsTheLinkAtRuntime() {
        picksAdb();
        link(LocalAdb.UNAVAILABLE);
        fallsThrough();
        link(LocalAdb.CONNECTED);
        picksAdb();
    }

    public void testOverridesPickThePathWhateverTheLink() {
        try {
            T.eq(true, LegacyPlatform.override(LegacyPlatform.ACCESSIBILITY));
            fallsThrough();
            T.eq(true, LegacyPlatform.override(LegacyPlatform.ADB));
            link(LocalAdb.UNAVAILABLE);
            picksAdb(); // calls then fail with the link's state
            T.eq(false, LegacyPlatform.override("both"));
            picksAdb();
            T.eq(true, LegacyPlatform.override(LegacyPlatform.AUTO));
            fallsThrough();
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
    }

    public void testDpadDecidesHowSelectPresses() {
        T.eq(true, platform.keys().dpad());
        link(LocalAdb.UNAVAILABLE);
        T.eq(false, platform.keys().dpad()); // API 29: tv_select clicks instead of CENTER
        input.sdk = 33;
        T.eq(true, platform.keys().dpad());
    }

    public void testNeedsAdbMessages() {
        for (String state : new String[] {LocalAdb.WAITING_FOR_USER, LocalAdb.CONNECTING, LocalAdb.UNAUTHORIZED,
                LocalAdb.UNAVAILABLE}) {
            ToolResult r = AdbErrors.needsAdb("MENU", "why", false, new LocalAdb.Status(state, "nothing listens on the "
                    + "TV's ADB port"));
            Map<String, Object> e = map(r.structured.get("error"));
            T.eq("permission-missing", e.get("code"));
            T.eq(false, e.get("committed"));
            T.eq(LocalAdb.CONNECTING.equals(state), e.get("retryable"));
            T.eq("{\"permission\":\"local_adb\"}", Json.write(e.get("details")));
            T.contains((String) e.get("message"), "MENU needs USB debugging on this TV (why). Nothing was sent.");
        }
        T.contains(AdbErrors.needsAdb("MENU", null, false, new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "")).text,
                "Always allow");
        ToolResult r = AdbErrors.needsAdb("CENTER", null, true, new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off"));
        T.eq(true, map(r.structured.get("error")).get("committed"));
        T.contains(r.text, "Earlier steps of this call went through");
    }

    public void testOnlyFailuresOfTheLinkAreBlamedOnIt() {
        IOException other = new IOException("interrupted");
        T.eq(standard.failure(other, "the key", true).result.text, platform.failure(other, "the key", true).result.text);
        T.eq("The key failed; it may have reached the TV. Call tv_snapshot before anything else.",
                platform.failure(other, "the key", false).result.text);
        T.eq("The screen capture failed. Retry once; if it fails again, call tv_info.",
                platform.readFailure(other, "the screen capture").text);
        AdbException link = new AdbException("lost", false, false);
        T.contains(platform.failure(link, "the key", false).result.text, "the TV's ADB refused the command");
        T.contains(platform.readFailure(link, "the screen capture").text, "over the local ADB link failed");
    }

    public void testKeyboardRecoveryWaitsForTheLinkThenSwitchesBack() throws Exception {
        File f = ImeSwitchTest.stateFile();
        tv.enabledImes = FieldTv.BRIDGE + ":" + FieldTv.LATIN;
        Files.write(f.toPath(), FieldTv.LATIN.getBytes(StandardCharsets.UTF_8));
        tv.defaultIme = FieldTv.OURS;
        LegacyPlatform p = platform(f);
        link(LocalAdb.WAITING_FOR_USER);
        p.recoverKeyboard(5000); // never waits on the user
        T.eq(FieldTv.OURS, tv.defaultIme);
        link(LocalAdb.CONNECTED);
        p.recoverKeyboard(5000);
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq(false, f.exists());
        T.check(tv.adb.connectCalls >= 2, "connected the link itself");
    }
}
