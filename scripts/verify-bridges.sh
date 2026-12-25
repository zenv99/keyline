#!/usr/bin/env bash
# Runs all bridge stages in order and keeps going after a failure, so one Signal failure
# does not block the WhatsApp and Kotlin/iMessage tests. Prefer the separate staged jobs.
set -uo pipefail
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
bash scripts/verify-bridges-whatsapp.sh; wa=$?
bash scripts/verify-bridges-signal.sh; sig=$?
bash scripts/verify-bridges-kotlin.sh; kt=$?
echo "SUMMARY whatsapp=$wa signal=$sig kotlin=$kt"
[ $wa -eq 0 ] && [ $sig -eq 0 ] && [ $kt -eq 0 ]
