# Set up the TV

Then connect: [chat apps](connect-chat-apps.md) (relay) or [Claude Code](connect-claude-code-lan.md) (LAN).

## 1. Install the app

App: **AskRemote**, `app.androidtv.mcpserver`. No computer: TV's **Downloader** app → `<relay host>/apk`
(`askremote.app/apk`) → install
([how it's served](../guides/deploy-relay.md#tv-apk-at-apk)). Developers: [build and install](../guides/build-and-install.md).

Open once: server starts, keeps running in background, starts on boot.

## 2. Turn on its accessibility service

Settings → Device Preferences → Accessibility → **AskRemote** → on. Reads screen and acts through it; without it, tree
and action tools answer `permission-missing`.

## 3. Optional: USB debugging

| | Can do |
|---|---|
| Without | read screen, screenshots (Android 11+), launch apps, open links, focus/click, type in most fields, volume, media keys |
| With, also | screenshots on Android 8-10, playback state, seek, own keyboard, every remote key |

Per tool and Android version: [capabilities](../reference/capabilities.md).

Quickest: app → **Allow full access** → **Continue**. Needs accessibility on. Turns on Developer options + USB debugging,
accepts prompt for its own key ([how](../reference/server-internals.md#allow-full-access)). Not covered: TVs with only
Android 11+ "Wireless debugging" (pairing); screen says so. By hand:

1. Settings → About → press **Build** 7 times.
2. Settings → Device Preferences → Developer options → **USB debugging** on (Android debugging; network debugging must
   stay on).
3. Open app. At "Allow USB debugging?" for app's own key: tick **Always allow**, press **Allow**. Nothing shows? Wake TV:
   prompt can hide under screensaver. Dismissed? Shows again about a minute later.

Revoke: Developer options → **Revoke USB debugging authorizations**. Revokes all keys, computers' adb keys too.

## The server's screen

Top: pairing code + QR, or **Ready** with example prompt once paired. Buttons:
- **New code** (not paired): a fresh code, replacing the one shown. Opening the screen shows one by itself; an
  expired code stays expired until you press this.
- **Turn on/off remote control** (paired)
- **Allow full access** (while local ADB link not connected)
- **More options**: server status, LAN URL, token + `claude mcp add` line, **Stop server**, **New token**, **Unpair**
  (last two: press twice)
