package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;
import static app.androidtv.mcpserver.core.SnapshotTest.button;
import static app.androidtv.mcpserver.core.SnapshotTest.carousel;
import static app.androidtv.mcpserver.core.SnapshotTest.node;
import static app.androidtv.mcpserver.core.SnapshotTest.screen;
import static app.androidtv.mcpserver.core.SnapshotTest.text;

import java.util.Arrays;

/** The safety floor's classifier (section 9.2): English and Arabic positives, false positives, Settings rules. */
public class SafetyFloorTest {
    static final String MOVIES = "com.google.android.videos";
    static final String SETTINGS = "com.android.tv.settings";

    static Snapshot build(UiScreen s) {
        return SnapshotBuilder.build(s, new RefRegistry(), SnapshotTest.options());
    }

    static Snapshot.Item item(Snapshot s, String label) {
        for (Snapshot.Item it : s.items.values()) if (it.label.equals(label)) return it;
        throw new AssertionError("no element labeled " + label);
    }

    /** One focused button with this label on a screen of pkg, plus some text. */
    static Snapshot.Item press(String pkg, String label, String... texts) {
        UiNode b = button("b", label, 100, 100, 500, 160);
        b.focused = true;
        UiNode[] nodes = new UiNode[texts.length + 1];
        nodes[0] = b;
        for (int i = 0; i < texts.length; i++) nodes[i + 1] = text("t" + i, texts[i], 100, 300 + i * 60, 900, 350 + i * 60);
        Snapshot s = build(screen(pkg, pkg + ".Main", nodes));
        last = s;
        return item(s, label);
    }

    private static Snapshot last;

    static SafetyFloor.Flag flag(String pkg, String label, String... texts) {
        Snapshot.Item it = press(pkg, label, texts);
        return SafetyFloor.classify(last, it);
    }

    static void flagged(String category, String label, String... matched) {
        SafetyFloor.Flag f = flag(MOVIES, label);
        T.check(f != null, "expected " + category + " for " + label);
        T.eq(category, f.category);
        if (matched.length > 0) T.eq(Arrays.asList(matched), f.matched);
    }

    static void harmless(String label) {
        SafetyFloor.Flag f = flag(MOVIES, label);
        T.check(f == null, "expected no flag for " + label + " but got " + f);
    }

    public void testNormalization() {
        T.eq("اشتر الان", SafetyFloor.normalize("اشترِ الآن"));
        T.eq("انشاء حساب", SafetyFloor.normalize("إنشاء حساب"));
        T.eq("تجربه مجانيه", SafetyFloor.normalize("تجربة مجانية"));
        T.eq("مستشفي", SafetyFloor.normalize("مستشفى"));
        T.eq("3.99 ر.س", SafetyFloor.normalize("٣٫٩٩ ر.س"));
        T.eq("سلام", SafetyFloor.normalize("ســـلام")); // tatweel
        T.eq("who's", SafetyFloor.normalize("Who’s"));
        T.eq(Arrays.asList("rent", "hd", "3", "99"), SafetyFloor.words("Rent HD $3.99"));
    }

    public void testEnglishPositives() {
        flagged("purchase", "Rent HD $3.99", "rent", "$3.99");
        flagged("purchase", "Buy movie");
        flagged("purchase", "Pay now");
        flagged("purchase", "Checkout");
        flagged("purchase", "Place order");
        flagged("purchase", "$4.99");
        flagged("purchase", "SD · SAR 15", "sar 15");
        flagged("purchase", "From 15 SAR");
        flagged("purchase", "€9,99 / month");
        flagged("subscription", "Subscribe");
        flagged("subscription", "Start free trial", "free trial");
        flagged("subscription", "Upgrade to Premium");
        flagged("subscription", "Join now");
        flagged("subscription", "Choose a plan");
        flagged("subscription", "Membership");
        flagged("sign_in_out", "Sign in");
        flagged("sign_in_out", "SIGN OUT");
        flagged("sign_in_out", "Log in with your phone");
        flagged("sign_in_out", "Sign up");
        flagged("sign_in_out", "Register");
        flagged("sign_in_out", "Remove account");
        flagged("account_switch", "Switch profile");
        flagged("account_switch", "Add account");
        flagged("account_switch", "Manage profiles");
        flagged("account_switch", "Who’s watching?");
    }

