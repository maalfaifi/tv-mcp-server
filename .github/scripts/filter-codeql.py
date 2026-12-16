#!/usr/bin/env python3
"""Copy CodeQL SARIF, omitting all findings confined to *.test.* files."""
import argparse
import json
import re
from pathlib import Path


def indexed(items, index):
    if type(index) is int and 0 <= index < len(items):
        return items[index]
    return None


def test_location(location, artifacts):
    artifact = location.get("physicalLocation", {}).get("artifactLocation", {})
    if "index" in artifact:
        source = indexed(artifacts, artifact["index"])
        if not source:
            return False
        stored = source.get("location", {})
        if any(stored[k] != artifact[k] for k in ("uri", "uriBaseId") if k in stored and k in artifact):
            return False
        artifact = {**stored, **artifact}
    # Accept only unambiguous repository-relative URIs.
    uri = artifact.get("uri", "")
    if artifact.get("uriBaseId", "%SRCROOT%") != "%SRCROOT%" or not isinstance(uri, str):
        return False
    if re.search(r"[%?#:\\\s]", uri) or any(p in ("", ".", "..") for p in uri.split("/")):
        return False
    return bool(re.fullmatch(r".+\.test\..+", uri.rsplit("/", 1)[-1]))


def omit(run, result):
    if not result.get("locations"):
        return False
    locations = result["locations"] + result.get("relatedLocations", [])
    stacks = list(result.get("stacks", []))
    for flow in result.get("codeFlows", []):
        for thread in flow.get("threadFlows", []):
            for step in thread.get("locations", []):
                locations.append(step.get("location", {}))
                if "stack" in step:
                    stacks.append(step["stack"])
    for stack in stacks:
        locations.extend(frame.get("location", {}) for frame in stack.get("frames", []))
    return all(test_location(loc, run.get("artifacts", [])) for loc in locations)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    report = json.loads(args.source.read_text(encoding="utf-8"))
    for run in report["runs"]:
        if "results" in run:
            run["results"] = [r for r in run["results"] if not omit(run, r)]
    args.destination.write_text(json.dumps(report), encoding="utf-8")


if __name__ == "__main__":
    main()
