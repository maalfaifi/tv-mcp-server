package app.tvpilot.daemon.core;

import static app.tvpilot.daemon.core.Fixtures.map;

import java.util.List;
import java.util.Map;

/**
 * The pipeline on real node dumps from the owner's MiTV (Android 10), captured through the daemon's own
 * AccessibilityService with its debug DumpReceiver and redacted (account name, email, Wi-Fi name).
 */
public class RealDumpsTest {
    static Snapshot build(String fixture) {
        SnapshotBuilder.Options o = new SnapshotBuilder.Options();
        o.appLabel = p -> null;
        return SnapshotBuilder.build(Dumps.load(fixture), new RefRegistry(), o);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Snapshot s, String key) {
        return (List<Map<String, Object>>) s.json.get(key);
    }

    static Map<String, Object> perception(Snapshot s) {
        return map(s.json.get("perception"));
    }

    public void testLauncherHome() {
        Snapshot s = build("launcher");
        T.eq("good", s.tree);
        T.eq(".MainActivity", map(s.json.get("app")).get("activity"));
        T.eq("tab", s.focus.get("role"));
        T.eq("Home", s.focus.get("label"));
        List<Map<String, Object>> rows = list(s, "rows");
        T.eq(4, rows.size());
        T.eq(null, rows.get(0).get("title")); // the top bar is a y-band: search, tabs, inputs, settings, account
        T.eq(7, ((List<?>) rows.get(0).get("refs")).size());
        T.eq("Favorite Apps", rows.get(1).get("title"));
        T.eq("Recently Added", rows.get(2).get("title"));
        T.eq("YouTube: Trending", rows.get(3).get("title"));
        for (Map<String, Object> r : rows) T.eq("horizontal", r.get("orientation"));
        // The scrolling GridViews are rows, not elements; hidden rows below the fold are not listed.
        for (Map<String, Object> e : list(s, "elements")) {
            T.check(!"GridView".equals(e.get("class_name")), "containers are not elements");
            T.check(!"Shutter Island".equals(e.get("label")), "invisible cards are not elements");
        }
        T.eq(24, list(s, "elements").size());
        T.eq("card", list(s, "elements").get(7).get("role"));
        T.check(!Json.write(s.json).toLowerCase().contains("muzahm"), "fixture is redacted");
    }

    public void testElementFactsForNavigationAndTheFloor() {
        Snapshot s = build("launcher");
        T.eq(2, s.focusRef);
        Snapshot.Item home = s.focused();
        T.eq("Home", home.label);
        T.eq("tab", home.role);
        Snapshot.Item yt = s.items.get(8);
        T.eq("YouTube", yt.label);
        T.eq("Favorite Apps", yt.rowTitle);
        T.eq("horizontal", yt.rowOrientation);
        T.eq(1, s.rowIndexOf(yt));
        T.eq("com.google.android.tvlauncher", yt.windowPackage);
        T.eq("app", yt.windowType);
        T.check(yt.focusable && yt.enabled && !yt.checkable, "card flags");
        T.check(!yt.nodeId.isEmpty(), "node id kept for accessibility actions");
        T.eq(24, s.items.size());
        T.eq(4, s.rows.size());
        T.eq(java.util.Arrays.asList(8, 9, 10, 11, 12, 13, 14), s.rows.get(1).refs);
        T.check(s.texts.size() >= 1, "texts kept");
        T.eq(0, s.dialogTexts.size());
    }

    public void testSettingsMainPage() {
        Snapshot s = build("settings");
        T.eq("good", s.tree);
        // The page title reports focused but is not focusable: focus is the focusable item.
        T.eq("TV", s.focus.get("label"));
        T.eq("list_item", s.focus.get("role"));
        List<Map<String, Object>> rows = list(s, "rows");
        T.eq(1, rows.size());
        T.eq("vertical", rows.get(0).get("orientation"));
        T.eq("General Settings", rows.get(0).get("title"));
        T.eq(7, ((List<?>) rows.get(0).get("refs")).size());
        T.eq("Accounts & Sign In · owner@example.com", list(s, "elements").get(2).get("label"));
    }

    public void testYouTubeIsOpaqueEvenWithOurService() {
        for (String f : new String[] {"youtube", "youtubemusic"}) {
            Snapshot s = build(f);
            T.eq("opaque", s.tree);
            T.eq(0L, ((Number) perception(s).get("labeled_focusables")).longValue());
            T.eq(10L, ((Number) perception(s).get("unlabeled_focusables")).longValue());
            T.eq("com.google.android.youtube.tv", s.packageName); // YouTube Music runs in YouTube's activity
            T.eq("", s.focus.get("label"));
        }
    }

    public void testPrimeIsOpaque() {
        Snapshot s = build("prime");
        T.eq("opaque", s.tree);
        T.eq(6L, ((Number) perception(s).get("unlabeled_focusables")).longValue());
    }

    public void testNetflixAndLiveVideoAreNone() {
        Snapshot n = build("netflix");
        T.eq("none", n.tree);
        T.eq(null, n.focus); // the focused player view is invisible
        Snapshot tv = build("tvplus");
        T.eq("none", tv.tree);
        T.eq(0, list(tv, "elements").size());
    }

    public void testTvPlusChannelOverlay() {
        Snapshot s = build("tvplus_menu");
        T.eq("good", s.tree);
        T.eq("7763", s.focus.get("label"));
        T.eq(3, list(s, "elements").size());
        boolean hint = false;
        for (Map<String, Object> t : list(s, "texts")) if ("to open the channel list".equals(t.get("text"))) hint = true;
        T.check(hint, "overlay text is readable");
    }

    public void testEveryFixtureRendersInsideTheWrapper() {
        for (String f : new String[] {"launcher", "settings", "youtube", "youtubemusic", "prime", "netflix", "tvplus", "tvplus_menu"}) {
            Snapshot s = build(f);
            String text = Render.snapshot(s.json, null);
            String head = text.substring(0, text.indexOf("<screen_content"));
            T.check(!head.contains("\""), f + ": no quoted screen text before the wrapper");
            T.check(text.length() < 12500, f + ": rendering size");
        }
    }
}
