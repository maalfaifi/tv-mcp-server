package app.androidtv.mcpserver.core.legacy;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.legacy.FullAccessSetup.Outcome;
import app.androidtv.mcpserver.core.legacy.FullAccessSetup.Step;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeys;

/** "Allow full access": label matching, the key fingerprint, and the step machine on {@link SettingsTv}. */
public class FullAccessTest {
    /**
     * Test vector: an adbkey.pub line (a throwaway key made by AdbKeys for this test) and its fingerprint as
     * computed on the Mac with Python: hashlib.md5(base64.b64decode(line.split()[0])), uppercase, colon pairs.
     */
    static final String KEY_LINE = "QAAAAF+Ea9JhKOwvnYuvRIqaLVbYfPj6XGR2t0t3gKWpAzOVBR9fUeu4u/id+ieX+2WgGCd50Df0px8/JgYFvXDAqbPRsNC3xwV0"
            + "AFWnXGuryfLkfwuUPbJoQ8HUr0tbfsU3Is1e7K50+f0MNRgLhCkQubCfnl5LEVpizl1dvS/k3uTbVxDX7m5OmSRm0OBvOFiIF9b0"
            + "kkJA8ANi8ZcusyU6Ujbi3o2Hb+NW0zu7Kon0v+6VkmHturtqJZ1yOX42ql0GUXbJNuLm1clziE9CAlK9ZXeCH0Mx8Ma7DONnoevv"
            + "uy8RLyxcUCk87qx4EoyFRVXGFgi9vTCvdDzrowtArTj+wzeaoFSsFfftoxywj5uHFh8UWL1LNLWe0gmO6BHRmLC5z4BOD+bynWkY"
            + "zkxddiBx/Xx+f7vDu2460E3YNimAEDyYTlkpktGb4g8ABVsYmM9At8caJSq3JVARJr1kKH0NS1S47efVP8hbFcHTQQO+TyKI5z6w"
            + "yYYNEFY6yed4vwqMUBUTB7gKoljEQK7nxKFVjo67EoJStNDja03O9Y8xuFIxRwx6QSgyv8Lz5c+D0pa/mQXqRKmsSys5qrg71vOW"
            + "oJu9hkLbOGd9gAS4yet+hwUkhSf8Pb+6hSgt/iAScJ5QjVcq3sJ3yqJdcoZFsx9T78fXBctSYYvnAcx6c1sUagyH1n75nAEAAQA= "
            + "tvmcp@test";
    static final String KEY_FP = "DD:E5:FD:8C:99:44:7D:15:C2:03:4E:A5:38:FA:4E:C7";

    // ---- Fingerprint ----

    public void testFingerprintOfKnownLineMatchesPython() {
        T.eq(KEY_FP, AdbKeys.fingerprintOfLine(KEY_LINE));
        T.eq(KEY_FP, AdbKeys.fingerprintOfLine(KEY_LINE.substring(0, KEY_LINE.indexOf(' ')))); // name optional
        T.eq(null, AdbKeys.fingerprintOfLine("not*base64 name"));
    }

