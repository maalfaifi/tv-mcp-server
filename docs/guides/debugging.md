# Debug the server on the TV

Logs, node dumps and debug knobs. Install the
[debug build](build-and-install.md#release-and-debug-builds) first: reading dumps (`run-as`) and the `relay_*` knobs
need it; logs and the other knobs also work on a release build. Dumps and knobs go through `DumpReceiver`, guarded
by `android.permission.DUMP`, which adb's shell holds and ordinary apps cannot get. Commands assume
`adb -s 192.168.8.102:5555`.

## Logs

```
adb logcat -s Tvmcp
```

Tokens, typed text, tool arguments and relay codes/secrets are never logged. Relay lines start with `relay:`.

## Node dumps

Write the current screen's node model as JSON (the test fixture format):

```
adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es name launcher
adb shell run-as app.androidtv.mcpserver cat files/dumps/launcher.json > launcher.json
```

Redact names, accounts and network names before committing a dump as a fixture (`tests/fixtures/`).

## Knobs

All are `adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver <extra>`. In memory unless noted:
a server restart resets them.

| Extra | Effect | Reset |
|---|---|---|
| `--es nav_skip accessibility` (or `accessibility,predicted`) | Navigator skips rungs (a) / (a) and (b) | `--es nav_skip none` |
| `--es type_skip set_text` | `tv_type` uses the IME rung on fields that accept set_text | `--es type_skip none` |
| `--es type_skip ime_submit` | `tv_type` submit presses ENTER instead of the editor action | `--es type_skip none` |
| `--es input_backend accessibility` | Every call takes the accessibility path ([input paths](../architecture/input-paths.md)) | `--es input_backend auto` |
| `--es input_backend adb` | Every call takes the ADB path | `--es input_backend auto` |
| `--es relay_url https://relay.example.com` | Debug build. Sets `files/relay/url` (persists); restarts the server | `--es relay_url none` |
| `--ez relay_on true` / `relay_off` / `relay_unpair` | Debug build. Remote control on, off, unpair | |

## Restore the keyboard

After uninstalling the server mid-typing (the MiTV's original values:
[device notes](../reference/device-notes.md#values-to-restore)):

```
adb shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
adb shell ime disable app.androidtv.mcpserver/.android.TvmcpIme
```

## Manual MCP call

See [connect Claude Code](../getting-started/connect-claude-code-lan.md#3-use-it) for a `curl` to `tools/call`.
