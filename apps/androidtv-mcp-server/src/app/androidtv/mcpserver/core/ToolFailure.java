package app.androidtv.mcpserver.core;

/** How a tool fails, wherever it is thrown: {@link McpServer} answers with its result. */
public final class ToolFailure extends Exception {
    private static final long serialVersionUID = 1L;
    public final transient ToolResult result;
    /** Something was sent: the action flow observes the screen and attaches the change summary. */
    public final boolean observe;

    public ToolFailure(ToolResult result) {
        this(result, false);
    }

    public ToolFailure(ToolResult result, boolean observe) {
        super(result.text);
        this.result = result;
        this.observe = observe;
    }

    /** Throws refusal unless it is null (nothing against it). */
    static void throwIf(ToolResult refusal) throws ToolFailure {
        if (refusal != null) throw new ToolFailure(refusal);
    }
}
