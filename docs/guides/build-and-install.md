# Build and install the server

Build the APK on the Mac, install it on the TV over adb and enable its accessibility service. Ask the owner before
installing, enabling any accessibility service or connecting the server to local ADB.

## Build

Needs only what is already installed (nothing is downloaded): Homebrew `openjdk@17` at
`/opt/homebrew/opt/openjdk@17`, `~/Android/sdk-min` (`android-14` = build-tools 34, `android-10/android.jar` =
platform 29), `python3`, `zip`. Never reinstall toolchains that already exist.

```
apps/androidtv-mcp-server/build.sh                                         # LAN only
TVMCP_RELAY_URL=https://askremote.app apps/androidtv-mcp-server/build.sh   # with the relay
```

Relay URL: ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app`.

### Release and debug builds

| Build | Command | Output in `apps/androidtv-mcp-server/build/` |
|---|---|---|
| Release (default) | as above | `androidtv-mcp-server.apk`, not debuggable (`build.sh` fails otherwise); the one the relay serves |
| Debug | `TVMCP_DEBUG=1` in front | `androidtv-mcp-server-debug.apk`, `android:debuggable`; never hand it out |

A debuggable app lets anyone with ADB to the TV read its private files (token, relay credentials) through `run-as`
or attach a debugger. The debug build is for `run-as` and the [tools that need it](debugging.md). Same package and
signing key: either installs over the other and keeps the data.

Steps: `protocol/bundle.py` → `assets/tools.json`; `TVMCP_RELAY_URL` → `assets/relay_url`; aapt2 compile/link
(versionName from `protocol/VERSION`, versionCode `major*10000 + minor*100 + patch`); javac (`-source/-target 8`
against `android.jar`); d8 `--min-api 26`; zipalign; apksigner.

Signing key, **outside the repo**: `~/.android-keys/tvmcp-debug.keystore` (alias `tvmcp`, password `android`),
created on first build. Overrides: `TVMCP_JDK`, `TVMCP_ANDROID_SDK`, `TVMCP_KEYSTORE`.

## Install and start

```
adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk
adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity
```

The activity starts the foreground service and shows status; the LAN URL, the token and the registration line are
under **More options** (already open in a build without a relay URL). The service also starts on boot and after an
`install -r` update, and keeps running after leaving the activity.
Reinstalls with the same signing key keep the token and the local ADB key (reconnects are silent); an uninstall
clears both and the accessibility and keyboard entries.

Then [get the token and register it in Claude Code](../getting-started/connect-claude-code-lan.md).

## Accessibility service

On the TV (Settings → Device Preferences → Accessibility → AskRemote) or over adb. Append to the existing list
rather than overwrite it, and note the old value:

```
adb -s 192.168.8.102:5555 shell settings get secure enabled_accessibility_services   # keep this value
adb -s 192.168.8.102:5555 shell settings put secure enabled_accessibility_services \
    "<old value>:app.androidtv.mcpserver/app.androidtv.mcpserver.android.TvAccessibilityService"   # just ours if old is null
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 1
```

It stays enabled across `install -r` updates; `am force-stop` on the app clears it. To turn it off (the MiTV's
values before: [device notes](../reference/device-notes.md#values-to-restore)):

```
adb -s 192.168.8.102:5555 shell settings delete secure enabled_accessibility_services
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 0
```

## Local ADB prompt

The first connect to the TV's own adbd shows "Allow USB debugging?" for the server's key: accept with "Always allow"
([TV setup](../getting-started/tv-setup.md#3-optional-usb-debugging)). How the link behaves:
[server internals](../reference/server-internals.md#local-adb-link).
