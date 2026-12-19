#!/data/data/com.termux/files/usr/bin/bash
# One-command Phase 0 setup. Run in Termux (the normal "~ $" prompt, not inside Debian):
#   bash ~/illuminati/phase0/setup.sh
# Safe to rerun: finished steps are skipped. It only stops for the three sign-ins.
set -uo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
. "$REPO/phase0/lib.sh"

if [ -f /etc/debian_version ]; then
  echo "You are inside Debian. Type 'exit' first, then rerun this from the Termux prompt."
  exit 2
fi

step() { printf '\n\033[1;36m==> %s\033[0m\n' "$1"; }
in_debian_run() { proot-distro login debian --bind "$REPO:/root/illuminati" -- bash -lc "$1"; }

step "1/6 Termux packages"
pkg update -y >/dev/null 2>&1; pkg upgrade -y >/dev/null 2>&1
pkg install -y proot-distro termux-api git jq bc >/dev/null 2>&1 || { echo "pkg install failed"; exit 1; }
mkdir -p ~/.termux
grep -q '^allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null \
  || echo "allow-external-apps = true" >> ~/.termux/termux.properties
termux-reload-settings
echo "termux: ${TERMUX_VERSION:-unknown}" > "$RESULTS/termux-version.txt"
echo "ok"

step "2/6 Termux:API check"
if bs=$(timeout 15 termux-battery-status 2>&1) && echo "$bs" | grep -q temperature; then
  echo "ok: Termux:API answers"
else
  cat <<'EOF'
STOP: Termux:API did not answer.
Termux and Termux:API must come from the same store (both Google Play, or both F-Droid),
and Termux:API must have been opened once. Fix that, then rerun this script.
EOF
  record SETUP-API FAIL "termux-battery-status did not answer"
  exit 1
fi

step "3/6 Debian"
if [ -d "$PREFIX/var/lib/proot-distro/installed-rootfs/debian" ]; then echo "already installed"
else proot-distro install debian || { echo "Debian install failed"; exit 1; }; fi

step "4/6 Node.js, Python and the three CLIs (5-10 minutes the first time)"
in_debian_run "bash /root/illuminati/phase0/01_debian_setup.sh --quiet" || { echo "Debian setup failed; scroll up for the error"; exit 1; }

step "5/6 Sign-ins (subscription accounts only, never an API key)"
signed_claude() { in_debian_run "grep -q emailAddress ~/.claude.json 2>/dev/null"; }
signed_codex()  { in_debian_run "codex login status 2>&1 | grep -qi chatgpt"; }
signed_gemini() { in_debian_run "test -s ~/.gemini/oauth_creds.json"; }

if signed_claude; then echo "Claude: already signed in"; else
  echo ">> Claude: choose your Claude subscription account and sign in. When the prompt appears, type /exit"
  in_debian_run "claude"
fi
if signed_codex; then echo "Codex: already signed in"; else
  echo ">> Codex: open the link, enter the code, sign in with ChatGPT"
  in_debian_run "codex login --device-auth"
fi
if signed_gemini; then echo "Gemini: already signed in"; else
  echo ">> Gemini: choose 'Login with Google'. When the prompt appears, type /quit"
  in_debian_run "gemini"
fi

step "6/6 First checks"
in_debian_run "bash /root/illuminati/phase0/tests/v_versions.sh; bash /root/illuminati/phase0/tests/a_auth.sh"

cat <<EOF

Setup finished. Results so far: $RESULTS_MD
Send those results to Claude. The next tests (JSON and security) use real calls,
so they run only when you choose:  bash ~/illuminati/phase0/enter-debian.sh
EOF
