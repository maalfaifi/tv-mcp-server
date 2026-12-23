package app.androidtv.mcpserver.core;

import java.util.Locale;
import java.util.Map;

/**
 * tv_back and tv_home: the accessibility global actions, on every platform.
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
            boolean screenshot = new Args("back", arguments, "screenshot").bool("screenshot", false);
            return new Global(tv, "back", new Settle(300, 3000, null)).screenshot(screenshot).allowOnOwnScreen().run();
        }
    }

    public static final class Home implements Tool {
        private final TvState tv;

        public Home(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            boolean screenshot = new Args("home", arguments, "screenshot").bool("screenshot", false);
            return new Global(tv, "home", new Settle(500, 5000, tv.device.launcherPackage())).screenshot(screenshot)
                    .allowOnOwnScreen().run();
        }
    }

    private static final class Global extends Action {
        private final String which;

        Global(TvState tv, String which, Settle settle) {
            super(tv, "Pressed " + which.toUpperCase(Locale.ROOT), settle);
            this.which = which;
        }

        @Override
        void act() throws ToolFailure {
            if (tv.device.globalAction(which)) return;
            throw new ToolFailure(ToolResult.error(ErrorCode.INTERNAL, "The accessibility service refused the global action; "
                    + "nothing was pressed. Call tv_info to check the service, then retry."));
        }
    }
}
