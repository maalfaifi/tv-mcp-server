package app.tvpilot.daemon.core;

import java.util.Arrays;
import java.util.Collections;

/**
 * The navigator on a fake Google TV home screen, including the prototype navigator's tests (ported from
 * prototype/tests/test_offline.py: other row, left and up, leave the top row first, fixed-focus carousel).
 */
public class NavigatorTest {
    private final GridTv tv = new GridTv();
    private final RefRegistry registry = new RefRegistry();
    private final Navigator.Tv nav = tv.nav(registry);

    private Snapshot look() throws Exception {
        return nav.look();
    }

    static Snapshot.Item item(Snapshot s, String label) {
        return SafetyFloorTest.item(s, label);
    }

    private Navigator.Result go(String label) throws Exception {
        Snapshot s = look();
        return new Navigator(nav).focus(s, item(s, label));
    }

    // ------------------------------------------------------------------------------------- ported from the prototype

    public void testReachesCardInOtherRow() throws Exception {
        Navigator.Result r = go("Shahid");
        T.check(r.ok, r.message);
        T.eq("Shahid", tv.focusedLabel());
        T.check(tv.keys.size() <= 4, "keys " + tv.keys);
    }

    public void testReachesCardMovingLeftAndUp() throws Exception {
        tv.focusOn("T4");
        Navigator.Result r = go("Netflix");
        T.check(r.ok, r.message);
        T.eq("Netflix", tv.focusedLabel());
        T.eq(1, tv.rows().get(0).sel);
    }

    public void testLeavesTopRowBeforeMovingSideways() throws Exception {
        // On Google TV, RIGHT on the top tab bar switches tabs, so go DOWN first.
        Navigator.Result r = go("Shahid");
        T.check(r.ok, r.message);
        T.eq("DOWN", tv.keys.get(0));
        T.eq(0, tv.tab); // never switched the page on the way
    }

    public void testFixedFocusCarouselScrollsUnderFocus() throws Exception {
        // Google TV rows keep focus in the first slot and scroll items under it.
        tv.focusOn("Coyote");
        Navigator.Result r = go("The Social Reckoning");
        T.check(r.ok, r.message);
        T.eq(Arrays.asList("RIGHT", "RIGHT", "RIGHT"), tv.keys);
        T.eq("The Social Reckoning", tv.focusedLabel());
    }

    public void testFixedFocusCarouselSteppedOneKeyAtATime() throws Exception {
        tv.focusOn("Coyote");
        tv.dropEvery = 2; // the batch loses keys; the stepped rung finishes the job
        Navigator.Result r = go("The Social Reckoning");
        T.check(r.ok, r.message);
        T.eq("stepped", r.rung);
        T.eq("The Social Reckoning", tv.focusedLabel());
    }

    // ------------------------------------------------------------------------------------- the ladder

    public void testAlreadyFocusedCostsNothing() throws Exception {
        Navigator.Result r = go("Home");
        T.check(r.ok, r.message);
        T.eq("already", r.rung);
        T.eq(0, r.presses);
        T.eq(0, tv.nodeActions.size());
    }

    public void testAccessibilityFocusWhenTheAppHonoursIt() throws Exception {
        tv.a11yFocus = true;
        Navigator.Result r = go("Becky");
        T.check(r.ok, r.message);
        T.eq("accessibility", r.rung);
        T.eq("worked", r.accessibility);
        T.eq(0, r.presses);
        T.eq(Collections.emptyList(), tv.keys);
        T.eq("Becky", tv.focusedLabel());
        T.eq(1, r.looks);
    }

    public void testIgnoredAccessibilityFocusFallsBackToAPredictedPath() throws Exception {
        Navigator.Result r = go("Buy Movie"); // Home tab -> row 1, index 3
        T.check(r.ok, r.message);
        T.eq("ignored", r.accessibility);
        T.eq("predicted", r.rung);
        T.eq("DOWN, RIGHT x3", r.keys);
        T.eq(4, r.presses);
        T.eq(3, r.looks); // after the accessibility try, then one per leg
    }

    public void testPredictionCountsRowsInBetween() throws Exception {
        Navigator.Result r = go("T3");
        T.check(r.ok, r.message);
        T.eq("predicted", r.rung);
        T.eq("DOWN x3, RIGHT x2", r.keys);
    }