    public void testArabicPositives() {
        flagged("purchase", "اشترِ الآن", "اشتر");
        flagged("purchase", "شراء بدقة عالية");
        flagged("purchase", "استئجار الفيلم");
        flagged("purchase", "ادفع الآن");
        flagged("purchase", "إتمام الطلب");
        flagged("purchase", "٣٫٩٩ ر.س", "3.99 ر.س");
        flagged("purchase", "السعر ١٥ ريال");
        flagged("purchase", "بالشراء");
        flagged("subscription", "اشترك الآن", "اشترك");
        flagged("subscription", "الاشتراك الشهري", "اشتراك"); // longest wins over the purchase stem
        flagged("subscription", "تجربة مجانية لمدة شهر");
        flagged("subscription", "ترقية الحساب");
        flagged("subscription", "العضوية");
        flagged("sign_in_out", "تسجيل الدخول");
        flagged("sign_in_out", "تسجيل الخروج");
        flagged("sign_in_out", "انشاء حساب جديد"); // alef forms unified
        flagged("account_switch", "تبديل الحساب");
        flagged("account_switch", "الملف الشخصي");
        flagged("account_switch", "من يشاهد؟");
    }

    public void testReviewGaps() {
        flagged("sign_in_out", "تسجيل دخول"); // no "ال" on the second word
        flagged("sign_in_out", "تسجيل للدخول");
        flagged("sign_in_out", "سجّل الدخول", "سجّل الدخول");
        flagged("sign_in_out", "سجل دخول");
        flagged("sign_in_out", "تسجيل خروج");
        flagged("sign_in_out", "تسجيل الخروج من الحساب");
        flagged("sign_in_out", "خروج", "خروج"); // standalone label
        flagged("sign_in_out", "الخروج");
        flagged("purchase", "استأجر الآن", "استأجر");
        flagged("purchase", "استاجر");
        flagged("purchase", "تأجير الفيلم", "تأجير");
        flagged("purchase", "تاجير");
        flagged("purchase", "استيجار"); // hamza carrier written as ي
        flagged("purchase", "Install");
        flagged("purchase", "تثبيت");
        flagged("subscription", "See plans");
        flagged("subscription", "Try it free", "try it free");
        flagged("subscription", "Try free for 7 days");
        flagged("sign_in_out", "Log off");
        flagged("sign_in_out", "Sign off");
        T.eq("مسووله", SafetyFloor.normalize("مسؤولة"));
        T.eq("مسوول", SafetyFloor.normalize("مسؤول"));
        T.eq("سايل", SafetyFloor.normalize("سائل"));
        T.eq("شراء", SafetyFloor.normalize("شراء")); // a bare hamza stays
    }

    public void testReviewGapsBenign() {
        harmless("خروج من التطبيق"); // inside longer text "خروج" is not a sign-out
        harmless("الخروج إلى النهار");
        harmless("Exit");
        harmless("Installed apps");
        harmless("Uninstalled");
        harmless("Planner");
        harmless("Free to watch");
        harmless("Try again");
        harmless("Log of events");
        harmless("شراكة"); // partnership: not the purchase word شراء
        harmless("شراب");
        harmless("تسجيل المشاهدة"); // "watch history", not sign-in
        harmless("سجل المشاهدة");
        harmless("ثبات"); // shares letters with تثبيت, not its start
        harmless("مسؤول");
        harmless("أجر"); // wage/reward, not a rental
    }

    private static UiNode field(String viewId, String hint, int inputType, int maxLength) {
        UiNode n = new UiNode();
        n.editable = true;
        n.viewId = viewId == null ? null : "com.example:id/" + viewId;
        n.hint = hint;
        n.inputType = inputType;
        n.maxLength = maxLength;
        return n;
    }

