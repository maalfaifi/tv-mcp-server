package app.tvpilot.daemon.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Makes the TVPilot IME the active input method only while TVPilot types, over the local ADB link, and puts
 * the user's own keyboard back afterwards, on errors too ({@link #restore()} in a finally). The previous
 * {@code default_input_method} is read first; if it is already ours (left over after a crash), the first other
 * enabled input method stands in for it. The IME is enabled once, the first time it is needed, and stays enabled
 * (approved by the owner); it is never left as the default.
 */
public final class ImeSwitch {
    static final String GET_DEFAULT = "exec:settings get secure default_input_method";
    static final String GET_ENABLED = "exec:settings get secure enabled_input_methods";
    static final long TIMEOUT_MS = 5000;

    private final LocalAdb adb;
    /** Our input-method id, e.g. "app.tvpilot.daemon/.android.TvPilotIme". */
    final String ours;
    /** The user's input method to restore, set by {@link #activate()}. */
    private String previous;

    public ImeSwitch(LocalAdb adb, String ours) {
        this.adb = adb;
        this.ours = ours;
    }

    /** Switches to our IME. Throws if the link fails (then call {@link #restore()} anyway). */
    public void activate() throws IOException {
        String prev = get(GET_DEFAULT);
        if (prev == null || same(prev, ours)) prev = otherEnabled();
        previous = prev;
        if (!enabled(get(GET_ENABLED))) run("enable", ours);
        run("set", ours);
    }

    /** Puts the user's input method back and checks it took; true if the default is no longer ours. */
    public boolean restore() {
        return restoreTo(previous);
    }

    /** Switches from ours to preferred (else the first other enabled input method); true once it is not ours. */
    private boolean restoreTo(String preferred) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String target = preferred != null ? preferred : otherEnabled();
                if (target == null) return false;
                String now = get(GET_DEFAULT);
                if (now != null && !same(now, ours)) return true;
                run("set", target);
                now = get(GET_DEFAULT);
                if (now != null && !same(now, ours)) return true;
            } catch (IOException e) {
                // retry once
            }
        }
        return false;
    }

    /**
     * After a crash mid-typing: if our IME is still the default, restore the first other enabled one. Never
     * touches {@link #previous} (what a running tv_type will restore); callers run it outside actions only.
     */
    public boolean recover() {
        try {
            String now = get(GET_DEFAULT);
            if (now == null || !same(now, ours)) return false;
            return restoreTo(otherEnabled());
        } catch (IOException e) {
            return false;
        }
    }

    /** True when our IME is in enabled_input_methods. */
    public boolean isEnabled() {
        try {
            return enabled(get(GET_ENABLED));
        } catch (IOException e) {
            return false;
        }
    }

    private boolean enabled(String list) {
        if (list == null) return false;
        for (String entry : list.split(":")) {
            int semi = entry.indexOf(';'); // subtype ids follow ';'
            if (same(semi >= 0 ? entry.substring(0, semi) : entry, ours)) return true;
        }
        return false;
    }

    private String otherEnabled() throws IOException {
        String list = get(GET_ENABLED);
        if (list == null) return null;
        for (String entry : list.split(":")) {
            int semi = entry.indexOf(';');
            String id = semi >= 0 ? entry.substring(0, semi) : entry;
            if (!id.isEmpty() && !same(id, ours)) return id;
        }
        return null;
    }

    /** "pkg/.Cls" and "pkg/pkg.Cls" name the same component. */
    static boolean same(String a, String b) {
        return expand(a).equals(expand(b));
    }

    private static String expand(String id) {
        String t = id.trim();
        int slash = t.indexOf('/');
        if (slash > 0 && slash + 1 < t.length() && t.charAt(slash + 1) == '.') {
            return t.substring(0, slash + 1) + t.substring(0, slash) + t.substring(slash + 1);
        }
        return t;
    }

    private String get(String service) throws IOException {
        String v = new String(adb.run(service, TIMEOUT_MS, 64 * 1024), StandardCharsets.UTF_8).trim();
        return v.isEmpty() || "null".equals(v) ? null : v;
    }

    /**
     * Input-method ids go into a shell command: only component-name characters ('$' for nested classes); they
     * are single-quoted there, so '$' stays literal.
     */
    static boolean safe(String id) {
        return id != null && id.matches("[A-Za-z0-9._/$]+");
    }

    /** The service that runs {@code ime <verb> '<id>'}; throws for an id that is not {@link #safe}. */
    static String command(String verb, String id) throws IOException {
        if (!safe(id)) throw new IOException("unexpected input method id");
        return "exec:ime " + verb + " '" + id + "'";
    }

    private void run(String verb, String id) throws IOException {
        adb.run(command(verb, id), TIMEOUT_MS, 64 * 1024);
    }
}