    public void testRowMemoryMakesTheSecondLegUseTheObservedPosition() throws Exception {
        tv.rows().get(2).sel = 3; // Trending remembers T4
        Navigator.Result r = go("T1");
        T.check(r.ok, r.message);
        T.eq("predicted", r.rung);
        T.eq("DOWN x3, LEFT x3", r.keys);
    }

    public void testWithoutRowMemoryLandingOnTheNearestColumnStillWorks() throws Exception {
        tv.rememberRow = false;
        tv.focusOn("Prime Video");
        Navigator.Result r = go("T2");
        T.check(r.ok, r.message);
        T.eq("T2", tv.focusedLabel());
    }

    public void testTabBarTargetSwitchesTabsAlongTheBar() throws Exception {
        Navigator.Result r = go("Apps");
        T.check(r.ok, r.message);
        T.eq(2, tv.tab);
        T.eq("RIGHT x2", r.keys);
        // and back
        Snapshot s = look();
        r = new Navigator(nav).focus(s, item(s, "Home"));
        T.check(r.ok, r.message);
        T.eq(0, tv.tab);
    }

    public void testDeadEndSaysWhereFocusStoppedByRefOnly() throws Exception {
        tv.focusOn("Netflix");
        tv.walls.add("DOWN@1");
        Snapshot s = look();
        Snapshot.Item target = item(s, "Wishes");
        Navigator.Result r = new Navigator(nav).focus(s, target);
        T.check(!r.ok, "unreachable");
        T.eq("dead-end", r.failure);
        T.check(r.committed, "keys were sent");
        int at = item(r.last, "Netflix").ref;
        T.contains(r.message, "Focus stopped at [" + at + "] (dead end after DOWN, 2 presses in all)");
        T.contains(r.message, "the target [" + target.ref + "]");
        T.contains(r.message, "another row");
        T.check(!r.message.contains("Netflix") && !r.message.contains("Wishes"), "refs only: " + r.message);
    }

    public void testLoopGuardStopsCircling() throws Exception {
        tv.skipped.add("Shahid"); // the D-pad jumps over it
        tv.focusOn("Netflix");
        Navigator.Result r = go("Shahid");
        T.check(!r.ok, "unreachable by keys");
        T.check("loop".equals(r.failure) || "dead-end".equals(r.failure), r.failure);
        T.check(r.presses <= Navigator.MAX_PRESSES, "bounded");
        T.contains(r.message, "[");
    }

    public void testPressLimit() throws Exception {
        String[] many = new String[40];
        for (int i = 0; i < many.length; i++) many[i] = "M" + i;
        tv.pages.put("Home", new java.util.ArrayList<>(Collections.singletonList(new GridTv.Row("Many", many).fixedFocus())));
        tv.focusOn("M0");
        tv.dropEvery = 1; // every key is lost
        Navigator.Result r = go("M5");
        T.check(!r.ok, "nothing moves");
        T.check(r.presses <= Navigator.MAX_PRESSES, "bounded: " + r.presses);
        T.check("dead-end".equals(r.failure) || "loop".equals(r.failure), r.failure);
    }

    public void testDirectionsAreRowFirst() throws Exception {
        Snapshot s = look();
        T.eq(Arrays.asList("DOWN", "RIGHT"), Navigator.directions(item(s, "Home"), item(s, "Shahid")));
        T.eq(Arrays.asList("RIGHT"), Navigator.directions(item(s, "YouTube"), item(s, "Shahid")));
        T.eq(Arrays.asList("LEFT"), Navigator.directions(item(s, "Shahid"), item(s, "YouTube")));
        T.eq(Arrays.asList("UP", "LEFT"), Navigator.directions(item(s, "T4"), item(s, "Netflix")));
    }

    public void testRelocatePrefersFocusableMatches() throws Exception {
        Snapshot s = look();
        Snapshot.Item yt = item(s, "YouTube");
        T.eq(yt.ref, Navigator.relocate(s, yt, yt).ref);
        Snapshot.Item fake = new Snapshot.Item();
        fake.ref = 999;
        fake.label = "Shahid";
        fake.bounds = new int[] {0, 0, 10, 10};
        T.eq(item(s, "Shahid").ref, Navigator.relocate(s, fake, fake).ref);
        fake.label = "Nope";
        T.eq(null, Navigator.relocate(s, fake, fake));
    }

    public void testKeyRuns() {
        T.eq("DOWN x2, RIGHT, UP", Navigator.runs(Arrays.asList("DOWN", "DOWN", "RIGHT", "UP")));
        T.eq("", Navigator.runs(Collections.<String>emptyList()));
    }
}
