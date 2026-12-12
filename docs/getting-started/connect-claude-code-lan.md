# Connect Claude Code on the LAN

Register the TV's server in Claude Code on a computer on the same network (decision A22). Do
[TV setup](tv-setup.md) first.

## 1. Get the token

On the TV, open the server's screen and press **More options**: it shows the token and the exact command below filled
in. A [debug build](../guides/build-and-install.md#release-and-debug-builds) also gives it over ADB (a release build
refuses `run-as`):

```
adb -s <tv-ip>:5555 shell run-as app.androidtv.mcpserver cat files/auth_token
```

**New token** on that screen (press twice within 5 s) replaces it; every client must then register again.

## 2. Register the server

Keep the token in Claude's own config or an environment variable, never in a repo:

```
claude mcp add --transport http tv http://<tv-ip>:8765/mcp --header "Authorization: Bearer <token>"
```

Or, with a debug build, without printing the token:

```
claude mcp add --transport http tv http://<tv-ip>:8765/mcp \
    --header "Authorization: Bearer $(adb -s <tv-ip>:5555 shell run-as app.androidtv.mcpserver cat files/auth_token | tr -d '\r\n')"
```

`claude mcp list` then shows `tv`, and the model gets [`protocol/guide.md`](../../protocol/guide.md) as the
server instructions. A running MCP client keeps its old connection after a token change: restart it.

The endpoint is also discoverable over mDNS: `dns-sd -B _tvmcp._tcp`, then `dns-sd -L <instance> _tvmcp._tcp local`.

## 3. Use it

Ask Claude Code, for example, "open YouTube and search for lofi". It starts with `tv_info` and works from the tool
results.

Manual check with curl (token in `$TOKEN`):

```
curl -s -X POST http://<tv-ip>:8765/mcp -H "Authorization: Bearer $TOKEN" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"info","arguments":{}}}'
```
