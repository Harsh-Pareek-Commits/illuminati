#!/data/data/com.termux/files/usr/bin/bash
# Termux side. Starts the Phase 0 test backend inside Debian on 127.0.0.1:8765.
# Called by the test APK through Termux's RUN_COMMAND intent (T-6), or by hand.
REPO="$(cd "$(dirname "$0")/.." && pwd)"
LOG="$REPO/phase0/results/backend.log"
mkdir -p "$REPO/phase0/results"
echo "$(date -Iseconds) start requested" >> "$LOG"
termux-wake-lock 2>/dev/null
nohup proot-distro login debian --bind "$REPO:/root/illuminati" -- bash -lc \
  'cd /root/illuminati/phase0/tests && exec /root/p0venv/bin/uvicorn hello:app --host 127.0.0.1 --port 8765' \
  >> "$LOG" 2>&1 &
echo "started, pid $!" >> "$LOG"
