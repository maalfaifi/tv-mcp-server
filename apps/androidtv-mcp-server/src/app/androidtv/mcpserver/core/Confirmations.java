package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The safety floor's pending confirmations (protocol/README.md section 9.2): a {@code confirmed: true} retry is
 * accepted only if the server issued a matching needs-confirmation for the same tool and target within
 * {@link SafetyFloor#EXPIRES_S}, and the screen still matches (same epoch, same element, same label). One
 * confirmation covers one activation: it is consumed whether the retry goes ahead or turns out stale.
 */
public final class Confirmations {
    private static final String NOTHING_PRESSED = "Nothing was pressed.";

    /** What a needs-confirmation was issued for. */
    static final class Pending {
        final long epoch;
        final int ref;
        final String label;
        final String pkg;
        final long atMs;

        Pending(long epoch, int ref, String label, String pkg, long atMs) {
            this.epoch = epoch;
            this.ref = ref;
            this.label = label;
            this.pkg = pkg;
            this.atMs = atMs;
        }
    }

    private final Map<String, Pending> pending = new HashMap<>();

    /**
     * A short SHA-256 digest of s (hex), for confirmation slots that must name content without keeping it
     * (tv_type's text).
     */
    static String digest(String s) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format("%02x", h[i] & 0xff));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java and Android runtime has SHA-256
        }
    }

    private void expire(long nowMs) {
        List<String> gone = new ArrayList<>();
        for (Map.Entry<String, Pending> e : pending.entrySet()) {
            if (nowMs - e.getValue().atMs > SafetyFloor.EXPIRES_S * 1000L) gone.add(e.getKey());
        }
        for (String k : gone) pending.remove(k);
    }

    /** Records a needs-confirmation for key (tool and target slot), replacing an older one. */
    synchronized void issue(String key, Pending p) {
        expire(p.atMs);
        pending.put(key, p);
    }

    /** Removes and returns the unexpired confirmation for key, or null. */
    synchronized Pending take(String key, long nowMs) {
        expire(nowMs);
        return pending.remove(key);
    }

    /** Number of live confirmations (tests). */
    synchronized int size(long nowMs) {
        expire(nowMs);
        return pending.size();
    }

    // ------------------------------------------------------------------------------------- the gate

    /**
     * The floor's check before pressing target (tv_select, tv_key CENTER): null to go ahead, else the
     * needs-confirmation or target-stale result. slot names the target within the tool ("ref 4", "focus").
     * retry is the server-authored instruction for the confirmed call (e.g. "call tv_select again with ref 4,
     * epoch 12 and confirmed: true").
     */
    public ToolResult gate(String tool, String slot, Snapshot now, Snapshot.Item target, boolean confirmed,
            String action, String retry, long nowMs) {
        return gate(tool, slot, now, target, confirmed, action, retry, nowMs, SafetyFloor.classify(now, target));
    }

    /** The gate with a classification the caller made (tv_type submit uses SafetyFloor.classifySubmit). */
    public ToolResult gate(String tool, String slot, Snapshot now, Snapshot.Item target, boolean confirmed,
            String action, String retry, long nowMs, SafetyFloor.Flag flag) {
        if (flag == null) return null; // confirmed on an action that is not flagged is ignored
        String key = tool + "|" + slot;
        if (confirmed) {
            Pending p = take(key, nowMs);
            if (p != null) {
                if (p.epoch == now.epochId && p.ref == target.ref && p.label.equals(target.label)
                        && p.pkg.equals(now.packageName)) {
                    return null;
                }
                return ToolResult.error(ErrorCode.TARGET_STALE, "The screen changed since the user was asked: ["
                        + target.ref + "] is no longer the element they approved. Nothing was pressed. Use the latest "
                        + "snapshot and, if it is still wanted, ask the user again.");
            }
        }
        issue(key, new Pending(now.epochId, target.ref, target.label, now.packageName, nowMs));
        return needsConfirmation(flag, now, target, action, retry);
    }

    /**
     * A gate refusal (needs-confirmation or target-stale) met in the middle of a tv_key sequence: pressed keys went
     * before it, so the result says so and is committed; CENTER itself was not pressed.
     */
    static ToolResult afterKeys(ToolResult refused, String pressed) {
        return after(refused, "Pressed " + pressed + ", then stopped before CENTER. ", "CENTER was not pressed.");
    }

    /** A gate refusal met by tv_select after it moved focus. */
    static ToolResult afterFocus(ToolResult refused) {
        return after(refused, "Focus moved, and the element now says something else. ", NOTHING_PRESSED);
    }

    /** The refusal as a committed one: what was done before it goes first. */
    @SuppressWarnings("unchecked")
    private static ToolResult after(ToolResult refused, String done, String notPressed) {
        Map<String, Object> e = (Map<String, Object>) refused.structured.get("error");
        String message = Text.clip(done + ((String) e.get("message")).replace(NOTHING_PRESSED, notPressed), 500);
        String text = done + refused.text.replace(NOTHING_PRESSED, notPressed);
        ToolResult r = ToolResult.error(ErrorCode.fromWire((String) e.get("code")), message, false, true, text);
        Object details = e.get("details");
        if (details != null) ((Map<String, Object>) r.structured.get("error")).put("details", details);
        return r;
    }

    @SuppressWarnings("unchecked")
    static ToolResult needsConfirmation(SafetyFloor.Flag flag, Snapshot now, Snapshot.Item target, String action,
            String retry) {
        String what = SafetyFloor.describe(flag.category);
        String message = "Pressing [" + target.ref + "] " + what + ". Nothing was pressed. Show the user the summary "
                + "and ask. Only if they say yes to this exact action, " + retry + ".";
        List<Object> matched = new ArrayList<>();
        for (String m : flag.matched) matched.add(Text.clip(m, 80));
        String where = now.packageName.isEmpty() ? "" : " in " + now.packageName;
        String row = target.rowTitle == null ? "" : " (row \"" + target.rowTitle + "\")";
        String summary = "Would press \"" + (target.label.isEmpty() ? "[" + target.ref + "]" : target.label) + "\""
                + row + where + ": it " + what + " (" + source(flag.source) + " matched \""
                + String.join("\", \"", flag.matched) + "\").";
        long epoch = Math.max(1, now.epochId);
        Map<String, Object> confirmation = Json.obj("category", flag.category, "action", Text.clip(action, 200),
                "summary", Text.clip(summary, 300), "matched", matched,
                "target", target.focusRef(now.rowIndexOf(target)), "epoch", epoch,
                "package", Text.clip(now.packageName, 200), "expires_in_s", SafetyFloor.EXPIRES_S);
        String text = message + "\nCategory: " + flag.category + ". Expires in " + SafetyFloor.EXPIRES_S + " s.\n"
                + Render.wrap("Summary: " + Text.clip(summary, 300));
        ToolResult r = ToolResult.error(ErrorCode.NEEDS_CONFIRMATION, message, false, false, text);
        ((Map<String, Object>) r.structured.get("error")).put("details",
                Json.obj("epoch", epoch, "confirmation", confirmation));
        return r;
    }

    private static String source(String s) {
        switch (s) {
            case "row": return "its row title";
            case "id": return "its view id";
            case "dialog": return "the dialog text";
            case "window": return "the window title";
            case "page": return "the page text";
            case "picker": return "this is a profile or account picker;";
            case "settings": return "a Settings control;";
            default: return "its label";
        }
    }
}
