package app.androidtv.mcpserver.core;

/** AudioManager on the music stream ({@link InputBackend}). */
final class StandardVolume implements Volume {
    private final InputBackend input;

    StandardVolume(InputBackend input) {
        this.input = input;
    }

    @Override
    public AudioDump.Music read() {
        return input == null ? new AudioDump.Music() : input.volume();
    }

    @Override
    public String apply(String cmd, int index, AudioDump.Music before, String action) throws Exception {
        if (input == null) {
            throw new Unsupported("Changing the volume", "this server build has no AudioManager access", false);
        }
        boolean ok;
        switch (cmd) {
            case "up": ok = input.adjustVolume(InputBackend.ADJUST_RAISE); break;
            case "down": ok = input.adjustVolume(InputBackend.ADJUST_LOWER); break;
            case "mute": ok = input.adjustVolume(InputBackend.ADJUST_MUTE); break;
            case "unmute": ok = input.adjustVolume(InputBackend.ADJUST_UNMUTE); break;
            default: ok = input.setVolume(index);
        }
        if (!ok) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The TV refused the volume change. "
                    + "Nothing was changed."));
        }
        return action + " (AudioManager)";
    }
}
