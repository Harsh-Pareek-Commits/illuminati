#!/bin/bash
# Run inside Debian (phase0/enter-debian.sh). Installs Node.js 22, Python, the three CLIs.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
require_debian
export DEBIAN_FRONTEND=noninteractive

apt update && apt upgrade -y
apt install -y curl ca-certificates git python3 python3-venv build-essential jq procps
if ! node -v 2>/dev/null | grep -q '^v22'; then
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
  apt install -y nodejs
fi

npm install -g @anthropic-ai/claude-code @openai/codex
if ! npm install -g @google/gemini-cli; then
  echo "Gemini install failed; retrying with --ignore-scripts"
  npm install -g @google/gemini-cli --ignore-scripts
  record SETUP-D INFO "Gemini CLI needed --ignore-scripts"
fi

# Auto-update off (section 6 of the checklist)
grep -q DISABLE_AUTOUPDATER ~/.bashrc || echo 'export DISABLE_AUTOUPDATER=1' >> ~/.bashrc
mkdir -p ~/.codex ~/.gemini
grep -q check_for_update_on_startup ~/.codex/config.toml 2>/dev/null \
  || echo 'check_for_update_on_startup = false' >> ~/.codex/config.toml
[ -f ~/.gemini/settings.json ] || echo '{}' > ~/.gemini/settings.json
tmp=$(mktemp) && jq '.general.disableAutoUpdate = true' ~/.gemini/settings.json > "$tmp" && mv "$tmp" ~/.gemini/settings.json

mkdir -p /root/p0work
record SETUP-D INFO "Debian packages, Node $(node -v), CLIs installed; auto-update settings applied"

[ "${1:-}" = "--quiet" ] && exit 0
cat <<'EOF'

Now sign in to each CLI with your SUBSCRIPTION account (never an API key):
  claude                       -> sign in with Claude Pro, then /exit
  codex login --device-auth    -> sign in with ChatGPT
  gemini                       -> choose "Login with Google", then /quit
Then run the tests in order: phase0/run_all_debian.sh
EOF