    public void testPinAndPasswordFieldsByNameAndLength() {
        T.check(field("pin_entry", null, 0x01, -1).isSensitive(), "view id pin_entry");
        T.check(field("etPinCode", null, 0x01, -1).isSensitive(), "view id camelCase");
        T.check(field("PINEntry", null, 0x01, -1).isSensitive(), "view id caps");
        T.check(field("passcode", null, 0x01, -1).isSensitive(), "passcode");
        T.check(field("new_password2", null, 0x01, -1).isSensitive(), "password2");
        T.check(field(null, "Enter PIN", 0x01, -1).isSensitive(), "hint Enter PIN");
        T.check(field(null, "Password", 0x01, -1).isSensitive(), "hint Password");
        T.check(field(null, "أدخل كلمة المرور", 0x01, -1).isSensitive(), "Arabic password");
        T.check(field(null, "الرمز السري", 0x01, -1).isSensitive(), "Arabic secret code");
        T.check(field(null, "رمز PIN", 0x01, -1).isSensitive(), "Arabic PIN");
        T.check(field(null, null, 0x02, 4).isSensitive(), "4-digit number field");
        T.check(field(null, null, 0x02, 6).isSensitive(), "6-digit number field");
        // Not secrets.
        T.check(!field("search_src_text", "Search", 0x01, -1).isSensitive(), "search");
        T.check(!field("spinner", null, 0x01, -1).isSensitive(), "spinner");
        T.check(!field(null, "Pinned channels", 0x01, -1).isSensitive(), "pinned");
        T.check(!field(null, "Shipping address", 0x01, -1).isSensitive(), "shipping");
        T.check(!field(null, "رمز البحث", 0x01, -1).isSensitive(), "Arabic search code");
        T.check(!field(null, null, 0x02, 3).isSensitive(), "3-digit number (a channel)");
        T.check(!field(null, null, 0x02, 10).isSensitive(), "phone-length number");
        T.check(!field(null, null, 0x01, 4).isSensitive(), "4-char text");
        UiNode label = field("pin_label", "Enter PIN", 0x01, -1);
        label.editable = false;
        T.check(!label.isSensitive(), "a label next to the field is not a field");
    }

    public void testPinFieldByHintIsMaskedAndBlocked() {
        UiNode f = node("pinbox", "android.widget.EditText", 100, 100, 600, 180);
        f.editable = true;
        f.focusable = true;
        f.focused = true;
        f.inputType = 0x02;
        f.maxLength = 4;
        f.text = "1234";
        f.actions = UiNode.ACT_FOCUS | UiNode.ACT_SET_TEXT;
        Snapshot s = build(screen(MOVIES, MOVIES + ".Pin", f));
        Snapshot.Item it = s.focused();
        T.eq(true, it.sensitive);
        T.eq(UiNode.MASK, it.value);
        T.check(!Json.write(s.json).contains("1234"), "the PIN never leaves");
        T.eq("policy-blocked", ((java.util.Map<?, ?>) SafetyFloor.typingBlocked(it).structured.get("error")).get("code"));
    }

    /** A one-digit box (EditText) at x. */
    private static UiNode box(String id, int x, int maxLength, String digit) {
        UiNode b = node(id, "android.widget.EditText", x, 400, x + 90, 500);
        b.editable = true;
        b.focusable = true;
        b.inputType = 0x02;
        b.maxLength = maxLength;
        b.text = digit;
        b.actions = UiNode.ACT_FOCUS | UiNode.ACT_SET_TEXT;
        return b;
    }

