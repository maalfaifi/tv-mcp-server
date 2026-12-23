#!/bin/sh
# Compiles the server's pure-Java core plus its tests with JDK 17 and runs them on this Mac's JVM.
# No device or download needed; test-android.sh, at the end, needs the Android SDK. Called by the repo's scripts/test.sh.
set -eu

HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JDK=${TVMCP_JDK:-/opt/homebrew/opt/openjdk@17/bin}
OUT="$HERE/build/test"

for tool in javac java; do
    [ -x "$JDK/$tool" ] || { echo "test.sh: $JDK/$tool not found (set TVMCP_JDK to a JDK 17 bin dir)" >&2; exit 1; }
done

rm -rf "$OUT" && mkdir -p "$OUT/classes"
# The real contract: core tests and the contract check run against protocol/bundle.py's output.
python3 "$HERE/../../protocol/bundle.py" > "$OUT/tools.json"
# --release 8 keeps core to the Java 8 API subset that Android (minSdk 26) provides.
"$JDK/javac" --release 8 -Xlint:all -Xlint:-options -Werror -encoding UTF-8 -d "$OUT/classes" \
    $(find "$HERE/src/app/androidtv/mcpserver/core" "$HERE/tests" -name '*.java')
"$JDK/java" -Dtvmcp.bundle="$OUT/tools.json" -Dtvmcp.fixtures="$HERE/tests/fixtures" -cp "$OUT/classes" app.androidtv.mcpserver.core.TestMain

# The server's real responses, checked against protocol/ by the contract's own validator.
"$JDK/java" -Dtvmcp.bundle="$OUT/tools.json" -Dtvmcp.fixtures="$HERE/tests/fixtures" -cp "$OUT/classes" app.androidtv.mcpserver.core.ContractDump "$OUT/responses"
TVMCP_DUMP_DIR="$OUT/responses" python3 "$HERE/tests/test_server_contract.py"

"$HERE/test-android.sh"
