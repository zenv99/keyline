#!/usr/bin/env bash
# Stage 1: WhatsApp Go wrapper tests (including the SOCKS stub test) and klwhatsapp.aar.
set -uo pipefail
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
echo "=== WhatsApp: Go tests + klwhatsapp.aar ==="
bash scripts/build-whatsapp-aar.sh
rc=$?
if [ $rc -eq 0 ]; then
  stat -c '%s bytes  %n' pc-android/libs/klwhatsapp.aar
  unzip -l pc-android/libs/klwhatsapp.aar | grep -E 'libgojni\.so|classes\.jar'
  unzip -p pc-android/libs/klwhatsapp.aar jni/arm64-v8a/libgojni.so | gzip -c | wc -c | awk '{print $1 " bytes gzipped (libgojni.so)"}'
fi
echo "STAGE whatsapp rc=$rc"
exit $rc