    public void testSplitPinBoxesAreMaskedAndBlocked() {
        UiNode row = node("pin_row", "android.widget.LinearLayout", 600, 400, 1200, 500);
        String[] digits = {"7", "3", "9", "1"};
        for (int i = 0; i < 4; i++) row.children.add(box("d" + i, 600 + i * 100, 1, digits[i]));
        row.children.get(0).focused = true;
        Snapshot s = build(screen(MOVIES, MOVIES + ".ParentalPin", row));
        String json = Json.write(s.json);
        T.check(!json.contains("\"7\"") && !json.contains("\"3\"") && !json.contains("\"9\""), "no digit leaves: " + json);
        Snapshot.Item it = s.focused();
        T.eq(true, it.sensitive);
        T.eq(UiNode.MASK, it.value);
        T.eq("policy-blocked", ((java.util.Map<?, ?>) SafetyFloor.typingBlocked(it).structured.get("error")).get("code"));
        // Boxes without a max length, each in a wrapper: small and square, one character each.
        UiNode row2 = node("code", "android.widget.LinearLayout", 600, 400, 1200, 500);
        for (int i = 0; i < 6; i++) {
            UiNode wrap = node("w" + i, "android.widget.FrameLayout", 600 + i * 100, 400, 690 + i * 100, 500);
            wrap.children.add(box("e" + i, 600 + i * 100, -1, "5"));
            row2.children.add(wrap);
        }
        UiNode.markSplitPins(row2);
        for (UiNode w : row2.children) {
            T.check(w.children.get(0).isSensitive(), "wrapped box");
            T.eq(UiNode.MASK, w.children.get(0).text);
        }
        // Dumps and fixtures never carry them either.
        UiScreen dump = screen(MOVIES, MOVIES + ".ParentalPin", node("r", "android.widget.LinearLayout", 0, 0, 1, 1));
        for (int i = 0; i < 4; i++) dump.windows.get(0).root.children.add(box("f" + i, 600 + i * 100, 1, "8"));
        T.check(!Json.write(UiJson.write(dump)).contains("\"8\""), "dump masked");
    }

    public void testOtherBoxGroupsAreNotPins() {
        // Three boxes (a time, a channel) or seven: not a PIN.
        for (int count : new int[] {3, 7}) {
            UiNode row = node("row", "android.widget.LinearLayout", 0, 400, 1920, 500);
            for (int i = 0; i < count; i++) row.children.add(box("d" + i, i * 100, 1, "2"));
            UiNode.markSplitPins(row);
            for (UiNode b : row.children) T.check(!b.isSensitive(), count + " boxes");
        }
        // Four ordinary wide text fields of a form.
        UiNode form = node("form", "android.widget.LinearLayout", 0, 0, 1920, 1080);
        for (int i = 0; i < 4; i++) {
            UiNode f = node("f" + i, "android.widget.EditText", 200, i * 100, 1200, i * 100 + 80);
            f.editable = true;
            f.text = "x";
            form.children.add(f);
        }
        UiNode.markSplitPins(form);
        for (UiNode f : form.children) T.check(!f.isSensitive(), "form field");
        // Four square boxes that each hold more than one character.
        UiNode grid = node("grid", "android.widget.LinearLayout", 0, 0, 1920, 1080);
        for (int i = 0; i < 4; i++) grid.children.add(box("g" + i, i * 100, -1, "ab"));
        UiNode.markSplitPins(grid);
        for (UiNode g : grid.children) T.check(!g.isSensitive(), "multi-character box");
    }

    static final String PERMS = "com.google.android.permissioncontroller";
    static final String SYSTEMUI = "com.android.systemui";

    public void testGrantingASystemPromptIsASettingsChange() {
        String q = "Allow Movies to record audio?";
        for (String allow : new String[] {"Allow", "Always allow", "Allow only while using the app", "ALLOW",
                "السماح", "السماح دائمًا", "اسمح"}) {
            SafetyFloor.Flag f = flag(PERMS, allow, q);
            T.check(f != null, "flagged: " + allow);
            T.eq("settings", f.category);
            T.eq("dialog", f.source);
        }
        T.eq("settings", flag("com.android.permissioncontroller", "Allow", q).category);
        T.eq("settings", flag("com.google.android.packageinstaller", "Allow", q).category);
        for (String deny : new String[] {"Deny", "Don't allow", "Deny & don't ask again", "عدم السماح", "رفض"}) {
            T.check(flag(PERMS, deny, q) == null, "not flagged: " + deny);
        }
        // The USB debugging prompt: Allow, OK and the "Always allow" checkbox.
        String usb = "Allow USB debugging?";
        T.eq("settings", flag(SYSTEMUI, "Allow", usb, "The computer's RSA key fingerprint is: 12:AB").category);
        T.eq("settings", flag(SYSTEMUI, "OK", usb).category);
        T.eq("settings", flag(SYSTEMUI, "موافق", "هل تريد السماح بتصحيح أخطاء USB؟").category);
        T.check(flag(SYSTEMUI, "Cancel", usb) == null, "cancel passes");
        // Other System UI screens and other apps' "Allow" buttons are not prompts.
        T.check(flag(SYSTEMUI, "OK", "Volume") == null, "a System UI OK elsewhere");
        T.check(flag(MOVIES, "Allow", "Allow notifications from friends") == null, "an app's own Allow");
    }

