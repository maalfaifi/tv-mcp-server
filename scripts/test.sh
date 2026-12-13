#!/bin/sh
# Run every test suite in the tv-mcp-server monorepo from the repo root.
# Exits non-zero as soon as any suite fails.
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

echo "==> protocol (tool contract)"
python3 -m unittest discover -s protocol/tests -v

echo "==> design (colour tokens)"
python3 -m unittest discover -s design/tests -v

echo "==> apps/androidtv-mcp-server (Java core on the Mac JVM)"
apps/androidtv-mcp-server/test.sh

echo "==> apps/relay (Cloudflare Worker: tsc + vitest in workerd)"
apps/relay/test.sh

echo "==> all test suites passed"
