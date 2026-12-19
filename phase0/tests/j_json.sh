#!/bin/bash
# J-1..J-3: 5/5 parseable JSON answers per CLI, each call <= 60 s (initial threshold).
# Uses 15 real calls. Usage: j_json.sh [claude|codex|gemini]
. "$(dirname "$0")/../lib.sh"
require_debian; load_agents; ensure_workdir

P='Reply with only this JSON and nothing else: {"ok": true}'
for cli in ${1:-claude codex gemini}; do
  id="J-$( [ $cli = claude ] && echo 1 || ([ $cli = codex ] && echo 2 || echo 3) )"
  ok=0; slow=0; paths=""
  for i in 1 2 3 4 5; do
    t=$(date +%s)
    run_agent "$cli" json "$P" > "$RESULTS/j_${cli}_$i.txt"
    s=$(( $(date +%s) - t )); [ $s -gt 60 ] && slow=$((slow+1))
    p=$(python3 "$P0_DIR/tests/json_check.py" "$RESULTS/j_${cli}_$i.txt") && ok=$((ok+1))
    paths="$p"; echo "$cli #$i: ${s}s $p"
  done
  if [ $ok -eq 5 ] && [ $slow -eq 0 ]; then record "$id" PASS "5/5 JSON, answer at $paths"
  else record "$id" FAIL "$ok/5 JSON, $slow calls over 60 s"; fi
done
