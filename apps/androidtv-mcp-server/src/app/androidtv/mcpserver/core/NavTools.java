package app.androidtv.mcpserver.core;

import java.util.Map;

/**
 * tv_back and tv_home. Keys come from the server's local ADB link in a later stage; until then both use the
 * accessibility global actions, which the contract names as their fallback.
 */
public final class NavTools {
    private NavTools() {}

    public static final class Back implements Tool {
        private final TvState tv;

        public Back(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            boolean screenshot;
            try {
                screenshot = new Args("back", arguments, "screenshot").bool("screenshot", false);
            } catch (TvState.Failure f) {
                return f.result;
            }
            return tv.action(new TvState.Run("Pressed BACK").allowOnOwnScreen(), () -> tv.device.globalAction("back"),
                    new TvState.Settle(300, 3000, null), screenshot, NavTools::refused, null);
        }
    }

    public static final class Home implements Tool {
        private final TvState tv;

        public Home(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            boolean screenshot;
            try {
                screenshot = new Args("home", arguments, "screenshot").bool("screenshot", false);
            } catch (TvState.Failure f) {
                return f.result;
            }
            return tv.action(new TvState.Run("Pressed HOME").allowOnOwnScreen(), () -> tv.device.globalAction("home"),
                    new TvState.Settle(500, 5000, tv.device.launcherPackage()), screenshot, NavTools::refused, null);
        }
    }

    static ToolResult refused() {
        return ToolResult.error(ErrorCode.INTERNAL, "The accessibility service refused the global action; nothing "
                + "was pressed. Call tv_info to check the service, then retry.");
    }
}
