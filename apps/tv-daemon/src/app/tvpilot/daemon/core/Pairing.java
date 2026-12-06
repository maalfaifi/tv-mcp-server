package app.tvpilot.daemon.core;

/** What the TV screen shows so the user can register the daemon with an MCP client (decision A22). */
public final class Pairing {
    private Pairing() {}

    public static String url(String host, int port) {
        return "http://" + host + ":" + port + McpHttpHandler.PATH;
    }

    public static String claudeCommand(String host, int port, String token) {
        return "claude mcp add --transport http tv " + url(host, port)
                + " --header \"Authorization: Bearer " + token + "\"";
    }
}
