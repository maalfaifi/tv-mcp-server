#!/usr/bin/env python3
"""Bundle protocol/tools/*.json into the self-contained tool list the server serves for tools/list.

Every $ref (to schemas/common.json or within it) is inlined, and $schema/$id/$defs are dropped, so the
result needs no reference resolution in Java, Swift or an LLM function-calling API.

The served list omits outputSchema: inlined, the shared Snapshot/ChangeSummary schemas are copied into every
tool and the list grows from ~20 KB to ~430 KB, which every MCP client would download and may put in context.
Results still conform to the canonical output schemas in protocol/tools/*.json; the test suites check that
with bundle(output_schemas=True).

    python3 protocol/bundle.py > tools.json   # {"contract_version", "instructions", "tools": [...]}

Standard library only; Python 3.9+.
"""
import copy
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS_DIR = os.path.join(HERE, "tools")
SCHEMAS_DIR = os.path.join(HERE, "schemas")
DROP_KEYS = ("$schema", "$id", "$defs")


def contract_version():
    with open(os.path.join(HERE, "VERSION"), encoding="utf-8") as f:
        return f.read().strip()


def load_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def tool_paths():
    return sorted(os.path.join(TOOLS_DIR, n) for n in os.listdir(TOOLS_DIR) if n.endswith(".json"))


def resolve_ref(ref, base_file):
    """Return (schema, file) for a $ref relative to base_file. Supports 'file.json#/a/b' and '#/a/b'."""
    file_part, _, pointer = ref.partition("#")
    target = os.path.normpath(os.path.join(os.path.dirname(base_file), file_part)) if file_part else base_file
    if not os.path.isfile(target):
        raise KeyError("unresolvable $ref %r from %s: no file %s" % (ref, base_file, target))
    node = load_json(target)
    for part in [p for p in pointer.split("/") if p]:
        part = part.replace("~1", "/").replace("~0", "~")
        if not isinstance(node, dict) or part not in node:
            raise KeyError("unresolvable $ref %r from %s" % (ref, base_file))
        node = node[part]
    return node, target


def inline(schema, base_file, depth=0):
    """Return a copy of schema with every $ref replaced by the referenced schema (siblings override)."""
    if depth > 50:
        raise RecursionError("$ref chain too deep (recursive schema?) in " + base_file)
    if isinstance(schema, list):
        return [inline(s, base_file, depth) for s in schema]
    if not isinstance(schema, dict):
        return schema
    if "$ref" in schema:
        target, target_file = resolve_ref(schema["$ref"], base_file)
        out = inline(copy.deepcopy(target), target_file, depth + 1)
        for k, v in schema.items():
            if k != "$ref":
                out[k] = inline(v, base_file, depth)
        return {k: v for k, v in out.items() if k not in DROP_KEYS}
    out = {}
    for k, v in schema.items():
        if k in DROP_KEYS:
            continue
        # "properties" maps names to schemas; every other dict/list value is a schema or list of schemas.
        if k == "properties":
            out[k] = {name: inline(s, base_file, depth) for name, s in v.items()}
        else:
            out[k] = inline(v, base_file, depth)
    return out


def bundle_tool(path, output_schema=False):
    tool = load_json(path)
    out = dict(tool)
    out["inputSchema"] = inline(tool["inputSchema"], path)
    if output_schema:
        out["outputSchema"] = inline(tool["outputSchema"], path)
    else:
        out.pop("outputSchema", None)
    return out


def guide():
    with open(os.path.join(HERE, "guide.md"), encoding="utf-8") as f:
        return f.read()


def bundle(output_schemas=False):
    """The served tool list. output_schemas=True includes the inlined output schemas (for tests)."""
    return {"contract_version": contract_version(), "instructions": guide(),
            "tools": [bundle_tool(p, output_schemas) for p in tool_paths()]}


if __name__ == "__main__":
    json.dump(bundle(), sys.stdout, ensure_ascii=False, indent=1)
    sys.stdout.write("\n")
