#!/bin/bash
# Two fresh profiles connect through Keyline-shared links, on a local relay inside a private network namespace.
# Usage (as root, inside `unshare -mn`): roundtrip.sh create | roundtrip.sh connect
MODE=$1
W=${WORK:-$PWD/keyline-core-work}/rt
B=${WORK:-$PWD/keyline-core-work}
ip link set lo up
if [ "$MODE" = create ]; then rm -rf $W; mkdir -p $W/etc $W/var; fi
mkdir -p /etc/opt/simplex /var/opt/simplex
mount --bind $W/etc /etc/opt/simplex; mount --bind $W/var /var/opt/simplex
cd $W
if [ "$MODE" = create ]; then
  $B/smp-server init --yes --ip 127.0.0.1 --no-password -l > init.log 2>&1
  sed -i -e "s/^port = 5223,443/port = 5223/" -e "s/^https = 443/# https = 443/" -e "s/^cert = \/etc\/opt\/simplex\/web.crt/# cert/" -e "s/^key = \/etc\/opt\/simplex\/web.key/# key/" /etc/opt/simplex/smp-server.ini
fi
FP=$(cat /etc/opt/simplex/fingerprint)
SRV="smp://$FP@127.0.0.1:5223"
$B/smp-server start > server-$MODE.log 2>&1 &
sleep 3
CLI=$B/simplex-chat-cli
OPTS="-s $SRV --xftp-server xftp://abc@127.0.0.1:443 -y --smp-proxy never"
if [ "$MODE" = create ]; then
  $CLI -d $W/ava/k --user-display-name ava $OPTS -e '/ad' -t 4 > ava-ad.txt 2>&1
  $CLI -d $W/ava/k $OPTS -e '/auto_accept on' -t 2 > ava-aa.txt 2>&1
  $CLI -d $W/ava/k $OPTS -e '/c' -t 4 > ava-inv.txt 2>&1
  grep -o -E '(https://|simplex:/)[^ ]*' ava-ad.txt | head -1 > address.core
  grep -o -E '(https://|simplex:/)[^ ]*' ava-inv.txt | head -1 > invitation.core
  cat address.core invitation.core
else
  ADDR=$(cat decoded-address.txt); INV=$(cat decoded-invitation.txt)
  ( $CLI -d $W/ava/k $OPTS -e '/contacts' -t 40 > ava-run.txt 2>&1 ) &
  ZP=$!
  sleep 2
  $CLI -d $W/friend1/k --user-display-name friend1 $OPTS -e "/c $INV" -t 15 > friend1.txt 2>&1
  $CLI -d $W/friend2/k --user-display-name friend2 $OPTS -e "/c $ADDR" -t 15 > friend2.txt 2>&1
  wait $ZP
  $CLI -d $W/friend1/k $OPTS -e '/contacts' -t 3 > friend1-contacts.txt 2>&1
  $CLI -d $W/friend2/k $OPTS -e '/contacts' -t 3 > friend2-contacts.txt 2>&1
  $CLI -d $W/ava/k $OPTS -e '/contacts' -t 3 > ava-contacts.txt 2>&1
  echo "== ava contacts"; cat ava-contacts.txt; echo "== friend1"; cat friend1-contacts.txt; echo "== friend2"; cat friend2-contacts.txt
fi
pkill -f "$B/smp-server" ; true
