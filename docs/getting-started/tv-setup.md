# Set up the TV

Install the server app on the TV and give it what it needs. Then connect a client:
[chat apps through the relay](connect-chat-apps.md) or [Claude Code on the LAN](connect-claude-code-lan.md).

## 1. Install the app

Sideload the APK, `app.androidtv.mcpserver` (label **AskRemote**). Without a computer: in the TV's
**Downloader** app enter `<relay host>/apk` (for example ~~`remote-tv.wild-fire-burn.link/apk`~~ `askremote.app/apk`) and install
([how the relay serves it](../guides/deploy-relay.md#tv-apk-at-apk)). Developers build and install it with adb:
[build and install](../guides/build-and-install.md). Open it once: it starts the server, which keeps running in
the background and starts again on boot.

## 2. Turn on its accessibility service

Settings → Device Preferences → Accessibility → **AskRemote** → on. The server reads the screen and acts on it
through this service; without it, tree and action tools answer `permission-missing`.

## 3. Optional: USB debugging

Without it the server reads the screen, launches apps, opens links, focuses and clicks elements, types into most
fields and controls volume and media keys. With it the server also takes screenshots, reads playback state, seeks,
types through its own keyboard and presses every remote key. Per tool and Android version:
[capabilities](../reference/capabilities.md).

Quickest: on the server's screen press **Allow full access**, then **Continue**. With its accessibility service on,
the app turns on Developer options and USB debugging and accepts the prompt for its own key by itself
([how it works](../reference/server-internals.md#allow-full-access)). TVs that open ADB only through Android 11+
"Wireless debugging" (pairing) are not covered: the screen says so. By hand:

1. Settings → About → press **Build** 7 times.
2. Settings → Device Preferences → Developer options → turn on **USB debugging** (Android debugging; network
   debugging must stay on).
3. Open the app. When "Allow USB debugging?" opens for the app's own key, tick **Always allow** and press
   **Allow**. If nothing shows, wake the TV: the prompt can hide under the screensaver. If it was dismissed,
   it shows again about a minute later.

To revoke: Developer options → **Revoke USB debugging authorizations**. That revokes every allowed key, a
computer's adb key included, which then needs its own prompt accepted again.

## The server's screen

Remote control first: the pairing code and QR code, or once paired **Ready** with an example prompt. Below:
**Turn on/off remote control**, **Allow full access** (while the local ADB link is not connected) and **More
options**: server status, the LAN URL, the token with the exact `claude mcp add` line, **Stop server**, **New
token** and **Unpair** (these two: press twice).
