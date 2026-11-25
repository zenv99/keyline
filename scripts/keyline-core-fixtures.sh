#!/bin/bash
# Keyline brand + connect harness (local only, nothing leaves the machine: a private network namespace + local relay).
#   1. fetch the upstream chat-core CLI (same core version as libsimplex.so) and a relay, verify their SHA-256
#   2. create fresh profiles, dump every chat / chat item / profile name the core creates (fixtures for
#      android/src/test/.../KeylineCoreFreshProfileTest), and real address / invitation links (KeylineLinksTest)
#   3. after `gradlew :android:testFossPcTestUnitTest` wrote build/keyline-links/decoded-*.txt, connect two fresh
#      profiles with the links exactly as the app hands them to the core:   keyline-core-fixtures.sh connect
# Needs: sudo (unshare -mn), curl.
set -euo pipefail
WORK=${WORK:-/workspace/keyline-brand-audit}
MP=$(cd "$(dirname "$0")/../src/simplex-chat/apps/multiplatform" && pwd)
FIX=$MP/android/src/test/resources/keyline-core-fixtures
mkdir -p "$WORK"; cd "$WORK"
fetch() { # url sha out
  [ -x "$3" ] && echo "$2  $3" | sha256sum -c --quiet && return
  curl -fsSL "$1" -o "$3"; echo "$2  $3" | sha256sum -c --quiet; chmod +x "$3"
}
fetch https://github.com/simplex-chat/simplex-chat/releases/download/v7.1.4/simplex-chat-ubuntu-22_04-x86_64 \
  344e52fb4794bf86b0ec01534692f9b930de2c36b3af21dad45045e5af59f22f simplex-chat-cli
fetch https://github.com/simplex-chat/simplexmq/releases/download/v7.1.0/smp-server-ubuntu-22_04-x86_64 \
  d4eac837d22e5e1d4e622d54af36ad51a195a259a609163bfae860f634472a01 smp-server
cp "$(dirname "$0")/keyline-roundtrip.sh" "$WORK/roundtrip.sh"
case "${1:-create}" in
  create)
    sudo unshare -mn "$WORK/roundtrip.sh" create
    cp rt/address.core "$FIX/roundtrip-address.core"; cp rt/invitation.core "$FIX/roundtrip-invitation.core"
    echo "fixtures updated in $FIX; now run: ./gradlew :android:testFossPcTestUnitTest, then $0 connect" ;;
  connect)
    cp "$MP/android/build/keyline-links/decoded-address.txt" "$MP/android/build/keyline-links/decoded-invitation.txt" rt/
    sudo unshare -mn "$WORK/roundtrip.sh" connect ;;
esac
