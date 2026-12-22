# Set up the TV

Then connect: [chat apps](connect-chat-apps.md) (relay) or [Claude Code](connect-claude-code-lan.md) (LAN).

## 1. Install the app

App: **AskRemote**, `app.androidtv.mcpserver`. No computer: TV's **Downloader** app → `<relay host>/apk`
(`askremote.app/apk`) → install
([how it's served](../guides/deploy-relay.md#tv-apk-at-apk)). Developers: [build and install](../guides/build-and-install.md).

Open once: server starts, keeps running in background, starts on boot.

## 2. Turn on its accessibility service

App → **Turn on accessibility** opens the TV's Accessibility settings → **AskRemote** → on (by hand: Settings → Device
Preferences → Accessibility). Not listed (some Skyworth TVs): Accessibility shortcut → shortcut service **AskRemote**,
then hold Down and Back. Reads screen and acts through it; without it, tree
and action tools answer `permission-missing`.

## 3. Optional: USB debugging

| | Can do |
|---|---|
| Without | read screen, screenshots (Android 11+), launch apps, open links, focus/click, type in most fields and submit (Android 11+), volume, media keys, see that something plays |
| With, also | screenshots on Android 8-10, what plays (title, position, paused), seek, type in every field, every remote key |

Per tool and Android version: [capabilities](../reference/capabilities.md).

Below Android 13: app → **Set up USB debugging** says what is left and opens the matching Settings page
([how](../reference/server-internals.md#setup-on-the-servers-screen)). From Android 13 the app does not offer it; a link
made earlier keeps working. Steps:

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
- **Turn on accessibility** (while it is off), then **Set up USB debugging** (below Android 13, while the local ADB link is
  not connected)
- **More options**: server status, LAN URL, token + `claude mcp add` line, **Stop server**, **New token**, **Unpair**
  (last two: press twice)
