#!/bin/sh
# Relay tests: generated tools.json freshness, tsc, vitest in workerd (D1, KV, Durable Objects via Miniflare).
set -eu
cd "$(dirname -- "$0")"
[ -d node_modules ] || npm ci --no-audit --no-fund
npm test --silent
