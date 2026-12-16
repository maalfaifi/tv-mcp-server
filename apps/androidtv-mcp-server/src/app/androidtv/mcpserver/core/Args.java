package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks tool arguments against the input schema's rules; violations are bad-args tool results. */
final class Args {
    private final String tool;
    private final Map<String, Object> args;

    Args(String tool, Map<String, Object> args, String... allowed) throws TvState.Failure {
        this.tool = tool;
        this.args = args;
        Set<String> ok = new HashSet<>(Arrays.asList(allowed));
        for (String k : args.keySet()) {
            if (!ok.contains(k)) {
                throw bad("unknown argument \"" + InfoTool.clip(k, 40) + "\"; allowed: "
                        + (allowed.length == 0 ? "none" : String.join(", ", allowed)));
            }
        }
    }

    TvState.Failure bad(String why) {
        return new TvState.Failure(ToolResult.error(ErrorCode.BAD_ARGS, tool + ": " + why + "."));
    }

    boolean bool(String key, boolean dflt) throws TvState.Failure {
        Object v = args.get(key);
        if (v == null && !args.containsKey(key)) return dflt;
        if (!(v instanceof Boolean)) throw bad(key + " must be true or false");
        return (Boolean) v;
    }

    int integer(String key, int dflt, int min, int max) throws TvState.Failure {
        Object v = args.get(key);
        if (v == null && !args.containsKey(key)) return dflt;
        if (!(v instanceof Long || v instanceof Integer)) throw bad(key + " must be an integer");
        long n = ((Number) v).longValue();
        if (n < min || n > max) throw bad(key + " must be between " + min + " and " + max);
        return (int) n;
    }

    /** A string of 1..maxLen code points, or null when absent and not required. */
    String string(String key, boolean required, int maxLen) throws TvState.Failure {
        Object v = args.get(key);
        if (v == null && !args.containsKey(key)) {
            if (required) throw bad(key + " is required");
            return null;
        }
        if (!(v instanceof String)) throw bad(key + " must be a string");
        String s = (String) v;
        int n = s.codePointCount(0, s.length());
        if (n < 1 || n > maxLen) throw bad(key + " must be 1 to " + maxLen + " characters");
        return s;
    }

    /** Media and volume still accept cmd from clients with the old tool schema. */
    String action(List<String> values) throws TvState.Failure {
        if (args.containsKey("cmd") && args.containsKey("action")) throw bad("supply only action or cmd");
        return oneOf(args.containsKey("cmd") ? "cmd" : "action", null, values, true);
    }

    String oneOf(String key, String dflt, List<String> values, boolean required) throws TvState.Failure {
        Object v = args.get(key);
        if (v == null && !args.containsKey(key)) {
            if (required) throw bad(key + " is required (" + String.join(", ", values) + ")");
            return dflt;
        }
        if (!(v instanceof String) || !values.contains(v)) throw bad(key + " must be one of " + String.join(", ", values));
        return (String) v;
    }
}
