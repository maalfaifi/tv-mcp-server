# Build and install the server

Build APK on Mac, install on TV over adb, enable its accessibility service. Ask owner before installing, enabling any
accessibility service or connecting server to local ADB.

## Build

Needs only what's installed (nothing downloaded): Homebrew `openjdk@17` at `/opt/homebrew/opt/openjdk@17`,
`~/Android/sdk-min` (`android-14` = build-tools 34, `android-10/android.jar` = platform 29), `python3`, `zip`. Never
reinstall toolchains that exist.

```
apps/androidtv-mcp-server/build.sh                                         # LAN only
TVMCP_RELAY_URL=https://askremote.app apps/androidtv-mcp-server/build.sh   # with the relay
```

Relay URL: ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app`.

### Release and debug builds

| Build | Command | Output in `apps/androidtv-mcp-server/build/` |
|---|---|---|
| Release (default) | as above | `androidtv-mcp-server.apk`, not debuggable (`build.sh` fails otherwise); the one relay serves |
| Debug | `TVMCP_DEBUG=1` in front | `androidtv-mcp-server-debug.apk`, `android:debuggable`; never hand out |

Debuggable app lets anyone with ADB to TV read its private files (token, relay credentials) via `run-as` or attach a
debugger. Debug build is for `run-as` and the [tools that need it](debugging.md). Same package + signing key: either
installs over other, keeps data.

Steps: `protocol/bundle.py` → `assets/tools.json`; `TVMCP_RELAY_URL` → `assets/relay_url`; aapt2 compile/link
(versionName from `protocol/VERSION`, versionCode `major*10000 + minor*100 + patch`); javac (`-source/-target 8`
against `android.jar`); d8 `--min-api 26`; zipalign; apksigner.

Signing key, **outside repo**: `~/.android-keys/tvmcp-debug.keystore` (alias `tvmcp`, password `android`), created on
first build. Overrides: `TVMCP_JDK`, `TVMCP_ANDROID_SDK`, `TVMCP_KEYSTORE`.

## Install and start

```
adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk
adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity
```

Activity starts foreground service, shows status; LAN URL, token, registration line under **More options** (already
open in build without relay URL). Service also starts on boot and after `install -r` update, keeps running after
leaving activity.
Reinstall, same signing key: token + local ADB key kept, silent reconnect. Uninstall: clears both, plus accessibility
and keyboard entries.

Then [get token, register in Claude Code](../getting-started/connect-claude-code-lan.md).

## Accessibility service

On TV (Settings → Device Preferences → Accessibility → AskRemote) or over adb. Append to existing list, don't
overwrite; note old value:

```
adb -s 192.168.8.102:5555 shell settings get secure enabled_accessibility_services   # keep this value
adb -s 192.168.8.102:5555 shell settings put secure enabled_accessibility_services \
    "<old value>:app.androidtv.mcpserver/app.androidtv.mcpserver.android.TvAccessibilityService"   # just ours if old is null
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 1
```

Stays enabled across `install -r`; `am force-stop` on app clears it. Turn off (MiTV's values before:
[device notes](../reference/device-notes.md#values-to-restore)):

```
adb -s 192.168.8.102:5555 shell settings delete secure enabled_accessibility_services
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 0
```

## Local ADB prompt

First connect to TV's own adbd shows "Allow USB debugging?" for server's key: accept with "Always allow"
([TV setup](../getting-started/tv-setup.md#3-optional-usb-debugging)). Link behaviour:
[server internals](../reference/server-internals.md#local-adb-link).
