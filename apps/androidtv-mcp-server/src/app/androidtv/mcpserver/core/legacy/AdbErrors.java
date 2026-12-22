package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.util.Map;

import app.androidtv.mcpserver.core.ErrorCode;
import app.androidtv.mcpserver.core.InfoTool;
import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Platform;
import app.androidtv.mcpserver.core.Refusal;
import app.androidtv.mcpserver.core.StandardPlatform;
import app.androidtv.mcpserver.core.ToolResult;
import app.androidtv.mcpserver.core.TvState;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/** The tool errors of {@link LegacyPlatform}: what needs USB debugging, and failures of the ADB link. */
final class AdbErrors {
    private AdbErrors() {}

    /**
     * permission-missing ({@code local_adb}): what needs USB debugging and why, whether anything was sent, and
     * what the user has to do given the link's state st.
     */
    static ToolResult needsAdb(String what, String why, boolean committed, LocalAdb.Status st) {
        StringBuilder sb = new StringBuilder(what).append(" needs USB debugging on this TV");
        if (why != null) sb.append(" (").append(why).append(')');
        sb.append(committed ? ". Earlier steps of this call went through: call tv_snapshot. " : ". Nothing was sent. ");
        boolean retryable = false;
        switch (st.state) {
            case LocalAdb.WAITING_FOR_USER:
                sb.append("The TV is showing an \"Allow USB debugging?\" prompt for the MCP server. Ask the user to "
                        + "accept it on the TV with the remote, ticking \"Always allow from this computer\". Then call "
                        + "tv_info until local_adb is true and retry.");
                break;
            case LocalAdb.CONNECTING:
                sb.append("The server is still connecting to the TV's own ADB. Wait a few seconds and retry.");
                retryable = true;
                break;
            case LocalAdb.UNAUTHORIZED:
                sb.append("The TV did not allow the MCP server's debugging key (the prompt was denied or dismissed). "
                        + "Ask the user whether to try again: a minute later, tv_info shows the prompt once more, and "
                        + "they must accept it on the TV with the remote.");
                break;
            default:
                sb.append("Act by ref with tv_select / tv_focus where possible, or ask the user to turn on network "
                        + "debugging in the TV's Developer options (").append(InfoTool.clip(st.reason, 120))
                        .append("), then call tv_info.");
        }
        ToolResult r = ToolResult.error(ErrorCode.PERMISSION_MISSING, sb.toString(), retryable, committed);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) r.structured.get("error");
        error.put("details", Json.obj("permission", "local_adb"));
        return r;
    }

    /** {@link Platform#failure} with the link's own failures. */
    static TvState.Failure failure(Platform platform, IOException e, String what, boolean committedBefore) {
        if (e instanceof Refusal) return ((Refusal) e).failure(platform, committedBefore);
        if (e instanceof LocalAdb.NotConnected) {
            return new TvState.Failure(needsAdb(StandardPlatform.capitalized(what), "the local ADB link is not connected",
                    committedBefore, ((LocalAdb.NotConnected) e).status), committedBefore);
        }
        String after = " Call tv_snapshot before anything else.";
        if (e instanceof AdbException) {
            AdbException a = (AdbException) e;
            boolean committed = a.started || committedBefore;
            String msg = a.timedOut ? StandardPlatform.capitalized(what) + " did not finish in time; it may have reached the TV." + after
                    : a.started ? StandardPlatform.capitalized(what) + " failed midway; it may have reached the TV." + after
                    : StandardPlatform.capitalized(what) + " failed: the TV's ADB refused the command." + (committedBefore
                            ? " Earlier steps of this call went through." + after
                            : " Nothing was sent. Call tv_info to check local_adb.");
            return new TvState.Failure(ToolResult.error(a.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL, msg,
                    false, committed || a.timedOut), committed);
        }
        return new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed during " + what
                + "; it may have reached the TV." + after, false, true), true);
    }

    /** {@link Platform#readFailure} with the link's own failures. */
    static ToolResult readFailure(Platform platform, IOException e, String what) {
        if (e instanceof Refusal || e instanceof LocalAdb.NotConnected) return failure(platform, e, what, false).result;
        return ToolResult.error(ErrorCode.INTERNAL, StandardPlatform.capitalized(what) + " over the local ADB link "
                + "failed. Retry once; if it fails again, call tv_info.");
    }
}
