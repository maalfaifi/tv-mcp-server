#!/bin/sh
# Run every test suite in the TVPilot monorepo from the repo root.
# Exits non-zero as soon as any suite fails.
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

echo "==> prototype (Python, frozen)"
(cd prototype && python3 -m unittest discover -s tests -v)

echo "==> protocol (tool contract)"
python3 -m unittest discover -s protocol/tests -v

echo "==> apps/tv-daemon (Java core on the Mac JVM)"
apps/tv-daemon/test.sh

echo "==> all test suites passed"
