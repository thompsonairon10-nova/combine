#!/usr/bin/env bash
# Offline regression check. Both adb and nc are fixtures, with a disposable HOME.
set -euo pipefail
agent="$(cd "$(dirname "$0")/.." && pwd)/autostart/macos/adb-autoconnect.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export HOME="$tmp" PATH="$tmp:$PATH" ADB_PATH="$tmp/adb" NOVA_ADB_TARGET=192.0.2.1:5555
cat > "$tmp/adb" <<'MOCK'
#!/bin/sh
echo "$*" >> "$HOME/calls"
case "$1" in
  devices) echo "usb-fixture device"; if [ "$scenario" = ready ]; then echo "$NOVA_ADB_TARGET device"; fi ;;
  connect) echo "connected" ;;
esac
MOCK
cat > "$tmp/nc" <<'MOCK'
#!/bin/sh
test "$scenario" = available
MOCK
if [ "$(uname)" != Darwin ]; then
  # The macOS agent uses BSD stat -f %z when rotating logs.
  printf '#!/bin/sh\nwc -c < "$3"\n' > "$tmp/stat"
  chmod +x "$tmp/stat"
fi
chmod +x "$tmp/adb" "$tmp/nc"
for scenario in ready closed available; do
  export scenario
  : > "$tmp/calls"
  bash "$agent"
  printf '%s\n' start-server devices > "$tmp/expected"
  if [ "$scenario" = available ]; then echo "connect $NOVA_ADB_TARGET" >> "$tmp/expected"; fi
  diff -u "$tmp/expected" "$tmp/calls"
  echo "PASS $scenario"
done
