#!/bin/bash
# ADB auto-connect over Tailscale (macOS) — connect-only, no Wi-Fi/mDNS needed.
# Port of autostart/adb-autoconnect.ps1 (Windows) for this Mac/phone route:
# the phone's Tailscale IP was verified 2026-12-15/16 (SM-A166U, LTE or Wi-Fi).
# One pass per launchd StartInterval tick (20s):
#   - already "device" in `adb devices`      -> do nothing
#   - target:5555 not reachable (nc fails)   -> do nothing (no connect spam,
#                                               no offline adb entries created)
#   - reachable but not connected            -> `adb connect <target>` once
# Never disconnects anything and never touches USB serials. It cannot revive
# a closed phone-side listener: if adbd is not in tcpip mode (port refused),
# this quietly waits — reseeding tcpip needs a separate, explicit owner-approved
# USB step. Logs transitions only to ~/.nova-cli/logs/adb-autoconnect.log.
set -u

ADB_BIN="${ADB_PATH:-$HOME/platform-tools/adb}"
if [ ! -x "$ADB_BIN" ]; then
  ADB_BIN="$(command -v adb || true)"
fi
TARGET="${NOVA_ADB_TARGET:-100.80.5.3:5555}"
case "$TARGET" in
  *:*)
    HOST="${TARGET%%:*}"
    PORT="${TARGET##*:}"
    ;;
  *)
    HOST="$TARGET"
    PORT="5555"
    TARGET="$TARGET:$PORT"
    ;;
esac

LOG_DIR="$HOME/.nova-cli/logs"
LOG_FILE="$LOG_DIR/adb-autoconnect.log"
STATE_FILE="$LOG_DIR/adb-autoconnect.state"
mkdir -p "$LOG_DIR" 2>/dev/null || exit 1

log_line() {
  local stamp
  stamp="$(date '+%Y-%m-%dT%H:%M:%S%z')"
  printf '%s %s\n' "$stamp" "$1" >> "$LOG_FILE" 2>/dev/null || true
  # keep the log bounded, like the .ps1 watcher
  if [ -f "$LOG_FILE" ] && [ "$(stat -f %z "$LOG_FILE" 2>/dev/null || echo 0)" -gt 1048576 ]; then
    tail -n 200 "$LOG_FILE" > "$LOG_FILE.tmp" 2>/dev/null && mv "$LOG_FILE.tmp" "$LOG_FILE" 2>/dev/null || true
  fi
}

set_state() {
  local new_state="$1" prev=""
  [ -f "$STATE_FILE" ] && prev="$(cat "$STATE_FILE" 2>/dev/null || true)"
  if [ "$new_state" != "$prev" ]; then
    printf '%s\n' "$new_state" > "$STATE_FILE" 2>/dev/null || true
    case "$new_state" in
      connected) log_line "connected $TARGET" ;;
      closed)    log_line "$TARGET closed/unreachable — skipping connect" ;;
    esac
  fi
}

if [ -z "$ADB_BIN" ] || [ ! -x "$ADB_BIN" ]; then
  log_line "adb binary not found (ADB_PATH=$ADB_BIN) — cannot check $TARGET"
  exit 1
fi

"$ADB_BIN" start-server >/dev/null 2>&1 || true

DEVICES="$("$ADB_BIN" devices 2>/dev/null || true)"
if printf '%s\n' "$DEVICES" | grep -Eq "^${TARGET}[[:space:]]+device([[:space:]]|$)"; then
  set_state connected
  exit 0
fi

if ! nc -z -w 2 "$HOST" "$PORT" >/dev/null 2>&1; then
  set_state closed
  exit 0
fi

OUT="$("$ADB_BIN" connect "$TARGET" 2>&1 || true)"
OUT="$(printf '%s' "$OUT" | tr '\n' ' ' | sed 's/[[:space:]][[:space:]]*/ /g')"
log_line "connect $TARGET -> $OUT"
exit 0
