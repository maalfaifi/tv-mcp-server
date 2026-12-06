package app.tvpilot.daemon.core;

import java.util.Map;

/**
 * An MCP tools/call result: {@code content[0]} is a text block for models, {@code structuredContent} is the
 * contract's success shape or {@code ErrorResult}. Tool failures are results with isError, never JSON-RPC
 * errors (protocol/README.md section 10.1).
 */
public final class ToolResult {
    public final String text;
    public final Map<String, Object> structured;
    public final boolean isError;

    private ToolResult(String text, Map<String, Object> structured, boolean isError) {
        this.text = text;
        this.structured = structured;
        this.isError = isError;
    }

    public static ToolResult ok(String text, Map<String, Object> structured) {
        return new ToolResult(text, structured, false);
    }

    /** An error with the code's default retryable flag and committed = false. */
    public static ToolResult error(ErrorCode code, String message) {
        return error(code, message, code.retryable, false);
    }

    public static ToolResult error(ErrorCode code, String message, boolean retryable, boolean committed) {
        if (message == null || message.isEmpty() || message.length() > 500) {
            throw new IllegalArgumentException("error message must be 1-500 chars");
        }
        Map<String, Object> error = Json.obj("code", code.wire, "message", message,
                "retryable", retryable, "committed", committed);
        return new ToolResult(message, Json.obj("error", error), true);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> out = Json.obj(
                "content", Json.arr(Json.obj("type", "text", "text", text)),
                "structuredContent", structured);
        if (isError) out.put("isError", true);
        return out;
    }
}
