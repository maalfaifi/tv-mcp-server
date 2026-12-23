package app.androidtv.mcpserver.core;

import java.util.Map;

/**
 * An MCP tools/call result: {@code content[0]} is a text block for models, {@code structuredContent} is the
 * contract's success shape or {@code ErrorResult}. A success sends it only when asked, because some clients then
 * show the model that instead of the text (protocol/README.md section 7.2). Tool failures are results with isError,
 * never JSON-RPC errors (section 10.1).
 */
public final class ToolResult {
    public final String text;
    public final Map<String, Object> structured;
    public final boolean isError;
    /** MCP image content blocks that follow the text block (screenshots; never in structuredContent). */
    private final java.util.List<Map<String, Object>> images = new java.util.ArrayList<>();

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
        return error(code, message, retryable, committed, message);
    }

    /** An error whose text block is text (it must contain message; screen text only inside a wrapper). */
    public static ToolResult error(ErrorCode code, String message, boolean retryable, boolean committed, String text) {
        if (message == null || message.isEmpty() || message.length() > 500) {
            throw new IllegalArgumentException("error message must be 1-500 chars");
        }
        Map<String, Object> error = Json.obj("code", code.wire, "message", message,
                "retryable", retryable, "committed", committed);
        return new ToolResult(text, Json.obj("error", error), true);
    }

    /** The same result with another text block (images are not carried over). */
    public ToolResult withText(String newText) {
        return new ToolResult(newText, structured, isError);
    }

    /** Attaches an image after the text block. */
    public ToolResult withImage(String mimeType, byte[] data) {
        images.add(Json.obj("type", "image", "data", java.util.Base64.getEncoder().encodeToString(data),
                "mimeType", mimeType));
        return this;
    }

    public int imageCount() {
        return images.size();
    }

    /** withData: the caller asked for the structuredContent of a success. */
    public Map<String, Object> toJson(boolean withData) {
        java.util.List<Object> content = Json.arr(Json.obj("type", "text", "text", text));
        content.addAll(images);
        Map<String, Object> out = Json.obj("content", content);
        if (isError || withData) out.put("structuredContent", structured);
        if (isError) out.put("isError", true);
        return out;
    }
}
