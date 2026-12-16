package app.androidtv.mcpserver.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The tools this server lists (the bundled contract, served verbatim by tools/list) and the subset it actually
 * implements. A listed tool without an implementation answers action-unsupported.
 */
public final class ToolRegistry {
    private final List<Map<String, Object>> definitions;
    private final Map<String, Tool> implemented = new HashMap<>();
    private final java.util.Set<String> listed = new java.util.HashSet<>();

    private Runnable cleanup = () -> {};

    void onClose(Runnable cleanup) {
        this.cleanup = cleanup;
    }

    void close() {
        cleanup.run();
    }

    public ToolRegistry(List<Map<String, Object>> definitions) {
        this.definitions = Collections.unmodifiableList(definitions);
        for (Map<String, Object> d : definitions) listed.add((String) d.get("name"));
    }

    public ToolRegistry implement(String name, Tool tool) {
        if (!listed.contains(name)) throw new IllegalArgumentException("tool not in the contract: " + name);
        implemented.put(name, tool);
        return this;
    }

    public List<Map<String, Object>> definitions() {
        return definitions;
    }

    public boolean isListed(String name) {
        return listed.contains(name);
    }

    public boolean isImplemented(String name) {
        return implemented.containsKey(name);
    }

    /** Names of the implemented tools, sorted. */
    public java.util.List<String> implementedNames() {
        return new java.util.ArrayList<>(new java.util.TreeSet<>(implemented.keySet()));
    }

    /** The implementation, or one that reports action-unsupported. Only call for listed names. */
    public Tool get(final String name) {
        Tool t = implemented.get(name);
        if (t != null) return t;
        final String working = implemented.isEmpty() ? "none" : String.join(", ", implementedNames());
        return args -> ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, name
                + " is not implemented in this server build yet (tools that work: " + working + ")."
                + " Do not retry; tell the user the MCP server on the TV needs an update for this.");
    }
}
