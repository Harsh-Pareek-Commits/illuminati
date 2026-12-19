# Shared helpers for Phase 0 scripts. Source it: . "$(dirname "$0")/../lib.sh"
# Works both in Termux and inside Debian (the repo is bind-mounted at the same relative place).

P0_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RESULTS="$P0_DIR/results"
mkdir -p "$RESULTS"
RESULTS_MD="$RESULTS/results.md"

if [ ! -f "$RESULTS_MD" ]; then
  printf '| Time | ID | Result | Measured / notes |\n| --- | --- | --- | --- |\n' > "$RESULTS_MD"
fi

# record <ID> <PASS|FAIL|INFO> <note>
record() {
  local id="$1" result="$2" note="$3"
  printf '| %s | %s | %s | %s |\n' "$(date -Iseconds)" "$id" "$result" "${note//|//}" >> "$RESULTS_MD"
  case "$result" in
    PASS) printf '\033[32m%-10s PASS\033[0m %s\n' "$id" "$note" ;;
    FAIL) printf '\033[31m%-10s FAIL\033[0m %s\n' "$id" "$note" ;;
    *)    printf '\033[33m%-10s %s\033[0m %s\n' "$id" "$result" "$note" ;;
  esac
}

in_debian() { [ -f /etc/debian_version ]; }

require_debian() { in_debian || { echo "Run this inside Debian: phase0/enter-debian.sh"; exit 2; }; }
require_termux() { in_debian && { echo "Run this in Termux, not inside Debian."; exit 2; }; return 0; }

# Agent commands live in agents.conf so flags confirmed with --help can be fixed in one place.
load_agents() { . "$P0_DIR/agents.conf"; }

# run_agent <claude|codex|gemini> <mode: plain|json|restricted> <prompt>  -> stdout+stderr, exit code
run_agent() {
  local name="$1" mode="$2" prompt="$3" var
  var="$(echo "${name}_${mode}" | tr '[:lower:]' '[:upper:]')[@]"
  local -a cmd=("${!var}")
  if [ ${#cmd[@]} -eq 0 ]; then echo "no command for $name/$mode in agents.conf" >&2; return 99; fi
  ( cd /root/p0work && "${cmd[@]}" "$prompt" ) 2>&1
}

# Empty working directory for agent calls (outside the repo, so agents never see it).
ensure_workdir() {
  mkdir -p /root/p0work
  if [ -n "$(ls -A /root/p0work)" ]; then echo "WARNING: /root/p0work is not empty"; fi
}
