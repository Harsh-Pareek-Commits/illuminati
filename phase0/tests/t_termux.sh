#!/data/data/com.termux/files/usr/bin/bash
# T-1, T-3, T-4. Run in Termux (not Debian).
. "$(dirname "$0")/../lib.sh"
require_termux

termux-notification --title Illuminati --content "T-1: from Termux"
read -r -p "Lock the screen briefly: did 'T-1: from Termux' show? [y/n] " a
[ "$a" = y ] && record T-1 PASS "notification shown" || record T-1 FAIL "not shown"

bs=$(termux-battery-status 2>&1)
t=$(echo "$bs" | jq -r '.temperature // empty' 2>/dev/null)
[ -n "$t" ] && record T-3 PASS "temperature ${t} C, $(echo "$bs" | jq -r .percentage)%" || record T-3 FAIL "${bs:0:120}"

termux-wake-lock
read -r -p "Termux's notification should now say the wake lock is held. Does it? [y/n] " a
termux-wake-unlock
[ "$a" = y ] && record T-4 PASS "wake lock shown" || record T-4 FAIL "not shown"

curl -sf 127.0.0.1:8765/health >/dev/null \
  && echo "Backend reachable from Termux side (needed by the app)." \
  || echo "Backend not running or not reachable from Termux; run t_debian.sh first."
