package app.androidtv.mcpserver.core.legacy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.Keyboard;

/**
 * Makes the server IME the active input method only while tv_type types, over the local ADB link, and puts
 * the user's own keyboard back afterwards, on errors too ({@link #restore()} in a finally). The previous
 * {@code default_input_method} is read first; if it is already ours (left over after a crash), the best other
 * enabled input method stands in for it ({@link #fallbacks}: a system keyboard first). If the previous one cannot
 * be restored (uninstalled or disabled since), the switch back falls back the same way. The previous id is also kept in a private-storage file until the switch
 * back, so the server can restore it after a crash ({@link #recover()}, at start and from tv_info). The IME is
 * enabled once, the first time it is needed, and stays enabled
 * (approved by the owner); it is never left as the default.
 */
public final class ImeSwitch implements Keyboard {
    static final String GET_DEFAULT = "exec:settings get secure default_input_method";
    static final String GET_ENABLED = "exec:settings get secure enabled_input_methods";
    static final long TIMEOUT_MS = 5000;

    private final LocalAdb adb;
    private final ServerIme ime;
    /** Its id. */
    private final String ours;
    /**
     * Private-storage file holding the user's input method while ours is active (written before switching,
     * deleted once switched back), so a restart after a crash restores the user's own keyboard; null: none.
     */
    private final File state;
    /** The user's input method to restore, set by {@link #activate()}. */
    private String previous;

    public ImeSwitch(LocalAdb adb, ServerIme ime, File state) {
        this.adb = adb;
        this.ime = ime;
        ours = ime.id();
        this.state = state;
    }

    @Override
    public boolean available() {
        return adb.status().connected();
    }

    /** Switches to our IME. Throws if the link fails. */
    @Override
    public void activate() throws IOException {
        ime.arm(true); // ours on purpose: it must not switch itself away now
        String prev = get(GET_DEFAULT);
        if (prev == null || same(prev, ours)) prev = otherEnabled();
        previous = prev;
        if (prev != null) save(prev);
        if (!enabled(get(GET_ENABLED))) run("enable", ours);
        run("set", ours);
    }

    /** Puts the user's input method back and checks it took; true if the default is no longer ours. */
    @Override
    public boolean restore() {
        try {
            return restoreTo(previous);
        } finally {
            ime.arm(false); // if ours is still the default, it switches itself away at the next field
        }
    }

    @Override
    public boolean attached(long sinceMs) {
        return ime.attached(sinceMs);
    }

    @Override
    public Editor editor() {
        return ime.editor();
    }

    @Override
    public boolean commit(String text, boolean append, String expectedPackage) {
        return ime.commit(text, append, expectedPackage);
    }

    @Override
    public boolean submit(String expectedPackage) {
        return ime.submit(expectedPackage);
    }

    /**
     * Switches from ours to preferred, else (it was uninstalled or disabled since, or is null) to the best other
     * enabled input method ({@link #fallbacks}); true once the default is not ours.
     */
    private boolean restoreTo(String preferred) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String now = get(GET_DEFAULT);
                if (now != null && !same(now, ours)) return restored();
                if (preferred != null && setAndCheck(preferred)) return restored();
                // The preferred one is gone (or refused): never leave the user on a keyboard with no keys.
                for (String target : fallbacks()) {
                    if (preferred != null && same(target, preferred)) continue;
                    if (setAndCheck(target)) return restored();
                }
            } catch (IOException e) {
                // retry once
            }
        }
        return false;
    }

    /** Sets id as the default input method; true when the default is no longer ours afterwards. */
    private boolean setAndCheck(String id) throws IOException {
        run("set", id);
        String now = get(GET_DEFAULT);
        return now != null && !same(now, ours);
    }

    /**
     * After a crash mid-typing: if our IME is still the default, restore the saved one, else the best other
     * enabled one. Never touches {@link #previous} (what a running tv_type will restore); callers run it outside actions only.
     */
    @Override
    public boolean recover() {
        try {
            String now = get(GET_DEFAULT);
            if (now == null || !same(now, ours)) {
                if (now != null) restored(); // a leftover file: nothing to do
                return false;
            }
            return restoreTo(saved());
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
            // best effort: recover() falls back to the best other enabled input method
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

    /** The best other enabled input method ({@link #fallbacks}), or null when there is none. */
    private String otherEnabled() throws IOException {
        List<String> f = fallbacks();
        return f.isEmpty() ? null : f.get(0);
    }

    /**
     * Input methods the user's keyboard can be restored to, best first: a system keyboard (Gboard, the Leanback
     * keyboard, AOSP's), then any other enabled one, then helpers that are input methods without keys (the
     * remote-control bridge, voice input). Never ours, never an id that is not {@link #safe}.
     */
    List<String> fallbacks() throws IOException {
        return rank(get(GET_ENABLED), ours);
    }

    /** Known system keyboards (package prefixes). */
    static final String[] KEYBOARDS = {"com.google.android.inputmethod.latin/", "com.google.android.leanback.ime/",
        "com.google.android.tvkeyboard", "com.android.inputmethod.latin/", "com.android.leanback.ime/"};
    /** Input methods with no keys of their own: a last resort. */
    static final String[] KEYLESS = {"com.google.android.tv.remote.service/", "com.google.android.googlequicksearchbox/",
        "com.google.android.katniss/"};

    /** The enabled list ranked as {@link #fallbacks} says (pure; tested). */
    static List<String> rank(String enabledList, String ours) {
        List<String> keyboards = new ArrayList<>();
        List<String> others = new ArrayList<>();
        List<String> keyless = new ArrayList<>();
        if (enabledList == null) return others;
        for (String entry : enabledList.split(":")) {
            int semi = entry.indexOf(';');
            String id = (semi >= 0 ? entry.substring(0, semi) : entry).trim();
            if (id.isEmpty() || same(id, ours) || !safe(id)) continue;
            if (startsWithAny(id, KEYBOARDS)) keyboards.add(id);
            else if (startsWithAny(id, KEYLESS)) keyless.add(id);
            else others.add(id);
        }
        keyboards.addAll(others);
        keyboards.addAll(keyless);
        return keyboards;
    }

    private static boolean startsWithAny(String id, String[] prefixes) {
        for (String p : prefixes) if (id.startsWith(p)) return true;
        return false;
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
