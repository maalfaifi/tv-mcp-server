# Documentation

Index of the project's docs, grouped by what you want to do. What is live, installed or untested is only in
[AGENTS.md](../AGENTS.md#current-state); the other docs describe how things work. Reports are dated and stay as written.

## Getting started

- [Set up the TV](getting-started/tv-setup.md): install the app, accessibility, optional USB debugging
- [Connect Claude, ChatGPT or Gemini](getting-started/connect-chat-apps.md): pair the TV with the relay, add the connector
- [Connect Claude Code on the LAN](getting-started/connect-claude-code-lan.md): token, `claude mcp add`

## Guides (developers)

- [Build and install the server](guides/build-and-install.md)
- [Debug the server on the TV](guides/debugging.md): logs, node dumps, debug knobs
- [Deploy the relay](guides/deploy-relay.md)
- [Run the live task suite](guides/live-task-suite.md)

## Reference

- [Tool contract](../protocol/README.md): the `tv_*` tools, snapshot model, safety floor, errors (normative)
- [Relay wire contract](../protocol/relay.md): TV ↔ relay
- [Model's operating guide](../protocol/guide.md): served to models as MCP instructions
- [Capabilities by input path](reference/capabilities.md): each tool with and without USB debugging, per Android version
- [Design language](reference/design-language.md): frosted glass, the shared colour tokens, rules
- [Server internals](reference/server-internals.md): how the server implements each area
- [Device notes: Xiaomi MiTV](reference/device-notes.md): measurements, quirks, values to restore

## Architecture (explanation)

- [Overview](architecture/overview.md)
- [Decisions](architecture/decisions.md): the agreed architecture, A1 onward
- [Input paths](architecture/input-paths.md): ADB vs accessibility, and the rejected TV remote route
- [Remote relay](architecture/remote-relay.md): relay design
- [Plans: Free / Pro](architecture/subscriptions-proposal.md): daily limit, coupons, PayPal payments, rollout
- [Archive: architecture draft v0.1](architecture/archive/architecture-draft.md): superseded background

## Reports

- [App perception audit](reports/app-perception-audit.md): what real TV apps expose (2026-12-06)
- [Live suite results](reports/live-suite-results.md): dated runs
- [Relay security review](reports/relay-security-review.md): pre-launch findings (2026-12-11)

## Legal (drafts, lawyer review)

- [Privacy policy](legal/privacy-policy.md): draft, `{{NAME}}` tokens
- [Terms of service](legal/terms-of-service.md): draft, `{{NAME}}` tokens
