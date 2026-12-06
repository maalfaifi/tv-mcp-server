#!/bin/sh
# Compiles the daemon's pure-Java core plus its tests with JDK 17 and runs them on this Mac's JVM.
# No Android SDK, device or download needed. Called by the repo's scripts/test.sh.
set -eu

HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JDK=${TVPILOT_JDK:-/opt/homebrew/opt/openjdk@17/bin}
OUT="$HERE/build/test"

for tool in javac java; do
    [ -x "$JDK/$tool" ] || { echo "test.sh: $JDK/$tool not found (set TVPILOT_JDK to a JDK 17 bin dir)" >&2; exit 1; }
done

rm -rf "$OUT" && mkdir -p "$OUT/classes"
# --release 8 keeps core to the Java 8 API subset that Android (minSdk 26) provides.
"$JDK/javac" --release 8 -Xlint:all -Xlint:-options -Werror -encoding UTF-8 -d "$OUT/classes" \
    $(find "$HERE/src/app/tvpilot/daemon/core" "$HERE/tests" -name '*.java')
"$JDK/java" -cp "$OUT/classes" app.tvpilot.daemon.core.TestMain
