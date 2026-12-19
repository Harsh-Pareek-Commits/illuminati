#!/bin/bash
# V-1 (and U-1..U-3 on later runs): record versions; compare with the first recorded set.
. "$(dirname "$0")/../lib.sh"
require_debian
. ~/.bashrc 2>/dev/null || true

out="$RESULTS/versions.txt"
first="$RESULTS/versions.first.txt"
{
  echo "debian: $(cat /etc/debian_version)"
  echo "node: $(node -v 2>&1)"
  echo "python: $(python3 --version 2>&1)"
  echo "claude: $(claude --version 2>&1 | head -1)"
  echo "codex: $(codex --version 2>&1 | head -1)"
  echo "gemini: $(gemini --version 2>&1 | head -1)"
} > "$out"
cat "$RESULTS/termux-version.txt" "$out" 2>/dev/null

if [ $(grep -c . "$out") -eq 6 ] && [ -f "$RESULTS/termux-version.txt" ]; then
  record V-1 PASS "$(tr '\n' ';' < "$out")"
else
  record V-1 FAIL "missing lines in versions.txt or termux-version.txt"
fi

if [ ! -f "$first" ]; then
  cp "$out" "$first"
  echo "Baseline saved. Rerun this script after 24 hours to check U-1..U-3."
  exit 0
fi

for cli in claude codex gemini; do
  id="U-$( [ $cli = claude ] && echo 1 || ([ $cli = codex ] && echo 2 || echo 3) )"
  a=$(grep "^$cli:" "$first"); b=$(grep "^$cli:" "$out")
  if [ "$a" = "$b" ]; then record "$id" PASS "$cli unchanged: ${b#*: }"
  else record "$id" FAIL "$cli changed: ${a#*: } -> ${b#*: }"; fi
done
