# Debug the server on the TV

Logs, node dumps, debug knobs. Install [debug build](build-and-install.md#release-and-debug-builds) first: reading
dumps (`run-as`) and `relay_*` knobs need it; logs and other knobs also work on release. Dumps and knobs go through
`DumpReceiver`, guarded by `android.permission.DUMP` (adb shell holds it; ordinary apps can't get it). Commands assume
`adb -s $TV` (`TV=<tv-ip>:5555`).

## Logs

```
adb logcat -s Tvmcp
```

Never logged: tokens, typed text, tool arguments, relay codes/secrets. Relay lines start `relay:`.

## Node dumps

Write current screen's node model as JSON (test fixture format):

```
adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es name launcher
adb shell run-as app.androidtv.mcpserver cat files/dumps/launcher.json > launcher.json
```

Redact names, accounts, network names before committing a dump as fixture (`tests/fixtures/`).

## Knobs

All: `adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver <extra>`. In memory unless noted:
server restart resets.

| Extra | Effect | Reset |
|---|---|---|
| `--es nav_skip accessibility` (or `accessibility,predicted`) | Navigator skips rungs (a) / (a) and (b) | `--es nav_skip none` |
| `--es type_skip set_text` | `tv_type` uses IME rung on fields that accept set_text | `--es type_skip none` |
| `--es type_skip ime_submit` | `tv_type` submit presses ENTER, not editor action | `--es type_skip none` |
| `--es type_skip node_submit` | `tv_type` submit skips the field's own enter action | `--es type_skip none` |
| `--es input_backend accessibility` | Every call takes accessibility path ([input paths](../architecture/input-paths.md)) | `--es input_backend auto` |
| `--es input_backend adb` | Every call takes ADB path | `--es input_backend auto` |
| `--es relay_url https://relay.example.com` | Debug build. Sets `files/relay/url` (persists); restarts server | `--es relay_url none` |
| `--ez relay_pair true` / `relay_on` / `relay_off` / `relay_unpair` | Debug build. New code (not paired), remote control on, off (paired), unpair | |

## Restore the keyboard

After uninstalling server mid-typing (MiTV's original values: [device notes](../reference/device-notes.md#values-to-restore)):

```
adb shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
adb shell ime disable app.androidtv.mcpserver/.android.legacy.TvmcpIme
```

## Manual MCP call

`curl` to `tools/call`: [connect Claude Code](../getting-started/connect-claude-code-lan.md#3-use-it).
