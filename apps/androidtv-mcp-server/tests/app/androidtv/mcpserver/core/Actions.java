package app.androidtv.mcpserver.core;

/** Runs a side effect as a tool's action, without settling. */
final class Actions {
    private Actions() {}

    interface Act {
        boolean run() throws Exception;
    }

    static ToolResult run(TvState tv, String description, Act act) throws Exception {
        return new Action(tv, description, new Settle(0, 0, null)) {
            @Override
            void act() throws Exception {
                T.check(act.run(), "done");
            }
        }.run();
    }
}
