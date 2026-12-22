package app.androidtv.mcpserver.core.legacy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.androidtv.mcpserver.core.SafetyFloor;
import app.androidtv.mcpserver.core.UiNode;

/**
 * What "Allow full access" ({@link FullAccessSetup}) looks for on screen: view ids first, then whole labels in
 * English and Arabic. Labels compare as {@link SafetyFloor#words} (case, punctuation, bidi marks, tashkeel and
 * hamza forms ignored) and must match a whole label, so "Build" never matches "Build type". Arabic strings come
 * from AOSP android10-release: TvSettings (Settings/res/values-ar), SettingsLib, SystemUI and the framework.
 */
public final class FullAccessLabels {
    private FullAccessLabels() {}

    /**
     * One thing to find: view ids (full "pkg:id/name" or the bare "name" after the slash), each enough on its own,
     * and labels.
     */
    public static final class Target {
        public final String name;
        final List<String> viewIds;
        final List<List<String>> labels = new ArrayList<>();

        Target(String name, List<String> viewIds, String... labels) {
            this.name = name;
            this.viewIds = viewIds;
            for (String l : labels) this.labels.add(SafetyFloor.words(l));
        }

        /** The node's view id is one of ours. */
        public boolean idMatches(UiNode n) {
            if (n.viewId == null) return false;
            String id = n.viewId;
            int slash = id.lastIndexOf('/');
            String bare = slash >= 0 ? id.substring(slash + 1) : id;
            return viewIds.contains(id) || viewIds.contains(bare);
        }

        /** The node's text or description is one of our labels, as a whole. */
        public boolean labelMatches(UiNode n) {
            return matches(n.text) || matches(n.contentDesc);
        }

        /** The text is one of our labels, as a whole. */
        public boolean matches(String text) {
            if (text == null || text.isEmpty()) return false;
            List<String> w = SafetyFloor.words(text);
            return !w.isEmpty() && labels.contains(w);
        }
    }

    private static List<String> ids(String... ids) {
        return Arrays.asList(ids);
    }

    // TvSettings: about_build "Build" / "الإصدار"; phone Settings: build_number "Build number" / "رقم الإصدار".
    // Arabic TvSettings also calls the Android version row "الإصدار": FullAccessSetup picks the row that shows the
    // build string, else the last match (Build follows Version in AOSP's device_info_settings.xml).
    public static final Target BUILD = new Target("Build", ids(), "Build", "Build number", "الإصدار", "رقم الإصدار",
            "رقم النسخة", "رقم البنية");
    // TvSettings device_pref_category_title.
    public static final Target DEVICE_PREFERENCES = new Target("Device Preferences", ids(), "Device Preferences",
            "تفضيلات الأجهزة", "تفضيلات الجهاز");
    // TvSettings about_preference "About" / "لمحة".
    public static final Target ABOUT = new Target("About", ids(), "About", "لمحة", "حول", "لمحة عن الجهاز");
    // TvSettings system_developer_options.
    public static final Target DEVELOPER_OPTIONS = new Target("Developer options", ids(), "Developer options",
            "خيارات مطور البرامج", "خيارات المطورين");
    // SettingsLib enable_adb "USB debugging" / "تصحيح أخطاء USB"; some TVs say "Android debugging".
    public static final Target USB_DEBUGGING = new Target("USB debugging", ids(), "USB debugging", "Android debugging",
            "تصحيح أخطاء USB", "تصحيح أخطاء Android");
    // SettingsLib adb_warning_title and SystemUI usb_debugging_title share these words.
    public static final Target ALLOW_USB_DEBUGGING_TITLE = new Target("Allow USB debugging?", ids(),
            "Allow USB debugging?", "هل تريد السماح بتصحيح أخطاء USB؟", "السماح بتصحيح أخطاء USB؟");
    // TvSettings' AdbDialog is a leanback GuidedStep: ACTION_ID_YES is android:string/ok ("OK" / "حسنًا").
    // Matched by label only: Cancel has the same view id (guidedactions_item_title, or button2 in an AlertDialog).
    public static final Target DIALOG_OK = new Target("OK", ids(),
            "OK", "حسنًا", "حسنا", "موافق", "موافقة");
    // SystemUI usb_debugging_always, in framework's always_use_checkbox (android:id/alwaysUse).
    public static final Target ALWAYS_ALLOW = new Target("Always allow from this computer", ids("android:id/alwaysUse"),
            "Always allow from this computer", "السماح دائمًا من هذا الكمبيوتر", "السماح دائما من هذا الكمبيوتر");
    // SystemUI usb_debugging_allow "Allow" / "سماح", the alert's positive button (android:id/button1).
    public static final Target ALLOW = new Target("Allow", ids("android:id/button1"), "Allow", "سماح", "السماح");

    /** 16 colon-separated hex pairs, as the prompt shows a key's MD5 fingerprint. */
    private static final Pattern FINGERPRINT = Pattern.compile(
            "(?<![0-9A-Fa-f]|[0-9A-Fa-f]:)([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){15})(?![0-9A-Fa-f]|:[0-9A-Fa-f])");

    /**
     * The fingerprints in the text (uppercase), in order, without repeats. Bidi marks are ignored (the Arabic
     * prompt wraps text in them); a longer run of pairs is not a fingerprint.
     */
    public static List<String> fingerprints(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String clean = text.replaceAll("[\\u200E\\u200F\\u061C\\u202A-\\u202E\\u2066-\\u2069]", "");
        Matcher m = FINGERPRINT.matcher(clean);
        while (m.find()) {
            String f = m.group(1).toUpperCase(Locale.ROOT);
            if (!out.contains(f)) out.add(f);
        }
        return out;
    }
}