    public void testContinueReadsThePageOutsideSettings() {
        // A checkout or sign-up step: the page says what Continue confirms.
        SafetyFloor.Flag f = flag(MOVIES, "Continue", "Premium", "$9.99/month after your free trial");
        T.eq("subscription", f.category);
        T.eq("page", f.source);
        T.eq("purchase", flag(MOVIES, "Continue", "Total: SAR 15").category);
        T.eq("sign_in_out", flag(MOVIES, "OK", "Sign in with your Google account").category);
        T.eq("subscription", flag(MOVIES, "متابعة", "ابدأ تجربة مجانية لمدة شهر").category);
        // Arabic confirm labels ending in ta marbuta are confirm labels in Settings too.
        T.eq("settings", flag(SETTINGS, "متابعة", "إعادة ضبط المصنع؟").category);
        // An ordinary Continue / OK: nothing on the page.
        harmlessOn("Continue", "Dune: Part Two", "Episode 3 · 45 min");
        harmlessOn("OK", "No internet connection");
        harmlessOn("متابعة", "حلقة ٣");
        // Labels that merely start with "Continue" are not confirm buttons.
        T.check(flag(MOVIES, "Continue watching", "$3.99") == null || !"page".equals(
                flag(MOVIES, "Continue watching", "$3.99").source), "never read from the page");
    }

    static void harmlessOn(String label, String... texts) {
        SafetyFloor.Flag f = flag(MOVIES, label, texts);
        T.check(f == null, "expected no flag for " + label + " but got " + f);
    }

    public void testFalsePositivesStayHarmless() {
        harmless("The Social Reckoning");
        harmless("Shop");
        harmless("Playlist");
        harmless("Payday heist");
        harmless("Planet Earth II");
        harmless("Recorder");
        harmless("Top 10 in 2026");
        harmless("Episode 4");
        harmless("مطلوب حيا أو ميتا"); // "wanted" contains the letters of طلب, not at a word start
        harmless("مدفع"); // cannon, not دفع
        harmless("كلمات شامان");
    }

    public void testContextRowTitleDialogAndWindow() {
        UiNode row = node("ch", "android.widget.FrameLayout", 0, 300, 1920, 560);
        row.children.add(text("title", "Movies to rent", 0, 300, 600, 340));
        row.children.add(carousel("list", 340, "Dune", "Arrival"));
        Snapshot s = build(screen("com.google.android.tvlauncher", "com.google.android.tvlauncher.MainActivity", row));
        SafetyFloor.Flag f = SafetyFloor.classify(s, item(s, "Dune"));
        T.eq("purchase", f.category);
        T.eq("row", f.source);

        UiScreen dialog = screen(MOVIES, MOVIES + ".Main", button("ok", "OK", 800, 600, 1000, 660));
        UiScreen.Window w = new UiScreen.Window();
        w.id = 7;
        w.type = "system";
        w.layer = 5;
        w.packageName = "android";
        w.bounds = new int[] {500, 300, 1400, 800};
        w.root = node("dr", "android.widget.FrameLayout", 500, 300, 1400, 800);
        w.root.children.add(text("dt", "Confirm purchase of 1,000 coins", 520, 320, 1380, 380));
        dialog.windows.add(w);
        s = build(dialog);
        T.eq(Arrays.asList("Confirm purchase of 1,000 coins"), s.dialogTexts);
        f = SafetyFloor.classify(s, item(s, "OK"));
        T.eq("purchase", f.category);
        T.eq("dialog", f.source);

        UiScreen titled = screen(MOVIES, MOVIES + ".Main", button("go", "Continue", 100, 100, 400, 160));
        titled.windows.get(0).title = "Sign in to Movies";
        s = build(titled);
        f = SafetyFloor.classify(s, item(s, "Continue"));
        T.eq("sign_in_out", f.category);
        T.eq("window", f.source);
    }

