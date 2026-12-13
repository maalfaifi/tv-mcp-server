# Connect Claude, ChatGPT or Gemini

Drive the TV from chat apps on the web or the phone, from anywhere, through the remote relay. No Mac needed: the TV
app connects out to the relay. Do [TV setup](tv-setup.md) first.

Relay: ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (running your own: [deploy the relay](../guides/deploy-relay.md)).

## 1. Pair the TV

1. Open the server app on the TV. It shows a code and a QR code (if not: **New code**).
2. Scan the QR code, sign in with your passkey and type the last 4 letters of the code on the TV. Or open
   ~~`https://remote-tv.wild-fire-burn.link/pair`~~ `https://askremote.app/pair`, sign in and type the whole code.
3. Check that the TV model is yours, name the TV and press **Link TV**. Link only a TV you are looking at: if someone
   sent you the link or code, press **Not my TV**.

## 2. Add the MCP server to a chat app

Add ~~`https://remote-tv.wild-fire-burn.link/mcp`~~ `https://askremote.app/mcp` and approve on the relay's "Connect …?" page. Leave OAuth
client ID and secret empty.

| App | Where | Web | iPhone app |
|---|---|---|---|
| Claude | Settings → Connectors (Plugins) → Add custom connector | yes | yes |
| ChatGPT | Plugins → Add → Add custom MCP server | yes | yes |
| Gemini | gemini.google.com/devmode → Create new (custom MCP) | yes | no (the app doesn't show custom MCP) |

Once added on the web, Claude and ChatGPT carry it to their iPhone apps.

## 3. Use it

Ask, for example, "which TVs do I have?" (`list_tvs`) or "open YouTube on the TV". With several TVs, tools take a
`tv` argument.

## Reconnect after a relay reset

Clearing the relay's D1/KV deletes every account, pairing and grant: create the account again, pair the TV again
and reconnect each chat app (Claude shows a warning on the connector until then).
