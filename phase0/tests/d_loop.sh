#!/bin/bash
# 9-call loop (3 per CLI) used by the D (survival) and P (performance) tests.
# Runs at low CPU priority. Log: results/loop.log. Usage: d_loop.sh <label>
. "$(dirname "$0")/../lib.sh"
require_debian; load_agents; ensure_workdir

label="${1:-loop}"
log="$RESULTS/loop.log"
echo "=== $label start $(date -Iseconds)" >> "$log"
for i in $(seq 1 9); do
  case $((i % 3)) in 1) cli=codex;; 2) cli=gemini;; 0) cli=claude;; esac
  t=$(date +%s)
  out=$(nice -n 10 bash -c ". '$P0_DIR/lib.sh'; load_agents; run_agent $cli plain 'Reply with OK'"); rc=$?
  printf '%s call=%d cli=%s rc=%d secs=%d out=%s\n' "$(date -Iseconds)" "$i" "$cli" "$rc" \
    "$(( $(date +%s) - t ))" "$(echo "$out" | tail -c 160 | tr '\n' ' ')" >> "$log"
done
echo "=== $label end $(date -Iseconds)" >> "$log"
n=$(sed -n "/=== $label start/,/=== $label end/p" "$log" | grep -c ' call=')
echo "$label: $n of 9 calls logged"
cat <<EOF
Record the D test you ran with this loop, e.g.:
  bash -c '. phase0/lib.sh; record D-1 PASS "screen locked 10 min, $n/9 calls"'
EOF
