package app.androidtv.mcpserver.core;

import java.util.Map;

/** One tv_* tool implementation. Arguments are the parsed JSON object (never null). */
public interface Tool {
    ToolResult call(Map<String, Object> arguments) throws Exception;
}
