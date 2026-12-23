package app.androidtv.mcpserver.core;

/**
 * How to go on where the accessibility tree does not show the screen (opaque or blind apps), naming only what works
 * on this TV now.
 */
final class Sight {
    /** Nothing works, or nobody reads the advice. */
    static final Sight NONE = new Sight(false, false);

    /** Real arrow keys: without them focus moves along the tree, so not on such a screen. */
    private final boolean arrows;
    final boolean screenshots;

    Sight(boolean arrows, boolean screenshots) {
        this.arrows = arrows;
        this.screenshots = screenshots;
    }

    static Sight of(Platform platform) {
        return new Sight(platform.keys().dpad(), platform.screenshots().available());
    }

    /** Server-authored; capture: this epoch's last screenshot status ({@link RefRegistry#capture()}). */
    String advice(String capture) {
        boolean blocked = "blocked".equals(capture);
        boolean black = "black".equals(capture);
        if (!arrows) {
            return (screenshots && !blocked && !black ? "request a screenshot to see it; " : "")
                    + "arrow keys do not work here now, so use tv_open_link deep links, tv_back and tv_home";
        }
        if (blocked) return "screenshots are blocked here (a secure app), so navigate blind with tv_key";
        if (black) {
            return "screenshots come out black here (video or a protected app), so navigate with tv_key and check again after a key press";
        }
        return screenshots ? "request a screenshot and navigate with tv_key" : "navigate with tv_key";
    }
}