    public void testProfilePickerFlagsEveryElement() {
        SafetyFloor.Flag f = flag("com.example.tv", "Sara", "Who's watching?");
        T.eq("account_switch", f.category);
        T.eq("picker", f.source);
        T.eq(Arrays.asList("Sara"), f.matched);
        T.eq("account_switch", flag("com.example.tv", "Kids", "من يشاهد؟").category);
        T.eq(null, flag("com.example.tv", "Sara", "Watching now"));
    }

    public void testRealLauncherHasNoFlags() {
        Snapshot s = RealDumpsTest.build("launcher");
        for (Snapshot.Item it : s.items.values()) {
            SafetyFloor.Flag f = SafetyFloor.classify(s, it);
            T.check(f == null, "launcher [" + it.ref + "] flagged: " + f);
        }
        // Includes the "Shop" tab, "The Social Reckoning" and the top bar's "Settings, button" (opening Settings is
        // not a change: decided in SafetyFloor's class comment).
        T.eq("Shop", s.items.get(3).label);
        T.eq("Settings, button", s.items.get(6).label);
    }

    public void testSettingsMenuNavigationIsNotFlagged() {
        Snapshot s = RealDumpsTest.build("settings");
        for (Snapshot.Item it : s.items.values()) {
            SafetyFloor.Flag f = SafetyFloor.classify(s, it);
            T.check(f == null, "settings [" + it.ref + "] flagged: " + f); // "Accounts & Sign In" opens a page
        }
    }

    public void testSettingsRules() {
        UiNode sw = node("sw", "android.widget.Switch", 1200, 300, 1900, 380);
        sw.focusable = true;
        sw.checkable = true;
        sw.checked = true;
        sw.text = "Bluetooth";
        Snapshot s = build(screen(SETTINGS, SETTINGS + ".Main", sw));
        SafetyFloor.Flag f = SafetyFloor.classify(s, item(s, "Bluetooth"));
        T.eq("settings", f.category);
        T.eq(Arrays.asList("Bluetooth"), f.matched);

        // A Settings row that flips the Switch drawn inside it (seen on the MiTV: Sound > System sounds).
        UiNode row = node("row", "android.widget.LinearLayout", 1200, 182, 1920, 278);
        row.focusable = true;
        row.clickable = true;
        row.focused = true;
        row.children.add(text("rt", "System sounds", 1240, 200, 1600, 260));
        UiNode inner = node("sw2", "android.widget.Switch", 1714, 203, 1808, 257);
        inner.checkable = true;
        inner.checked = true;
        inner.text = "ON";
        row.children.add(inner);
        s = build(screen(SETTINGS, SETTINGS + ".Main", row));
        f = SafetyFloor.classify(s, item(s, "System sounds"));
        T.eq("settings", f.category);
        T.eq(Arrays.asList("System sounds"), f.matched);
        T.eq("settings", SafetyFloor.classify(s, item(s, "ON")).category);

        T.eq("settings", flag(SETTINGS, "Factory reset").category);
        T.eq("settings", flag(SETTINGS, "Clear data").category);
        T.eq("settings", flag(SETTINGS, "Uninstall").category);
        T.eq("settings", flag(SETTINGS, "Forget network").category);
        T.eq("settings", flag(SETTINGS, "Turn off").category);
        T.eq("settings", flag(SETTINGS, "حذف").category);
        T.eq("settings", flag(SETTINGS, "إعادة ضبط المصنع").category);
        T.eq("sign_in_out", flag(SETTINGS, "Sign out").category);
        T.eq("sign_in_out", flag(SETTINGS, "Remove account").category);
        T.eq("account_switch", flag(SETTINGS, "Add account").category);
        // Menu entries that only open a page.
        T.eq(null, flag(SETTINGS, "Accounts & Sign In"));
        T.eq(null, flag(SETTINGS, "Device Preferences"));
        T.eq(null, flag(SETTINGS, "Display & Sound"));
        T.eq(null, flag(SETTINGS, "Apps"));
        // Confirm buttons read the page's question.
        T.eq("sign_in_out", flag(SETTINGS, "OK", "Remove account?").category);
        T.eq("settings", flag(SETTINGS, "Continue", "This will reset your TV to factory settings").category);
        T.eq(null, flag(SETTINGS, "OK", "Screen saver starts after 15 minutes"));
        // Outside Settings the same toggle is not a settings change.
        s = build(screen(MOVIES, MOVIES + ".Main", sw));
        T.eq(null, SafetyFloor.classify(s, item(s, "Bluetooth")));
    }

