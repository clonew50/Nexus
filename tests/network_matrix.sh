#!/data/data/com.termux/files/usr/bin/bash
# Nexus direct-connection device matrix.
#
# Runs the roadmap's connectivity scenarios on two real devices via adb and
# logs the on-device network state. Requires: adb, two devices attached (or
# one device + one emulator). No relay is allowed at any point.
#
# Usage: ./tests/network_matrix.sh [deviceA_serial] [deviceB_serial]

set -u
LOG_DIR="$(dirname "$0")/logs"
mkdir -p "$LOG_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
LOG="$LOG_DIR/matrix-$STAMP.log"
APP_ID="com.nexus.android"

log() { echo -e "\n== $* ==" | tee -a "$LOG"; }

DEVICES=("$@")
if [ ${#DEVICES[@]} -lt 2 ]; then
  # take the first two attached devices automatically
  mapfile -t ALL < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')
  DEVICES=("${ALL[@]:0:2}")
fi
A="${DEVICES[0]:-}"; B="${DEVICES[1]:-}"
if [ -z "$A" ] || [ -z "$B" ]; then
  echo "need two devices; found: ${DEVICES[*]:-none}" >&2
  exit 2
fi
echo "device A=$A device B=$B" | tee -a "$LOG"

check_session() {
  # asks the device to dump the Nexus connection state through the debug status
  local serial="$1"; local label="$2"
  adb -s "$serial" shell dumpsys activity services "$APP_ID/.net.ConnectionService" 2>/dev/null |
    grep -E "connected|listening|transport|peer" | head -8 | sed "s/^/[$label] /" | tee -a "$LOG"
}

log "1) identical Wi-Fi (same broadcast domain)"
adb -s "$A" shell svc wifi enable >/dev/null
adb -s "$B" shell svc wifi enable >/dev/null
sleep 25
check_session "$A" "A"; check_session "$B" "B"

log "2) two different Wi-Fi networks (routable but separate APs)"
adb -s "$B" shell svc wifi disable >/dev/null
sleep 20
check_session "$A" "A"; check_session "$B" "B"

log "3) Wi-Fi + cellular"
adb -s "$B" shell svc wifi enable >/dev/null
adb -s "$B" shell svc data enable >/dev/null
sleep 20
check_session "$A" "A"; check_session "$B" "B"

log "4) IP change (toggle Wi-Fi)"
adb -s "$A" shell svc wifi disable >/dev/null; sleep 3; adb -s "$A" shell svc wifi enable >/dev/null
sleep 25
check_session "$A" "A"; check_session "$B" "B"

log "5) internet drop (airplane mode on A)"
adb -s "$A" shell cmd connectivity airplane-mode enable >/dev/null
sleep 10
check_session "$A" "A"; check_session "$B" "B"
adb -s "$A" shell cmd connectivity airplane-mode disable >/dev/null

log "summary"
echo "direct-only check: no relay/turn endpoints may appear in the debug log."
grep -iE "relay|turn|stun" "$LOG" && echo "FAIL: relay detected" || echo "PASS: no relay usage"
log "done -> $LOG"