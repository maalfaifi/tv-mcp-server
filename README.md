# TVPilot

An LLM agent that operates **Android TV / Google TV** the way a person with a remote would: you say what you
want ("open YouTube and search for X"), it drives the TV. Users bring their own OpenAI-compatible model;
TVPilot hosts no model.

This is a monorepo. The agreed architecture is in
[`docs/architecture-decisions.md`](docs/architecture-decisions.md) (it wins over `docs/architecture-draft.md`).

## Architecture

The **agent host** is the brain: it runs the loop, talks to the LLM and enforces the safety policy. The **TV**
is only an executor: a sideloaded daemon exposes `tv_*` tools over MCP and runs every one of them on the device.

```
 Clients (chat)            Agent host = the brain               TV = executor only
 ──────────────            ──────────────────────               ──────────────────
 CLI on the Mac     ──►    Python agent on the Mac    ──MCP──►  TVPilot daemon (Android,
 LAN web chat page  ──►    (later: Swift port in the   (LAN)     sideloaded on the TV)
 (later: iOS app)          iOS app)                              executes every tv_* tool:
                           BYO OpenAI-compatible LLM             snapshot, focus, select, key,
                           Safety policy lives here              type, launch, media, ...
```

The tool contract between the two is language-neutral (JSON Schema), so the host can later be ported to Swift.

## Layout

| Path | Status | What |
|---|---|---|
| [`docs/`](docs/) | exists | Architecture decisions, the original draft, and the app perception audit |
| [`prototype/`](prototype/README.md) | exists, **frozen** | The original Python + ADB prototype: working reference and test bed, not developed further |
| [`scripts/test.sh`](scripts/test.sh) | exists | Runs every test suite in the repo |
| [`protocol/`](protocol/README.md) | exists | Language-neutral `tv_*` tool contract: MCP tool definitions (JSON Schema), the model's operating guide, examples, contract tests |
| `apps/tv-daemon/` | planned | The on-TV MCP daemon (Java, built with a no-Gradle `build.sh`) |
| `apps/host/` | planned | New Python agent host + CLI + LAN web chat |
| `apps/ios/` | planned (later) | iOS app that becomes the host via a Swift port |

## Tests

From the repo root:

```
scripts/test.sh
```

It runs every suite (the prototype's offline tests and the protocol contract tests) and exits non-zero on any failure. No TV or API key
is needed.

## Docs

- [`docs/architecture-decisions.md`](docs/architecture-decisions.md): the agreed architecture and tool contract v0
- [`docs/app-perception-audit.md`](docs/app-perception-audit.md): what real TV apps expose to perception
- [`docs/architecture-draft.md`](docs/architecture-draft.md): background reasoning (superseded where it differs)
- [`protocol/README.md`](protocol/README.md): the `tv_*` tool contract (MCP transport, snapshot model, safety floor, errors)
- [`prototype/README.md`](prototype/README.md): how the frozen prototype works and how to run it