    public void testOpaqueScreensAreNotClassified() {
        UiNode big = node("v", "android.view.View", 0, 0, 1920, 1080);
        big.focusable = true;
        big.focused = true;
        Snapshot s = build(screen("com.google.android.youtube.tv", "x.Main", big));
        T.eq("none", s.tree.wire);
        T.eq(null, SafetyFloor.classify(s, s.focused()));
    }

    public void testTypingIntoPasswordFieldsIsBlocked() {
        UiNode pw = node("pw", "android.widget.EditText", 100, 100, 900, 160);
        pw.editable = true;
        pw.focusable = true;
        pw.password = true;
        pw.hint = "Password";
        UiNode q = node("q", "android.widget.EditText", 100, 200, 900, 260);
        q.editable = true;
        q.focusable = true;
        q.hint = "Search";
        Snapshot s = build(screen(MOVIES, MOVIES + ".Main", pw, q));
        ToolResult r = SafetyFloor.typingBlocked(item(s, "Password"));
        T.eq("policy-blocked", Fixtures.map(r.structured.get("error")).get("code"));
        T.contains(r.text, "Ask the user to enter it with the remote");
        T.eq(null, SafetyFloor.typingBlocked(item(s, "Search")));
        T.eq(null, SafetyFloor.classifySubmit(s, item(s, "Search")));
        UiNode login = node("l", "android.widget.EditText", 100, 300, 900, 360);
        login.editable = true;
        login.focusable = true;
        login.hint = "Email to sign in";
        s = build(screen(MOVIES, MOVIES + ".Main", login));
        T.eq("sign_in_out", SafetyFloor.classifySubmit(s, item(s, "Email to sign in")).category);
    }

    public void testLinksUseTheSameWords() {
        T.eq("subscription", LinkSafety.classify("https://x.com/?q=" + "الاشتراك", "x").category);
        T.eq("purchase", LinkSafety.classify("https://x.com/p?price=" + "٣٫٩٩+ر.س", "x").category);
    }

    public void testUnlabeledElementIsClassifiedByItsViewId() {
        UiNode b = SnapshotTest.node("b", "android.widget.ImageView", 100, 100, 200, 200);
        b.focusable = true;
        b.clickable = true;
        b.focused = true;
        b.viewId = "com.example:id/btn_subscribe";
        Snapshot s = build(screen(MOVIES, MOVIES + ".Main", b, button("x", "Trailer", 300, 100, 600, 160)));
        Snapshot.Item it = s.focused();
        T.eq("", it.label);
        SafetyFloor.Flag f = SafetyFloor.classify(s, it);
        T.check(f != null, "flagged by its id");
        T.eq("subscription", f.category);
        T.eq("id", f.source);
        T.contains((String) map(map(map(Confirmations.needsConfirmation(f, s, it, "Select [1]", "retry").structured
                .get("error")).get("details")).get("confirmation")).get("summary"), "its view id matched");
        // A harmless id passes.
        b.viewId = "com.example:id/btn_trailer";
        Snapshot s2 = build(screen(MOVIES, MOVIES + ".Main", b, button("x", "Trailer", 300, 100, 600, 160)));
        T.eq(null, SafetyFloor.classify(s2, s2.focused()));
    }
}
