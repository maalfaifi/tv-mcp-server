package app.androidtv.mcpserver.core.legacy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;

import app.androidtv.mcpserver.core.AudioDump;
import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.T;

/** dumpsys media_session and dumpsys audio parsing, on real dumps captured from the MiTV (tests/fixtures/dumpsys). */
public class MediaDumpTest {
    public static String dump(String name) {
        String dir = System.getProperty("tvmcp.fixtures");
        if (dir == null) throw new IllegalStateException("run via test.sh: -Dtvmcp.fixtures is missing");
        try {
            return new String(Files.readAllBytes(new File(new File(dir, "dumpsys"), name + ".txt").toPath()),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("fixture " + name, e);
        }
    }

    public void testIdleHasNoPlayback() {
        MediaDump.Parsed p = MediaDump.parse(dump("media_session.idle"));
        T.eq(0, p.sessions.size());
        T.eq(null, p.mediaButtonPackage);
        T.eq(null, MediaDump.playback(dump("media_session.idle"), 1));
    }

    public void testPlayingYouTube() {
        String d = dump("media_session.playing");
        MediaDump.Parsed p = MediaDump.parse(d);
        T.eq(1, p.sessions.size());
        T.eq("com.google.android.youtube.tv", p.mediaButtonPackage);
        MediaDump.Session s = p.sessions.get(0);
        T.eq("com.google.android.youtube.tv", s.packageName);
        T.eq(true, s.active);
        T.eq(3, s.state);
        T.eq(2306L, s.positionMs);
        T.eq(260721399L, s.updatedMs);
        // 2 s after the update at speed 1.0 the position has moved on by 2 s.
        Map<String, Object> pb = MediaDump.playback(d, 260721399L + 2000).json();
        T.eq("playing", pb.get("state"));
        T.eq("com.google.android.youtube.tv", pb.get("package"));
        // The title contains ", " itself: the description is split from the right.
        T.eq("Wake Up by the Ocean 🌴☕ Fresh Lofi Hip Hop to Study, Work & Start Your Day Right", pb.get("title"));
        T.eq("Little Lofi Cute", pb.get("subtitle"));
        T.eq(4306L, pb.get("position_ms"));
        T.eq(null, pb.get("duration_ms"));
        // actions=379: stop, pause, rewind, previous, next, fast forward, seek (no play while playing).
        T.eq(Arrays.asList("pause", "stop", "next", "previous", "seek", "fast_forward", "rewind"), pb.get("actions"));
    }

    public void testPausedPositionStands() {
        String d = dump("media_session.paused");
        Map<String, Object> pb = MediaDump.playback(d, 260827213L + 60_000).json();
        T.eq("paused", pb.get("state"));
        T.eq(107922L, pb.get("position_ms"));
        T.eq(Arrays.asList("play", "stop", "next", "previous", "seek", "fast_forward", "rewind"), pb.get("actions"));
    }

    public void testPlayingSessionWinsOverMediaButtonSession() {
        String d = "  Media button session is com.a/tag (userId=0)\n"
                + "  Sessions Stack - have 3 sessions:\n"
                + "    tag com.a/tag (userId=0)\n"
                + "      package=com.a\n"
                + "      active=true\n"
                + "      state=PlaybackState {state=2, position=10, buffered position=0, speed=0.0, updated=5, actions=4, custom actions=[], active item id=-1, error=null}\n"
                + "      metadata: size=1, description=A, null, null\n"
                + "\n"
                + "    s com.b/s (userId=0)\n"
                + "      package=com.b\n"
                + "      active=false\n"
                + "      state=PlaybackState {state=3, position=10, buffered position=0, speed=1.0, updated=5, actions=2, custom actions=[], active item id=-1, error=null}\n"
                + "    t com.c/t (userId=0)\n"
                + "      package=com.c\n"
                + "      active=true\n"
                + "      state=PlaybackState {state=6, position=-1, buffered position=0, speed=0.0, updated=5, actions=0, custom actions=[], active item id=-1, error=null}\n"
                + "      metadata: null\n"
                + "  Session2Tokens:\n";
        MediaDump.Parsed p = MediaDump.parse(d);
        T.eq(3, p.sessions.size());
        Map<String, Object> pb = MediaDump.playback(d, 100).json();
        // com.b plays but is inactive; com.c is buffering: it wins over the paused media-button session.
        T.eq("com.c", pb.get("package"));
        T.eq("buffering", pb.get("state"));
        T.eq(null, pb.get("position_ms"));
        T.eq(null, pb.get("title"));
        T.eq(0, ((java.util.List<?>) pb.get("actions")).size());
        MediaDump.Session a = p.sessions.get(0);
        T.eq("A", a.title);
        T.eq(null, a.subtitle);
    }

    public void testStateMapping() {
        T.eq("playing", MediaDump.state(4).wire);
        T.eq("playing", MediaDump.state(5).wire);
        T.eq("stopped", MediaDump.state(1).wire);
        T.eq("error", MediaDump.state(7).wire);
        T.eq("connecting", MediaDump.state(8).wire);
        T.eq("buffering", MediaDump.state(10).wire);
        T.eq(null, MediaDump.state(0));
        T.eq(Arrays.asList("play", "pause"), MediaDump.actions(512));
    }

    public void testGarbageIsNoPlayback() {
        T.eq(null, MediaDump.playback("", 0));
        T.eq(null, MediaDump.playback(null, 0));
        T.eq(null, MediaDump.playback("Can't find service: media_session\n", 0));
    }

    public void testAudioPlayerStateForAUid() {
        // Real: MovieBoxPro (uid 10091) playing a film without a MediaSession; system SoundPools idle.
        String d = dump("audio.players");
        T.eq("playing", AudioDump.playerState(d, 10091).wire);
        T.eq("paused", AudioDump.playerState(d.replace("state:started", "state:paused"), 10091).wire);
        T.eq(null, AudioDump.playerState(d.replace("state:started", "state:stopped"), 10091));
        T.eq(null, AudioDump.playerState(d.replace("state:started", "state:released"), 10091));
        T.eq(null, AudioDump.playerState(d, 1009)); // uid prefixes do not match
        T.eq(null, AudioDump.playerState(d, 10062));
        // UI sounds never count, even started.
        T.eq(null, AudioDump.playerState(d.replace("u/pid:1000/3472 -- state:idle", "u/pid:1000/3472 -- state:started"), 1000));
        // The event log after the list mentions players too; it is not the list.
        T.eq(null, AudioDump.playerState(d, 10062));
        T.eq(null, AudioDump.playerState(null, 10091));
        T.eq(null, AudioDump.playerState(d, -1));
        T.eq(null, AudioDump.playerState(dump("audio.speaker"), 10091));
    }

    public void testAudioSpeaker() {
        AudioDump.Music m = AudioDump.parse(dump("audio.speaker"));
        T.eq(5, m.index);
        T.eq(0, m.min);
        T.eq(100, m.max);
        T.eq(false, m.muted);
        T.eq("speaker", m.devices);
        T.eq(false, m.useFixedVolume);
        T.eq(0x1c00, m.fixedVolumeDevices);
        T.eq(true, m.controllable());
        T.eq(Json.obj("level", 5, "muted", false, "controllable", true), m.json());
        T.eq(37, m.indexFor(37));
    }

    public void testAudioScalingAndFixedOutputs() {
        String d = "- STREAM_MUSIC:\n   Muted: true\n   Min: 0\n   Max: 15\n   streamVolume:7\n   Devices: hdmi\n"
                + "- STREAM_ALARM:\n   Muted: false\n   Max: 7\n   streamVolume:1\n"
                + "  mUseFixedVolume=false\n  mFixedVolumeDevices=0x1c00\n";
        AudioDump.Music m = AudioDump.parse(d);
        T.eq(47, m.level());
        T.eq(true, m.muted);
        T.eq(8, m.indexFor(50));
        T.eq(false, m.controllable()); // HDMI is a fixed-volume device here
        T.eq(Json.obj("level", null, "muted", null, "controllable", true), AudioDump.parse("").json());
    }
}
