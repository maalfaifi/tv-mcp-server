package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The output of protocol/bundle.py, packaged as an asset: {@code {"contract_version", "instructions",
 * "tools": [...]}}. Instructions are guide.md, served by initialize and tv_guide.
 */
public final class Bundle {
    public final String contractVersion;
    public final String instructions;
    public final List<Map<String, Object>> tools;

    public Bundle(String contractVersion, String instructions, List<Map<String, Object>> tools) {
        this.contractVersion = contractVersion;
        this.instructions = instructions;
        this.tools = tools;
    }

    @SuppressWarnings("unchecked")
    public static Bundle parse(byte[] utf8) throws Json.JsonException {
        Object root = Json.parse(utf8);
        if (!(root instanceof Map)) throw new IllegalArgumentException("bundle: not a JSON object");
        Map<String, Object> m = (Map<String, Object>) root;
        Object cv = m.get("contract_version");
        Object instructions = m.get("instructions");
        Object tools = m.get("tools");
        if (!(cv instanceof String) || !(instructions instanceof String) || !(tools instanceof List)) {
            throw new IllegalArgumentException("bundle: needs contract_version, instructions and tools");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object t : (List<Object>) tools) {
            if (!(t instanceof Map) || !(((Map<String, Object>) t).get("name") instanceof String)) {
                throw new IllegalArgumentException("bundle: every tool needs a name");
            }
            String name = (String) ((Map<String, Object>) t).get("name");
            if (!names.add(name)) throw new IllegalArgumentException("bundle: duplicate tool " + name);
            out.add((Map<String, Object>) t);
        }
        return new Bundle((String) cv, (String) instructions, out);
    }
}
