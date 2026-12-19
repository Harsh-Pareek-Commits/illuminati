#!/data/data/com.termux/files/usr/bin/bash
# P-1..P-3 and P-6, measured from Termux. Run on battery, not charging.
#   p_perf.sh before   -> snapshot, then start the loop inside Debian
#   p_perf.sh after    -> compare and record
#   p_perf.sh idle     -> 5 minutes after the loop: nothing must be running
. "$(dirname "$0")/../lib.sh"
require_termux
snap="$RESULTS/perf.before.json"

case "$1" in
  before)
    termux-battery-status > "$snap"; cat "$snap"
    du -sh "$PREFIX/var/lib/proot-distro/installed-rootfs/debian" | tee "$RESULTS/perf.storage.txt"
    ;;
  after)
    now=$(termux-battery-status)
    t0=$(jq .temperature "$snap"); t1=$(echo "$now" | jq .temperature)
    b0=$(jq .percentage "$snap"); b1=$(echo "$now" | jq .percentage)
    rise=$(echo "$t1 - $t0" | bc); used=$((b0 - b1))
    gb=$(du -sk "$PREFIX/var/lib/proot-distro/installed-rootfs/debian" | awk '{printf "%.2f", $1/1048576}')
    [ "$(echo "$gb <= 4" | bc)" = 1 ] && record P-1 PASS "${gb} GB" || record P-1 FAIL "${gb} GB (limit 4)"
    [ "$(echo "$rise <= 6 && $t1 <= 42" | bc)" = 1 ] && record P-2 PASS "${t0} -> ${t1} C" || record P-2 FAIL "${t0} -> ${t1} C"
    [ $used -le 5 ] && record P-3 PASS "${used}% used" || record P-3 FAIL "${used}% used (limit 5)"
    echo "P-4: did Camera open and Chrome scroll without lag during the loop? Record it by hand."
    echo "P-5: run inside Debian during a call: ps -o rss= -C node | awk '{s+=\$1} END {print s/1024 \" MB\"}'"
    ;;
  idle)
    left=$(pgrep -fa 'node|uvicorn|proot' | grep -v pgrep)
    [ -z "$left" ] && record P-6 PASS "nothing running" || record P-6 FAIL "still running: ${left:0:150}"
    ;;
  *) echo "usage: p_perf.sh before|after|idle"; exit 2 ;;
esac
