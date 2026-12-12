#!/bin/sh
# Builds the APK without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
#   default        release, not debuggable: build/androidtv-mcp-server.apk (the only one the relay serves)
#   TVMCP_DEBUG=1  dev, debuggable (run-as, relay knobs): build/androidtv-mcp-server-debug.apk
# Same package and signing key, so either installs over the other.
#
# Inputs (override with env vars; nothing is downloaded or installed):
#   TVMCP_JDK          JDK 17 bin dir           (default /opt/homebrew/opt/openjdk@17/bin)
#   TVMCP_ANDROID_SDK  dir with android-14/ (build-tools 34) and android-10/android.jar (platform 29)
#                                                 (default ~/Android/sdk-min)
#   TVMCP_KEYSTORE     signing keystore, created once if missing, password "android"
#                                                 (default ~/.android-keys/tvmcp-debug.keystore, outside the repo)
#   TVMCP_RELAY_URL    relay base URL baked in (https://...; decision A25). Empty (default): remote control stays
#                      hidden until files/relay/url is set on the TV
set -eu

HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(CDPATH= cd -- "$HERE/../.." && pwd)
JDK=${TVMCP_JDK:-/opt/homebrew/opt/openjdk@17/bin}
SDK=${TVMCP_ANDROID_SDK:-$HOME/Android/sdk-min}
BT="$SDK/android-14"
JAR="$SDK/android-10/android.jar"
KEYSTORE=${TVMCP_KEYSTORE:-$HOME/.android-keys/tvmcp-debug.keystore}
OUT="$HERE/build/apk"
if [ "${TVMCP_DEBUG:-}" = 1 ]; then
    VARIANT=debug APK="$HERE/build/androidtv-mcp-server-debug.apk" DEBUG_FLAG=--debug-mode
else
    VARIANT=release APK="$HERE/build/androidtv-mcp-server.apk" DEBUG_FLAG=
fi

fail() { echo "build.sh: $*" >&2; exit 1; }
need() { [ -e "$1" ] || fail "missing $1 ($2)"; }

need "$JDK/javac" "set TVMCP_JDK to a JDK 17 bin dir"
need "$JDK/java" "set TVMCP_JDK to a JDK 17 bin dir"
need "$JDK/keytool" "set TVMCP_JDK to a JDK 17 bin dir"
need "$BT/aapt2" "build-tools 34; set TVMCP_ANDROID_SDK"
need "$BT/zipalign" "build-tools 34; set TVMCP_ANDROID_SDK"
need "$BT/apksigner" "build-tools 34; set TVMCP_ANDROID_SDK"
need "$BT/lib/d8.jar" "build-tools 34; set TVMCP_ANDROID_SDK"
need "$BT/core-lambda-stubs.jar" "build-tools 34; set TVMCP_ANDROID_SDK"
need "$JAR" "platform 29 android.jar; set TVMCP_ANDROID_SDK"
command -v python3 >/dev/null || fail "python3 not found (runs protocol/bundle.py)"
command -v zip >/dev/null || fail "zip not found"

# versionName = the contract version; versionCode = major*10000 + minor*100 + patch.
VERSION=$(tr -d ' \n' < "$ROOT/protocol/VERSION")
echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || fail "protocol/VERSION is not MAJOR.MINOR.PATCH: $VERSION"
VERSION_CODE=$(echo "$VERSION" | awk -F. '{ print $1 * 10000 + $2 * 100 + $3 }')
[ "$VERSION_CODE" -gt 0 ] || VERSION_CODE=1

rm -rf "$OUT" && mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/assets"

echo "==> bundle protocol $VERSION"
python3 "$ROOT/protocol/bundle.py" > "$OUT/assets/tools.json"

RELAY_URL=${TVMCP_RELAY_URL:-}
case "$RELAY_URL" in
    "" | https://*) ;;
    *) fail "TVMCP_RELAY_URL must start with https://: $RELAY_URL" ;;
esac
echo "==> relay URL: ${RELAY_URL:-none}"
printf '%s' "$RELAY_URL" > "$OUT/assets/relay_url"

echo "==> aapt2 ($VARIANT)"
"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" --manifest "$HERE/AndroidManifest.xml" -I "$JAR" $DEBUG_FLAG \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION" \
    --java "$OUT/gen" -A "$OUT/assets" "$OUT/res.zip"

echo "==> javac"
# -bootclasspath android.jar: java.* resolves against what Android actually provides, not the JDK. Lambdas
# need LambdaMetafactory, which android.jar lacks: core-lambda-stubs.jar supplies it and d8 desugars them.
"$JDK/javac" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" \
    -d "$OUT/classes" \
    $(find "$HERE/src" "$OUT/gen" -name '*.java')

echo "==> d8"
"$JDK/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$JAR" --output "$OUT" \
    $(find "$OUT/classes" -name '*.class')
(cd "$OUT" && zip -q -j base.apk classes.dex)

echo "==> zipalign + sign"
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
    echo "    creating signing key $KEYSTORE"
    mkdir -p "$(dirname "$KEYSTORE")" && chmod 700 "$(dirname "$KEYSTORE")"
    "$JDK/keytool" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias tvmcp \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TV MCP server debug" >/dev/null
fi
PATH="$JDK:$PATH" "$BT/apksigner" sign --v4-signing-enabled false --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out "$OUT/signed.apk" "$OUT/aligned.apk"
PATH="$JDK:$PATH" "$BT/apksigner" verify "$OUT/signed.apk"

# Checked before it gets its final name, so a debuggable APK never sits under the release one.
BADGING=$("$BT/aapt2" dump badging "$OUT/signed.apk") || fail "aapt2 dump badging failed"
case "$VARIANT:$BADGING" in
    release:*application-debuggable*) fail "release APK is debuggable" ;;
esac
mv -f "$OUT/signed.apk" "$APK"
echo "==> $APK ($VARIANT, $(wc -c < "$APK" | tr -d ' ') bytes, version $VERSION / $VERSION_CODE)"
