# Connect Claude Code on the LAN

Computer on same network as TV. First: [TV setup](tv-setup.md).

## 1. Get the token

TV app → **More options**: token + exact command below, filled in. Over ADB,
[debug build](../guides/build-and-install.md#release-and-debug-builds) only (release refuses `run-as`):

```
adb -s <tv-ip>:5555 shell run-as app.androidtv.mcpserver cat files/auth_token
```

**New token** (press twice within 5 s) replaces it; every client must register again.

## 2. Register the server

Token in Claude's config or env var, never in a repo:

```
claude mcp add --transport http tv http://<tv-ip>:8765/mcp --header "Authorization: Bearer <token>"
```

Debug build, without printing token:

```
claude mcp add --transport http tv http://<tv-ip>:8765/mcp \
    --header "Authorization: Bearer $(adb -s <tv-ip>:5555 shell run-as app.androidtv.mcpserver cat files/auth_token | tr -d '\r\n')"
```

Check: `claude mcp list` shows `tv`. Model gets [`protocol/guide.md`](../../protocol/guide.md) as instructions. Token
changed? Restart running MCP clients, they keep old connection.

mDNS: `dns-sd -B _tvmcp._tcp`, then `dns-sd -L <instance> _tvmcp._tcp local`.

## 3. Use it

"Open YouTube and search for lofi".

Manual check (token in `$TOKEN`):

```
curl -s -X POST http://<tv-ip>:8765/mcp -H "Authorization: Bearer $TOKEN" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"info","arguments":{}}}'
```
