package app.androidtv.mcpserver.core;

import java.util.Map;

/**
 * Parses the music stream out of {@code dumpsys audio} (AudioService's dump) into the contract's
 * {@code $defs/Volume}: index, range and mute of STREAM_MUSIC on the current output, and whether the output
 * has fixed volume (HDMI/ARC to a soundbar: only key events reach the amplifier). Pure Java.
 */
public final class AudioDump {
    private AudioDump() {}

    /** AudioSystem.DEVICE_OUT_HDMI. */
    static final int DEVICE_OUT_HDMI = 0x400;

    /** The music stream's state; index -1 when the dump had no STREAM_MUSIC section. */
    public static final class Music {
        public int index = -1;
        public int min;
        public int max;
        public boolean muted;
        /** Output device names of the stream ("speaker", "hdmi", ...). */
        public String devices = "";
        public boolean useFixedVolume;
        public int fixedVolumeDevices;

        public boolean known() {
            return index >= 0 && max > min;
        }

        /** Index scaled to 0-100, or null when unknown. */
        public Integer level() {
            if (!known()) return null;
            int l = (int) Math.round((index - min) * 100.0 / (max - min));
            return Math.max(0, Math.min(100, l));
        }

        /** The stream index for a 0-100 level. */
        public int indexFor(int level) {
            return min + (int) Math.round(level * (max - min) / 100.0);
        }

        /** False on fixed-volume outputs. */
        public boolean controllable() {
            if (useFixedVolume) return false;
            return !(devices.contains("hdmi") && (fixedVolumeDevices & DEVICE_OUT_HDMI) != 0);
        }

        /** $defs/Volume. */
        public Map<String, Object> json() {
            return Json.obj("level", level(), "muted", known() ? (Object) muted : null, "controllable", controllable());
        }
    }

    public static Music parse(String dump) {
        Music m = new Music();
        if (dump == null) return m;
        boolean inMusic = false;
        for (String raw : dump.split("\n")) {
            String t = raw.replace("\r", "").trim();
            if (t.startsWith("- STREAM_")) {
                inMusic = t.startsWith("- STREAM_MUSIC:");
                continue;
            }
            if (inMusic) {
                if (t.startsWith("Muted:")) m.muted = "true".equals(value(t));
                else if (t.startsWith("Min:")) m.min = integer(value(t), 0);
                else if (t.startsWith("Max:")) m.max = integer(value(t), 0);
                else if (t.startsWith("streamVolume:")) m.index = integer(value(t), -1);
                else if (t.startsWith("Devices:")) m.devices = value(t);
                else if (t.isEmpty() || t.startsWith("- ")) inMusic = false;
            }
            if (t.startsWith("mUseFixedVolume=")) m.useFixedVolume = "true".equals(t.substring(t.indexOf('=') + 1));
            if (t.startsWith("mFixedVolumeDevices=0x")) {
                try {
                    m.fixedVolumeDevices = Integer.parseInt(t.substring("mFixedVolumeDevices=0x".length()), 16);
                } catch (NumberFormatException e) {
                    m.fixedVolumeDevices = 0;
                }
            }
        }
        return m;
    }

    /**
     * The state of a uid's media players in the "players:" list (AudioPlaybackConfiguration): PLAYING when one
     * is started, else PAUSED when one is paused, else null (idle, stopped, released or none). UI sound players
     * (SoundPool, sonification and notification usages) do not count. For players without a MediaSession.
     */
    public static Playback.State playerState(String dump, int uid) {
        if (dump == null || uid < 0) return null;
        boolean inPlayers = false;
        boolean paused = false;
        String prefix = "u/pid:" + uid + "/";
        for (String raw : dump.split("\n")) {
            String t = raw.replace("\r", "").trim();
            if (t.equals("players:")) {
                inPlayers = true;
                continue;
            }
            if (!inPlayers) continue;
            if (!t.startsWith("ID:")) {
                if (!t.isEmpty()) break; // the next section
                continue;
            }
            String[] parts = t.split(" -- ");
            String type = "";
            String who = "";
            String state = "";
            String attr = "";
            for (String part : parts) {
                if (part.startsWith("type:")) type = part.substring(5);
                else if (part.startsWith("u/pid:")) who = part + "/";
                else if (part.startsWith("state:")) state = part.substring(6).trim();
                else if (part.startsWith("attr:")) attr = part;
            }
            if (!who.startsWith(prefix) || type.endsWith("SoundPool")) continue;
            if (attr.contains("SONIFICATION") || attr.contains("USAGE_NOTIFICATION") || attr.contains("USAGE_ALARM")
                    || attr.contains("USAGE_VOICE_COMMUNICATION") || attr.contains("USAGE_ASSISTANT")) continue;
            if ("started".equals(state)) return Playback.State.PLAYING;
            if ("paused".equals(state)) paused = true;
        }
        return paused ? Playback.State.PAUSED : null;
    }

    private static String value(String t) {
        int c = t.indexOf(':');
        return t.substring(c + 1).trim();
    }

    private static int integer(String s, int dflt) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return dflt;
        }
    }
}
