#!/bin/bash
# T-2 (notification from Debian) and T-5 (backend cold start). Run inside Debian.
. "$(dirname "$0")/../lib.sh"
require_debian

TN=/data/data/com.termux/files/usr/bin/termux-notification
if out=$("$TN" --title Illuminati --content "T-2: from Debian" 2>&1); then
  echo "Check your notifications for 'T-2: from Debian'."
  read -r -p "Did it appear? [y/n] " a
  [ "$a" = y ] && record T-2 PASS "termux-notification works from Debian" \
               || record T-2 FAIL "command ran but nothing appeared; backend needs a Termux-side helper"
else
  record T-2 FAIL "error: ${out:0:150}; backend needs a Termux-side helper"
fi

[ -x /root/p0venv/bin/uvicorn ] || { python3 -m venv /root/p0venv && /root/p0venv/bin/pip install -q fastapi uvicorn; }
pkill -f 'uvicorn hello:app' 2>/dev/null; sleep 1
t0=$(date +%s%N)
( cd "$P0_DIR/tests" && /root/p0venv/bin/uvicorn hello:app --host 127.0.0.1 --port 8765 >/dev/null 2>&1 & )
for _ in $(seq 1 100); do curl -sf 127.0.0.1:8765/health >/dev/null && break; sleep 0.1; done
ms=$(( ($(date +%s%N) - t0) / 1000000 ))
if curl -sf 127.0.0.1:8765/health | grep -q '"ok":true' && [ $ms -le 5000 ]; then
  record T-5 PASS "health answered in ${ms} ms"
else
  record T-5 FAIL "no answer or slow (${ms} ms)"
fi
echo "Backend left running for T-7: from another device on the same Wi-Fi, curl http://<phone IP>:8765/health must FAIL."
echo "Stop it with: pkill -f 'uvicorn hello:app'"
