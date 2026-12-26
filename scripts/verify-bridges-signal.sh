#!/usr/bin/env bash
# Stage 2: Signal Rust host tests and arm64 libklsignal.so. A failure here does not stop the other stages.
set -uo pipefail
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
echo "=== Signal: Rust host tests + libklsignal.so ==="
bash scripts/build-signal-so.sh
rc=$?
echo "STAGE signal rc=$rc"
exit $rc
