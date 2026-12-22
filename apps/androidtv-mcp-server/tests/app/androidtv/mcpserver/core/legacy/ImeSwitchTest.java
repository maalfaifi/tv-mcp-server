package app.androidtv.mcpserver.core.legacy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import app.androidtv.mcpserver.core.FieldTv;
import app.androidtv.mcpserver.core.T;

/** Switching to the server keyboard and back over the ADB link, crashes included ({@link ImeSwitch}). */
public class ImeSwitchTest {
    private final FieldTv tv = new FieldTv();

    static final String VENDOR = "com.vendor.ime/.VendorIme";

    public static File stateFile() throws Exception {
        File f = File.createTempFile("ime_previous", "");
        T.check(f.delete(), "fresh");
        f.deleteOnExit();
        return f;
    }

    public void testRecoverAfterACrashLeftOurKeyboard() {
        tv.defaultIme = FieldTv.OURS;
        tv.enabledImes = FieldTv.OURS + ":" + FieldTv.LATIN + ";123:" + FieldTv.BRIDGE;
        ImeSwitch s = new ImeSwitch(tv.adb, tv.ime, null);
        T.eq(true, s.recover());
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq(false, s.recover()); // nothing to do now
        T.check(ImeSwitch.same("app.androidtv.mcpserver/.android.legacy.TvmcpIme",
                "app.androidtv.mcpserver/app.androidtv.mcpserver.android.legacy.TvmcpIme"), "short and long forms");
        T.check(!ImeSwitch.safe("a/b;rm -rf"), "never a shell metacharacter");
        for (String bad : new String[] {"a/b'c", "a/b c", "a/b`x`", "a/b|c", "a/b&c", "a/b\\c", "a/b\"c", "a/b(c)", "",
                null}) {
            T.check(!ImeSwitch.safe(bad), "refused: " + bad);
        }
    }

    public void testNestedClassIdsAreQuoted() throws Exception {
        String nested = "com.vendor.ime/.Service$Inner";
        T.check(ImeSwitch.safe(nested), "'$' of nested classes");
        T.eq("exec:ime set 'com.vendor.ime/.Service$Inner'", ImeSwitch.command("set", nested));
        try {
            ImeSwitch.command("set", "a/b';reboot;'");
            throw new AssertionError("must refuse");
        } catch (IOException expected) {
            // refused before anything runs
        }
        tv.defaultIme = FieldTv.OURS;
        tv.enabledImes = FieldTv.OURS + ":" + nested;
        T.eq(true, new ImeSwitch(tv.adb, tv.ime, null).recover());
        T.eq(nested, tv.defaultIme);
    }

    public void testRecoverNeverOverwritesWhatTypingWillRestore() throws Exception {
        tv.defaultIme = FieldTv.BRIDGE;
        tv.enabledImes = FieldTv.BRIDGE + ":" + FieldTv.LATIN;
        ImeSwitch s = new ImeSwitch(tv.adb, tv.ime, null);
        s.activate(); // remembers BRIDGE
        T.eq(true, s.recover()); // e.g. a stray call: falls back to the best other enabled one
        T.eq(FieldTv.LATIN, tv.defaultIme);
        tv.defaultIme = FieldTv.OURS;
        T.eq(true, s.restore());
        T.eq(FieldTv.BRIDGE, tv.defaultIme); // still the user's own choice
    }

    public void testFallbacksPreferASystemKeyboardAndNeverOurs() {
        T.eq(Arrays.asList(FieldTv.LATIN, VENDOR, FieldTv.BRIDGE), ImeSwitch.rank(
                FieldTv.OURS + ":" + FieldTv.BRIDGE + ":" + VENDOR + ";1:" + FieldTv.LATIN + ";2", FieldTv.OURS));
        T.eq(Arrays.asList("com.google.android.leanback.ime/.LeanbackImeService"), ImeSwitch.rank(
                "app.androidtv.mcpserver/app.androidtv.mcpserver.android.legacy.TvmcpIme:com.google.android.leanback.ime/"
                        + ".LeanbackImeService", FieldTv.OURS));
        T.eq(Arrays.asList(), ImeSwitch.rank(FieldTv.OURS, FieldTv.OURS));
        T.eq(Arrays.asList(), ImeSwitch.rank(null, FieldTv.OURS));
        T.eq(Arrays.asList(FieldTv.LATIN), ImeSwitch.rank("a/b';reboot:" + FieldTv.LATIN, FieldTv.OURS));
    }

    public void testRecoverWhenTheSavedKeyboardIsGone() throws Exception {
        File f = stateFile();
        Files.write(f.toPath(), "com.gone.ime/.GoneIme".getBytes(StandardCharsets.UTF_8));
        tv.defaultIme = FieldTv.OURS;
        tv.enabledImes = FieldTv.OURS + ":" + FieldTv.BRIDGE + ":" + FieldTv.LATIN; // the saved one was uninstalled
        ImeSwitch s = new ImeSwitch(tv.adb, tv.ime, f);
        T.eq(true, s.recover());
        T.eq(FieldTv.LATIN, tv.defaultIme); // a real keyboard, not the keyless bridge listed first
        T.eq(false, f.exists());
    }

    public void testRestoreWhenThePreviousKeyboardWentAwayMidTyping() throws Exception {
        tv.enabledImes = VENDOR + ":" + FieldTv.LATIN;
        tv.defaultIme = VENDOR;
        ImeSwitch s = new ImeSwitch(tv.adb, tv.ime, null);
        s.activate();
        tv.enabledImes = FieldTv.LATIN + ":" + FieldTv.OURS; // VENDOR uninstalled while ours was active
        T.eq(true, s.restore());
        T.eq(FieldTv.LATIN, tv.defaultIme);
        // Nothing to fall back to: reported, never a loop on ours.
        tv.defaultIme = FieldTv.OURS;
        tv.enabledImes = FieldTv.OURS;
        T.eq(false, s.restore());
    }

    public void testThePreviousKeyboardIsKeptOnDiskUntilSwitchedBack() throws Exception {
        File f = stateFile();
        tv.enabledImes = FieldTv.BRIDGE + ":" + FieldTv.LATIN;
        ImeSwitch s = new ImeSwitch(tv.adb, tv.ime, f);
        s.activate();
        T.eq(true, s.interrupted());
        T.eq(FieldTv.LATIN, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        // The server dies here. A new one restores the user's own keyboard, not the first enabled one.
        ImeSwitch after = new ImeSwitch(tv.adb, tv.ime, f);
        T.eq(true, after.recover());
        T.eq(FieldTv.LATIN, tv.defaultIme);
        T.eq(false, f.exists());
        T.eq(false, after.interrupted());
        // A normal round trip leaves no file either.
        s.activate();
        T.eq(true, s.restore());
        T.eq(false, f.exists());
    }
}
