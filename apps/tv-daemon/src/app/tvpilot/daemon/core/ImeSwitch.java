package app.tvpilot.daemon.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Makes the TVPilot IME the active input method only while TVPilot types, over the local ADB link, and puts
 * the user's own keyboard back afterwards, on errors too ({@link #restore()} in a finally). The previous
 * {@code default_input_method} is read first; if it is already ours (left over after a crash), the first other
 * enabled input method stands in for it. The previous id is also kept in a private-storage file until the switch
 * back, so the daemon can restore it after a crash ({@link #recover()}, at start and from tv_info). The IME is
 * enabled once, the first time it is needed, and stays enabled
 * (approved by the owner); it is never left as the default.
 */
public final class ImeSwitch {
    static final String GET_DEFAULT = "exec:settings get secure default_input_method";
    static final String GET_ENABLED = "exec:settings get secure enabled_input_methods";
    static final long TIMEOUT_MS = 5000;

    private final LocalAdb adb;
    /** Our input-method id, e.g. "app.tvpilot.daemon/.android.TvPilotIme". */
    final String ours;
    /**
     * Private-storage file holding the user's input method while ours is active (written before switching,
     * deleted once switched back), so a restart after a crash restores the user's own keyboard; null: none.
     */
    private final File state;
    /** The user's input method to restore, set by {@link #activate()}. */
    private String previous;

    public ImeSwitch(LocalAdb adb, String ours) {
        this(adb, ours, null);
    }

    public ImeSwitch(LocalAdb adb, String ours, File state) {
        this.adb = adb;
        this.ours = ours;
        this.state = state;
    }

    /** Switches to our IME. Throws if the link fails (then call {@link #restore()} anyway). */
    public void activate() throws IOException {
        String prev = get(GET_DEFAULT);
        if (prev == null || same(prev, ours)) prev = otherEnabled();
        previous = prev;
        if (prev != null) save(prev);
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
                if (now != null && !same(now, ours)) return restored();
                run("set", target);
                now = get(GET_DEFAULT);
                if (now != null && !same(now, ours)) return restored();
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
            if (now == null || !same(now, ours)) {
                if (now != null) restored(); // a leftover file: nothing to do
                return false;
            }
            String saved = saved();
            return restoreTo(saved != null ? saved : otherEnabled());
        } catch (IOException e) {
            return false;
        }
    }

    /** True when the state file says ours was made active and not switched back yet (a crash mid-typing). */
    public boolean interrupted() {
        return state != null && state.exists();
    }

    /** The user's input method saved in the state file, if usable, else null. */
    String saved() {
        if (state == null || !state.exists()) return null;
        try {
            byte[] b = Files.readAllBytes(state.toPath());
            String id = new String(b, StandardCharsets.UTF_8).trim();
            return safe(id) && !same(id, ours) ? id : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void save(String id) {
        if (state == null) return;
        try {
            File tmp = new File(state.getPath() + ".tmp");
            Files.write(tmp.toPath(), id.getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(state)) Files.write(state.toPath(), id.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // best effort: recover() falls back to the first other enabled input method
        }
    }

    /** Switched back: the saved id is no longer needed. Returns true. */
    private boolean restored() {
        // If it stays, the next recover() finds our IME is not the default and deletes it then.
        if (state != null && state.exists()) state.delete();
        return true;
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
