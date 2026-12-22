# Documentation

Docs say how things work.

## Getting started

- [Set up the TV](getting-started/tv-setup.md)
- [Connect Claude, ChatGPT or Gemini](getting-started/connect-chat-apps.md): relay
- [Connect Claude Code](getting-started/connect-claude-code-lan.md): LAN

## Guides (developers)

- [Build and install the server](guides/build-and-install.md)
- [Debug the server on the TV](guides/debugging.md): logs, node dumps, knobs
- [Deploy the relay](guides/deploy-relay.md): also PayPal, `/apk`
- [Run the live task suite](guides/live-task-suite.md)

## Reference

- [Tool contract](../protocol/README.md): `tv_*` tools, snapshot, safety floor, errors. Normative
- [Relay wire contract](../protocol/relay.md): TV ↔ relay
- [Model's guide](../protocol/guide.md): served to models as MCP instructions
- [Capabilities](reference/capabilities.md): per tool, with/without USB debugging, per Android version
- [Server internals](reference/server-internals.md): how server implements each area
- [Device notes: Xiaomi MiTV, TCL](reference/device-notes.md): timings, quirks, values to restore
- [Design language](reference/design-language.md): frosted glass, colour tokens

## Architecture

- [Overview](architecture/overview.md)
- [Decisions](architecture/decisions.md): what and why
- [Input paths](architecture/input-paths.md): ADB vs accessibility
- [Remote relay](architecture/remote-relay.md)
- [Plans: Free / Pro](architecture/subscriptions-proposal.md): limit, coupons, PayPal
- [Archived draft](architecture/archive/architecture-draft.md): superseded
