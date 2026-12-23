package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDump;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;
import app.androidtv.mcpserver.core.legacy.PlaybackSource;

/** Playback in snapshots, change summaries and tv_wait_for, from real media_session dumps on the fake TV. */
public class PlaybackTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public PlaybackTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private static String text(Map<String, Object> result) {
        return (String) map(((List<?>) result.get("content")).get(0)).get("text");
    }

    public void testSnapshotCarriesPlaybackAndTitleStaysInsideTheWrapper() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        Map<String, Object> r = call("snapshot", "{}");
        Map<String, Object> pb = map(map(sc(r).get("snapshot")).get("playback"));
        T.eq("playing", pb.get("state"));
        T.eq("Little Lofi Cute", pb.get("subtitle"));
        String t = text(r);
        T.contains(t, "Playback: playing in com.google.android.youtube.tv at 0:02 · actions pause, stop, next");
        int wrapper = t.indexOf("<screen_content");
        T.check(t.indexOf("Wake Up by the Ocean") > wrapper, "the title is screen content: " + t);
        T.check(t.indexOf("Playing item: ") > wrapper, "inside the wrapper");
    }

    public void testNoSessionIsNull() {
        tv.mediaDump = MediaDumpTest.dump("media_session.idle");
        Map<String, Object> r = call("snapshot", "{}");
        T.eq(null, map(sc(r).get("snapshot")).get("playback"));
        T.contains(text(r), "Playback: none");
    }

    public void testSnapshotsReuseAReadingForATtl() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        call("snapshot", "{}");
        call("snapshot", "{}");
        T.eq(1, tv.adb.reads.size());
        tv.now += TvState.PLAYBACK_TTL_MS + 1;
        call("snapshot", "{}");
        T.eq(2, tv.adb.reads.size());
    }

    public void testNoLinkMeansNoPlaybackAndNoWait() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        T.eq(null, map(sc(call("snapshot", "{}")).get("snapshot")).get("playback"));
        Map<String, Object> w = call("wait_for", "{\"condition\":\"playing\"}");
        T.eq("action-unsupported", map(sc(w).get("error")).get("code"));
    }

    public void testWaitForPlayingAndPaused() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        Map<String, Object> w = call("wait_for", "{\"condition\":\"playing\",\"timeout_s\":2}");
        T.eq(true, sc(w).get("met"));
        Map<String, Object> change = map(sc(w).get("change"));
        T.eq(false, change.get("playback_changed"));
        T.eq("playing", map(change.get("playback")).get("state"));
        Map<String, Object> timeout = call("wait_for", "{\"condition\":\"paused\",\"timeout_s\":1}");
        T.eq("timeout", map(sc(timeout).get("error")).get("code"));
        int before = tv.adb.reads.size();
        tv.mediaDump = MediaDumpTest.dump("media_session.paused");
        T.eq(true, sc(call("wait_for", "{\"condition\":\"paused\",\"timeout_s\":2}")).get("met"));
        T.check(tv.adb.reads.size() > before, "playback waits read afresh");
    }

    public void testPlaybackChangeIsSummarized() throws Exception {
        TvState plain = new TvState(tv, Platforms.standard(null), Log.NONE);
        Snapshot a = plain.snapshot();
        Snapshot b = plain.snapshot();
        T.eq(false, ChangeSummary.diff("x", a, b, 1, true).get("playback_changed"));
        b.setPlayback(MediaDump.playback(MediaDumpTest.dump("media_session.playing"), 0));
        Map<String, Object> c = ChangeSummary.diff("x", a, b, 1, true);
        T.eq(true, c.get("playback_changed"));
        Playback moved = MediaDump.playback(MediaDumpTest.dump("media_session.playing"), 260721399L + 5000);
        a.setPlayback(MediaDump.playback(MediaDumpTest.dump("media_session.playing"), 0));
        b.setPlayback(moved);
        T.eq(false, ChangeSummary.diff("x", a, b, 1, true).get("playback_changed")); // position only
        b.setPlayback(MediaDump.playback(MediaDumpTest.dump("media_session.paused"), 0));
        c = ChangeSummary.diff("x", a, b, 1, true);
        T.eq(true, c.get("playback_changed"));
        T.eq("paused", map(c.get("playback")).get("state"));
    }

    private static final String PRIME = "com.amazon.amazonvideo.livingroom";

    /** Prime in front with a player but no MediaSession (like MovieBoxPro, whose real player list this is). */
    private void playerWithoutSession(String state) {
        tv.show("prime");
        tv.uids.put(PRIME, 10091);
        tv.mediaDump = MediaDumpTest.dump("media_session.idle");
        tv.audioDump = MediaDumpTest.dump("audio.players").replace("state:started", "state:" + state);
    }

    public void testPlayerWithoutASessionIsReadFromTheAudioPlayers() {
        playerWithoutSession("started");
        Map<String, Object> r = call("snapshot", "{}");
        Map<String, Object> pb = map(map(sc(r).get("snapshot")).get("playback"));
        T.eq("playing", pb.get("state"));
        T.eq(PRIME, pb.get("package"));
        T.eq("audio", pb.get("source"));
        T.eq(null, pb.get("title"));
        T.eq(null, pb.get("position_ms"));
        T.eq(0, ((List<?>) pb.get("actions")).size());
        T.contains(text(r), "Playback: playing in " + PRIME + " · actions none · from its audio only");
        T.check(Playback.isVideoPlaying(new PlaybackSource(tv.adb, tv).get(0)), "the app in front: counts as video playing");
        T.check(!Playback.isVideoPlaying(Playback.audioOnly(Playback.State.PLAYING, null)), "an unknown app does not");
    }

    public void testSessionPlaybackSaysItsSource() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        Map<String, Object> pb = map(map(sc(call("snapshot", "{}")).get("snapshot")).get("playback"));
        T.eq("media_session", pb.get("source"));
    }

    public void testWaitForPlayingAndPausedWithoutASession() {
        playerWithoutSession("paused");
        Map<String, Object> w = call("wait_for", "{\"condition\":\"paused\",\"timeout_s\":2}");
        T.eq(true, sc(w).get("met"));
        tv.onSleep = () -> tv.audioDump = MediaDumpTest.dump("audio.players");
        w = call("wait_for", "{\"condition\":\"playing\",\"timeout_s\":3}");
        T.eq(true, sc(w).get("met"));
        T.eq("audio", map(map(sc(w).get("change")).get("playback")).get("source"));
    }

    public void testAudioFallbackOnlyForTheForegroundApp() {
        tv.uids.put(PRIME, 10091);
        tv.mediaDump = MediaDumpTest.dump("media_session.idle");
        tv.audioDump = MediaDumpTest.dump("audio.players");
        // The launcher is in front: its players (and other apps') are not read at all.
        T.eq(null, map(sc(call("snapshot", "{}")).get("snapshot")).get("playback"));
        T.check(!tv.adb.reads.contains("exec:dumpsys audio"), "no audio read on the launcher: " + tv.adb.reads);
        // Another app in front whose uid has no player.
        tv.show("youtube");
        tv.uids.put("com.google.android.youtube.tv", 10062);
        tv.now += TvState.PLAYBACK_TTL_MS + 1;
        T.eq(null, map(sc(call("snapshot", "{}")).get("snapshot")).get("playback"));
    }

    public void testAPlayingSessionWinsOverTheAudioPlayers() {
        playerWithoutSession("started");
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        Map<String, Object> pb = map(map(sc(call("snapshot", "{}")).get("snapshot")).get("playback"));
        T.eq("media_session", pb.get("source"));
        T.check(!tv.adb.reads.contains("exec:dumpsys audio"), "the session was enough");
    }

    // ---------------------------------------------------------------------------------- without ADB

    private final FakeInput input = new FakeInput();

    private Map<String, Object> standard(String tool, String args) throws Exception {
        McpServer s = RealContract.server(tv, Platforms.standard(input));
        return map(s.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\"" + tool
                + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8)).body.get("result"));
    }

    private static Map<String, Object> error(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return map(sc(r).get("error"));
    }

    public void testWithoutAdbOnlyPlayingAudioIsTold() throws Exception {
        tv.show("youtube");
        T.eq(null, map(sc(standard("snapshot", "{}")).get("snapshot")).get("playback"));
        input.audioPlaying = true;
        Map<String, Object> r = standard("snapshot", "{}");
        Map<String, Object> pb = map(map(sc(r).get("snapshot")).get("playback"));
        T.eq(Playback.audioOnly(Playback.State.PLAYING, null).json(), pb); // the app is never guessed from the one in front
        T.contains(text(r), "Playback: playing somewhere (app unknown)");
        T.eq(true, sc(standard("wait_for", "{\"condition\":\"playing\",\"timeout_s\":2}")).get("met"));
        Map<String, Object> e = error(standard("wait_for", "{\"condition\":\"paused\"}"));
        T.eq("action-unsupported", e.get("code"));
        T.contains((String) e.get("message"), "not that it is paused");
        T.eq(false, map(sc(standard("info", "{}")).get("capabilities")).get("media_session"));
    }

    public void testWithoutAdbAPauseShowsAsSilence() throws Exception {
        tv.show("youtube");
        input.audioPlaying = true;
        input.onMediaKey = () -> input.audioPlaying = false;
        long before = tv.now;
        Map<String, Object> r = standard("media", "{\"action\":\"pause\"}");
        T.eq("key", sc(r).get("via"));
        T.eq(null, sc(r).get("playback"));
        T.check(tv.now - before < StandardMedia.AUDIO_WAIT_MS, "done as soon as it is silent");
        T.contains(text(r), "Playback stopped or paused.");
        T.contains((String) error(standard("media", "{\"action\":\"seek_relative\",\"seconds\":10}")).get("message"),
                "media session");
        T.eq(Arrays.asList("media 127"), input.calls);
    }

    public void testWithoutAdbAnIgnoredPauseStillShowsPlaying() throws Exception {
        input.audioPlaying = true;
        long before = tv.now;
        Map<String, Object> r = standard("media", "{\"action\":\"pause\"}");
        T.eq("playing", map(sc(r).get("playback")).get("state"));
        T.check(tv.now - before >= StandardMedia.AUDIO_WAIT_MS, "gave the app its time");
    }
}