    /** The key rebuilt from the line's mincrypt struct gives the same fingerprint, and re-encodes to the same line. */
    public void testFingerprintOfRebuiltKey() throws Exception {
        byte[] struct = Base64.getDecoder().decode(KEY_LINE.substring(0, KEY_LINE.indexOf(' ')));
        ByteBuffer b = ByteBuffer.wrap(struct).order(ByteOrder.LITTLE_ENDIAN);
        int words = b.getInt();
        b.getInt(); // n0inv
        byte[] n = new byte[words * 4];
        for (int i = 0; i < words; i++) {
            int w = b.getInt();
            int at = n.length - 4 * (i + 1); // big-endian for BigInteger
            n[at] = (byte) (w >>> 24);
            n[at + 1] = (byte) (w >>> 16);
            n[at + 2] = (byte) (w >>> 8);
            n[at + 3] = (byte) w;
        }
        b.position(b.position() + words * 4); // rr
        int e = b.getInt();
        RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(new BigInteger(1, n), BigInteger.valueOf(e)));
        T.eq(KEY_FP, AdbKeys.fingerprint(key));
        T.eq(KEY_LINE, AdbKeys.publicKeyLine(key, "tvmcp@test"));
    }

    public void testFingerprintFormat() {
        String fp = AdbKeys.fingerprint((RSAPublicKey) AdbWireTest.KEY.getPublic());
        T.check(fp.matches("([0-9A-F]{2}:){15}[0-9A-F]{2}"), fp);
        T.eq(fp, AdbKeys.fingerprintOfLine(AdbKeys.publicKeyLine((RSAPublicKey) AdbWireTest.KEY.getPublic(), "x")));
    }

    // ---- Labels ----

    public void testLabelsMatchWholeLabelsInEnglishAndArabic() {
        T.check(FullAccessLabels.BUILD.matches("Build"), "Build");
        T.check(FullAccessLabels.BUILD.matches("build number"), "build number");
        T.check(!FullAccessLabels.BUILD.matches("Build type"), "not a part of a label");
        T.check(FullAccessLabels.BUILD.matches("‏الإصدار"), "Arabic with a bidi mark");
        T.check(FullAccessLabels.BUILD.matches("رقم الاصدار"), "hamza form ignored");
        T.check(FullAccessLabels.USB_DEBUGGING.matches("USB debugging"), "usb");
        T.check(FullAccessLabels.USB_DEBUGGING.matches("‏تصحيح أخطاء USB"), "usb ar");
        T.check(!FullAccessLabels.USB_DEBUGGING.matches("Wireless debugging"), "wireless is not usb");
        T.check(!FullAccessLabels.USB_DEBUGGING.matches("Revoke USB debugging authorizations"), "revoke");
        T.check(FullAccessLabels.DIALOG_OK.matches("OK"), "ok");
        T.check(FullAccessLabels.DIALOG_OK.matches("حسنًا"), "ok ar with tanween");
        T.check(!FullAccessLabels.DIALOG_OK.matches("Cancel"), "cancel");
        T.check(FullAccessLabels.ALLOW.matches("Allow"), "allow");
        T.check(FullAccessLabels.ALLOW.matches("سماح"), "allow ar");
        T.check(!FullAccessLabels.ALLOW.matches("Always allow from this computer"), "allow is whole");
        T.check(FullAccessLabels.ALWAYS_ALLOW.matches("السماح دائمًا من هذا الكمبيوتر"), "always ar");
        T.check(FullAccessLabels.ALLOW_USB_DEBUGGING_TITLE.matches("‏هل تريد السماح بتصحيح أخطاء USB؟"), "title ar");
        T.check(FullAccessLabels.DEVICE_PREFERENCES.matches("Device preferences"), "case");
        T.check(FullAccessLabels.DEVELOPER_OPTIONS.matches("خيارات مطور البرامج"), "dev ar");
        T.check(FullAccessLabels.ABOUT.matches("لمحة"), "about ar");
    }

    public void testViewIdsMatchFullOrBare() {
        UiNode n = new UiNode();
        n.viewId = "android:id/alwaysUse";
        T.check(FullAccessLabels.ALWAYS_ALLOW.idMatches(n), "full id");
        n.viewId = "android:id/button1";
        T.check(FullAccessLabels.ALLOW.idMatches(n), "button1");
        T.check(!FullAccessLabels.ALWAYS_ALLOW.idMatches(n), "other id");
        n.viewId = "com.android.tv.settings:id/guidedactions_item_title";
        T.check(!FullAccessLabels.DIALOG_OK.idMatches(n), "OK and Cancel share it: label only");
    }

    public void testFingerprintsInPromptText() {
        T.eq(Arrays.asList(KEY_FP), FullAccessLabels.fingerprints("The computer's RSA key fingerprint is:\n" + KEY_FP));
        T.eq(Arrays.asList(KEY_FP), FullAccessLabels.fingerprints("‏...هو:\n‎" + KEY_FP.toLowerCase() + "‎"));
        T.eq(Arrays.asList(KEY_FP), FullAccessLabels.fingerprints(KEY_FP + " " + KEY_FP));
        T.eq(2, FullAccessLabels.fingerprints(KEY_FP + "\n" + SettingsTv.OTHER_FP).size());
        T.eq(0, FullAccessLabels.fingerprints("DD:E5:FD:8C").size());
        T.eq(0, FullAccessLabels.fingerprints(KEY_FP + ":AB").size()); // 17 pairs is not a fingerprint
        T.eq(0, FullAccessLabels.fingerprints(null).size());
    }

    // ---- Step machine ----

    private static FullAccessSetup.Result run(SettingsTv tv) {
        return run(tv, null);
    }

    private static FullAccessSetup.Result run(SettingsTv tv, FullAccessSetup.Listener extra) {
        List<String> progress = new ArrayList<>();
        FullAccessSetup[] self = {null};
        self[0] = new FullAccessSetup(tv, tv, () -> SettingsTv.SERVER_FP, (step, text) -> {
            progress.add(step + ": " + text);
            if (extra != null) extra.progress(step, text);
        });
        if (extra instanceof Canceller) ((Canceller) extra).setup = self[0];
        return self[0].run();
    }

    /** Cancels the run when a progress line contains the text. */
    static final class Canceller implements FullAccessSetup.Listener {
        final String at;
        FullAccessSetup setup;

        Canceller(String at) {
            this.at = at;
        }

        @Override
        public void progress(Step step, String text) {
            if (text.contains(at)) setup.cancel();
        }
    }

    public void testFromScratchEnablesEverythingAndAcceptsOwnKey() {
        SettingsTv tv = new SettingsTv();
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(Step.DONE, r.step);
        T.eq(7, tv.buildPresses);
        T.check(tv.devEnabled && tv.adbEnabled, "both switches on");
        T.eq(1, tv.usbPresses);
        T.eq(1, tv.okPresses);
        T.eq(1, tv.checkboxPresses);
        T.eq(1, tv.allowPresses);
        T.check(tv.allowedWithAlways, "Always allow ticked before Allow");
        T.eq(Arrays.asList(FullAccessDevice.Page.DEVICE_INFO, FullAccessDevice.Page.DEVELOPMENT), tv.opened);
        T.eq(1, tv.returns);
        T.eq(SettingsTv.CONNECTED, tv.linkState);
    }

    public void testArabicSettingsAndPrompt() {
        SettingsTv tv = new SettingsTv();
        tv.arabic = true;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(7, tv.buildPresses); // the Build row (shows the build string), not Version, also "الإصدار"
        T.eq(1, tv.okPresses);
        T.eq(1, tv.allowPresses);
    }

    public void testAlreadyConnectedDoesNothing() {
        SettingsTv tv = new SettingsTv();
        tv.linkState = LocalAdb.CONNECTED;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(0, tv.opened.size());
    }

    public void testAlreadyEnabledSkipsSettings() {
        SettingsTv tv = new SettingsTv();
        tv.devEnabled = true;
        tv.adbEnabled = true;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(0, tv.opened.size());
        T.eq(0, tv.buildPresses);
        T.eq(0, tv.usbPresses); // a press would turn it off
        T.eq(1, tv.allowPresses);
    }

    public void testDeveloperOptionsOnSkipsBuild() {
        SettingsTv tv = new SettingsTv();
        tv.devEnabled = true;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(0, tv.buildPresses);
        T.eq(Arrays.asList(FullAccessDevice.Page.DEVELOPMENT), tv.opened);
    }

    public void testStopsPressingBuildWhenDeveloperOptionsTurnOn() {
        SettingsTv tv = new SettingsTv();
        tv.buildCountdown = 3; // earlier presses already counted
        T.eq(Outcome.CONNECTED, run(tv).outcome);
        T.eq(3, tv.buildPresses);
    }

    public void testSevenPressesThatChangeNothingFail() {
        SettingsTv tv = new SettingsTv();
        tv.buildCountdown = 20;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.DEVELOPER_OPTIONS, r.step);
        T.eq(7, tv.buildPresses);
        T.contains(r.message, "press Build 7 times");
        T.eq(1, tv.returns); // back on the server's screen with the message
    }

    public void testFallsBackToNavigatingSettings() {
        SettingsTv tv = new SettingsTv();
        tv.deviceInfoIntent = false;
        tv.developmentIntent = false;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.CONNECTED, r.outcome);
        T.eq(Arrays.asList(FullAccessDevice.Page.DEVICE_INFO, FullAccessDevice.Page.SETTINGS,
                FullAccessDevice.Page.DEVELOPMENT, FullAccessDevice.Page.SETTINGS), tv.opened);
        T.eq(7, tv.buildPresses);
    }

    public void testScrollsToARowBelowTheFold() {
        SettingsTv tv = new SettingsTv();
        tv.buildBelowFold = true;
        T.eq(Outcome.CONNECTED, run(tv).outcome);
        T.check(tv.scrolls >= 1, "scrolled");
        T.eq(7, tv.buildPresses);
    }

    public void testOtherKeysPromptIsLeftAlone() {
        SettingsTv tv = new SettingsTv();
        tv.promptFingerprint = SettingsTv.OTHER_FP;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.PROMPT_LEFT_TO_USER, r.outcome);
        T.eq(Step.AUTHORIZE, r.step);
        T.eq(0, tv.checkboxPresses);
        T.eq(0, tv.allowPresses);
        T.eq(0, tv.returns); // the prompt stays in front
        T.contains(r.message, SettingsTv.OTHER_FP);
    }

    public void testUnreadableFingerprintIsLeftAlone() {
        SettingsTv tv = new SettingsTv();
        tv.promptFingerprint = null;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.PROMPT_LEFT_TO_USER, r.outcome);
        T.eq(0, tv.checkboxPresses);
        T.eq(0, tv.allowPresses);
        T.contains(r.message, "could not be read");
    }

    public void testTickedBoxIsNotUnticked() {
        SettingsTv tv = new SettingsTv();
        tv.alwaysAllowTicked = true;
        T.eq(Outcome.CONNECTED, run(tv).outcome);
        T.eq(0, tv.checkboxPresses);
        T.check(tv.allowedWithAlways, "always");
    }

    public void testDeniedPromptFails() {
        SettingsTv tv = new SettingsTv();
        tv.devEnabled = true;
        tv.adbEnabled = true;
        tv.promptDenied = true;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.AUTHORIZE, r.step);
        T.contains(r.message, "denied or dismissed");
    }

    public void testPinPromptStops() {
        SettingsTv tv = new SettingsTv();
        tv.pinAfterBuildPresses = 2;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.DEVELOPER_OPTIONS, r.step);
        T.eq(2, tv.buildPresses);
        T.contains(r.message, "PIN");
        T.eq(1, tv.returns);
    }

    public void testAnotherScreenStops() {
        SettingsTv tv = new SettingsTv();
        tv.launcherAfterBuildPresses = 1;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(1, tv.buildPresses);
        T.contains(r.message, SettingsTv.LAUNCHER);
    }

    public void testAccessibilityOff() {
        SettingsTv tv = new SettingsTv();
        tv.accessibility = false;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.ACCESSIBILITY, r.step);
        T.contains(r.message, "Accessibility");
        T.eq(0, tv.opened.size());
    }

    public void testCancel() {
        SettingsTv tv = new SettingsTv();
        FullAccessSetup.Result r = run(tv, new Canceller("pressing Build"));
        T.eq(Outcome.CANCELLED, r.outcome);
        T.eq(Step.DEVELOPER_OPTIONS, r.step);
        T.eq(0, tv.buildPresses);
        T.eq(1, tv.returns);
    }

    public void testPromptThatNeverShowsTimesOut() {
        SettingsTv tv = new SettingsTv();
        tv.promptHidden = true;
        long start = tv.now;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.AUTHORIZE, r.step);
        T.contains(r.message, "did not appear");
        T.contains(r.message, SettingsTv.SERVER_FP); // what to look for when doing it by hand
        T.check(tv.now - start <= FullAccessSetup.OVERALL_MS + 1000, "within the overall timeout");
    }

    public void testNoAdbPortIsReported() {
        SettingsTv tv = new SettingsTv();
        tv.portOpens = false;
        FullAccessSetup.Result r = run(tv);
        T.eq(Outcome.FAILED, r.outcome);
        T.eq(Step.AUTHORIZE, r.step);
        T.contains(r.message, "Wireless debugging");
    }

    public void testOverallTimeout() {
        SettingsTv slow = new SettingsTv();
        slow.slowdown = 50; // 15 s per Build press
        FullAccessSetup.Result r = run(slow);
        T.eq(Outcome.FAILED, r.outcome);
        T.contains(r.message, "over 60 s");
        T.eq(1, slow.returns);
    }
}
