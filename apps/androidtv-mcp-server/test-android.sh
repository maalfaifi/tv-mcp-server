#!/bin/sh
# Tests the Android side's reading and typing (src/.../android) on this Mac's JVM: compiled against the real android.jar,
# run against the small stand-ins in android-tests/fakes. Called by test.sh, whose compiled core it uses.
# Without an Android SDK it is skipped, and says so.
set -eu

HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JDK=${TVMCP_JDK:-/opt/homebrew/opt/openjdk@17/bin}
SDK=${TVMCP_ANDROID_SDK:-$HOME/Android/sdk-min}
JAR="$SDK/platform-34/android.jar"
LAMBDAS="$SDK/android-14/core-lambda-stubs.jar"
CORE="$HERE/build/test/classes"
OUT="$HERE/build/test-android"
TESTS="$HERE/android-tests"
ANDROID="$HERE/src/app/androidtv/mcpserver/android"

for f in "$JAR" "$LAMBDAS"; do
    [ -e "$f" ] || { echo "test-android.sh: SKIPPED, no $f (set TVMCP_ANDROID_SDK)" >&2; exit 0; }
done
[ -d "$CORE" ] || { echo "test-android.sh: run test.sh first" >&2; exit 1; }

rm -rf "$OUT" && mkdir -p "$OUT/app" "$OUT/fakes" "$OUT/tests"
# The app as build.sh compiles it, so a stand-in that differs from Android fails to link. Its server is a stand-in too.
"$JDK/javac" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$JAR:$LAMBDAS" \
    -cp "$CORE" -sourcepath "$HERE/src" -d "$OUT/app" \
    "$ANDROID/NodeCapture.java" "$ANDROID/TvAccessibilityService.java" "$ANDROID/AccessibilityEditor.java" \
    "$TESTS/fakes/app/androidtv/mcpserver/android/McpServerService.java"
"$JDK/javac" --release 8 -Xlint:-options -encoding UTF-8 -cp "$JAR" -d "$OUT/fakes" \
    $(find "$TESTS/fakes" -name '*.java')
"$JDK/javac" --release 8 -Xlint:-options -encoding UTF-8 -cp "$OUT/fakes:$OUT/app:$CORE:$JAR" -d "$OUT/tests" \
    $(find "$TESTS/app" -name '*.java')
"$JDK/java" -cp "$OUT/tests:$OUT/fakes:$OUT/app:$CORE:$JAR" app.androidtv.mcpserver.android.AndroidTestMain
