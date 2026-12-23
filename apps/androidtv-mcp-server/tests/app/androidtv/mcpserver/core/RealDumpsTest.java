package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.util.List;
import java.util.Map;

/**
 * The pipeline on real node dumps from the owner's MiTV (Android 10), captured through the server's own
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
        T.eq("good", s.tree.wire);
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
        T.eq("horizontal", yt.rowOrientation.wire);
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
        T.eq("good", s.tree.wire);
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
            T.eq("opaque", s.tree.wire);
            T.eq(0L, ((Number) perception(s).get("labeled_focusables")).longValue());
            T.eq(10L, ((Number) perception(s).get("unlabeled_focusables")).longValue());
            T.eq("com.google.android.youtube.tv", s.packageName); // YouTube Music runs in YouTube's activity
            T.eq("", s.focus.get("label"));
        }
    }

    public void testPrimeIsOpaque() {
        Snapshot s = build("prime");
        T.eq("opaque", s.tree.wire);
        T.eq(6L, ((Number) perception(s).get("unlabeled_focusables")).longValue());
    }

    public void testNetflixAndLiveVideoAreNone() {
        Snapshot n = build("netflix");
        T.eq("none", n.tree.wire);
        T.eq(null, n.focus); // the focused player view is invisible
        Snapshot tv = build("tvplus");
        T.eq("none", tv.tree.wire);
        T.eq(0, list(tv, "elements").size());
    }

    public void testTvPlusChannelOverlay() {
        Snapshot s = build("tvplus_menu");
        T.eq("good", s.tree.wire);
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

    public void testMovieBoxProUnlabeledIconsGetIdAndPositionHints() {
        // MovieBoxPro's top bar: download, TV guide, search and favorites are unlabeled icons with view ids.
        Snapshot s = build("movieboxpro");
        Map<String, String> hints = new java.util.LinkedHashMap<>();
        for (Snapshot.Item it : s.items.values()) if (it.labelHint != null) hints.put(it.labelHint, it.label);
        T.check(hints.containsKey("search") && hints.containsKey("tv guide") && hints.containsKey("favorite")
                && hints.containsKey("download"), "hints: " + hints);
        for (String label : hints.values()) T.eq("", label); // hints only for unlabeled elements
        // Cards without a meaningful id get none; labeled elements never carry one.
        for (Map<String, Object> e : list(s, "elements")) {
            if (!"".equals(e.get("label"))) T.check(!e.containsKey("label_hint"), "labeled: " + e);
        }
        T.eq("partial", s.tree.wire);
        T.eq(15L, ((Number) perception(s).get("labeled_focusables")).longValue()); // 9 labels + 6 id hints
        T.contains((String) perception(s).get("hint"), "view-id hint");
        String text = Render.snapshot(s.json, null);
        T.contains(text, "button (unlabeled; id \"search\"; top left, 4th of 11 from left)");
        T.contains(text, "card (unlabeled; bottom left, 1st of 7 from left)");
    }

    public void testIdWords() {
        T.eq("search btn", ElementNamer.idWords("com.example:id/search_btn"));
        T.eq("tv guide", ElementNamer.idWords("com.movieboxpro.androidtv:id/ivTvGuide"));
        T.eq("meida track", ElementNamer.idWords("pkg:id/tv_meidaTrack"));
        T.eq("bottom controller more", ElementNamer.idWords("pkg:id/ll_bottom_controller_more"));
        T.eq("play", ElementNamer.idWords("pkg:id/ic_iv_play".replace("ic_iv", "iv")));
        T.eq("srtcelsect", ElementNamer.idWords("pkg:id/tv_srtcelsect"));
        T.eq("pin entry", ElementNamer.idWords("pkg:id/PINEntry"));
        T.eq(null, ElementNamer.idWords(null));
        T.eq(null, ElementNamer.idWords("pkg:id/main_container"));
        T.eq(null, ElementNamer.idWords("pkg:id/content"));
        T.eq(null, ElementNamer.idWords("pkg:id/item_42"));
        T.eq("iv", ElementNamer.idWords("pkg:id/iv")); // a lone widget word stays
    }

    public void testPlayerOverlayIconsMakeAnOpaqueTreeActionable() {
        // An overlay of unlabeled id'd icons over a full-screen video view: the video surface gets no hint.
        UiNode root = SnapshotTest.node("r", "android.widget.FrameLayout", 0, 0, 1920, 1080);
        UiNode video = SnapshotTest.node("v", "android.widget.FrameLayout", 0, 0, 1920, 1080);
        video.viewId = "pkg:id/video_view";
        video.focusable = true;
        root.children.add(video);
        String[] ids = {"iv_play", "tv_srtcelsect", "iv_media_quality"};
        for (int i = 0; i < ids.length; i++) {
            UiNode b = SnapshotTest.node("b" + i, "android.widget.ImageView", 227 + i * 180, 816, 407 + i * 180, 944);
            b.focusable = true;
            b.clickable = true;
            b.viewId = "pkg:id/" + ids[i];
            b.focused = i == 0;
            root.children.add(b);
        }
        Snapshot s = SnapshotBuilder.build(SnapshotTest.screen("pkg", "pkg.Player", root), new RefRegistry(),
                SnapshotTest.options());
        T.eq("partial", s.tree.wire); // three id'd icons of four focusables: no longer opaque, so refs can be used
        for (Snapshot.Item it : s.items.values()) {
            if (it.bounds[2] - it.bounds[0] == 1920) T.eq(null, it.labelHint);
        }
        T.contains(Render.snapshot(s.json, null), "Focused: [1] button (unlabeled) (row 0) id \"play\"");
    }
}
