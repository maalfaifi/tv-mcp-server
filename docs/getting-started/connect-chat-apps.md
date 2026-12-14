# Connect Claude, ChatGPT or Gemini

Drive TV from chat apps, web or phone, anywhere. No Mac needed. First: [TV setup](tv-setup.md).

Relay: ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (own relay: [deploy](../guides/deploy-relay.md)).

## 1. Pair the TV

1. Open app on TV: shows code + QR (if not: **New code**).
2. Scan QR, sign in with passkey, type last 4 letters of code. Or open
   ~~`https://remote-tv.wild-fire-burn.link/pair`~~ `https://askremote.app/pair`, sign in, type whole code.
3. Check TV model, name it, **Link TV**. Only link a TV you are looking at. Someone sent you the link or code? **Not my
   TV**.

## 2. Add the MCP server to a chat app

Add ~~`https://remote-tv.wild-fire-burn.link/mcp`~~ `https://askremote.app/mcp`, approve on relay's "Connect …?" page.
OAuth client ID and secret: leave empty.

| App | Where | Web | iPhone app |
|---|---|---|---|
| Claude | Settings → Connectors (Plugins) → Add custom connector | yes | yes |
| ChatGPT | Plugins → Add → Add custom MCP server | yes | yes |
| Gemini | gemini.google.com/devmode → Create new (custom MCP) | yes | no (custom MCP not shown) |

Claude, ChatGPT: add on web, shows up in iPhone app.

## 3. Use it

"Which TVs do I have?" (`list_tvs`), "open YouTube on the TV". Several TVs: tools take `tv` argument.

## Reconnect after a relay reset

Clearing relay's D1/KV deletes all accounts, pairings, grants. Then: new account, pair TV again, reconnect each chat app
(Claude shows warning on connector until then).
