package app.androidtv.mcpserver.core;

import java.util.Map;

/** tv_guide: returns guide.md verbatim (the same text as the initialize instructions). */
public final class GuideTool implements Tool {
    private final Bundle bundle;

    public GuideTool(Bundle bundle) {
        this.bundle = bundle;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) {
        if (!arguments.isEmpty()) return ToolResult.error(ErrorCode.BAD_ARGS, "guide takes no arguments; call it with {}.");
        return ToolResult.ok(bundle.instructions,
                Json.obj("guide", bundle.instructions, "contract_version", bundle.contractVersion));
    }
}
