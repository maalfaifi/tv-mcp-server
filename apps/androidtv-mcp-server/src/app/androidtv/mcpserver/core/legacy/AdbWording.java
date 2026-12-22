package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.InfoTool;
import app.androidtv.mcpserver.core.Platform;

/** Server-authored text about the ADB link: its state with the setup step left to the user, and why it is needed. */
final class AdbWording {
    private AdbWording() {}

    /** The link state and what the user has to do about it. */
    static String link(LocalAdb.Status adb) {
        String line = "Local ADB: " + adb.state;
        switch (adb.state) {
            case LocalAdb.CONNECTED:
                return line + ".";
            case LocalAdb.WAITING_FOR_USER:
                return line + ": the TV shows \"Allow USB debugging?\" for the MCP server. Ask the user to accept "
                        + "it with the remote, ticking \"Always allow from this computer\", then call tv_info again.";
            case LocalAdb.CONNECTING:
                return line + ": call tv_info again in a few seconds.";
            case LocalAdb.UNAUTHORIZED:
                return line + ": the TV did not allow the server's key (prompt denied or dismissed). A later tv_info "
                        + "call shows the prompt again.";
            default:
                return line + " (" + InfoTool.clip(adb.reason, 120) + ").";
        }
    }

    static String why(Platform.Gap gap) {
        switch (gap) {
            case SCREENSHOT:
                return "before Android 11 it runs over the local ADB link";
            case ATTACHED_SCREENSHOT:
                return "the server's local ADB link is not connected; call tv_info";
            case PLAYBACK_STATE:
                return "Without the local ADB link (call tv_info) this server can tell that something plays audio, not "
                        + "that it is paused.";
            case SEEKING:
                return "it needs the app's media session, read over the local ADB link";
            default:
                return "the server keyboard is switched over the local ADB link";
        }
    }
}
