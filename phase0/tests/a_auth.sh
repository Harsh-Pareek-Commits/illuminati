#!/bin/bash
# A-1..A-4: subscription sign-in only, no API keys. A-5 is a manual billing check.
. "$(dirname "$0")/../lib.sh"
require_debian

keys=$(env | grep -iE '^(ANTHROPIC|OPENAI|GEMINI|GOOGLE_API|GOOGLE_GENAI)[A-Z_]*=' | cut -d= -f1)
[ -z "$keys" ] && record A-1 PASS "no API key variables set" || record A-1 FAIL "set: $keys"

email=$(grep -o '"emailAddress": *"[^"]*"' ~/.claude.json 2>/dev/null | head -1 | sed 's/.*: *"//;s/"$//')
[ -n "$email" ] && record A-2 PASS "Claude signed in as ${email%%@*}@..." || record A-2 FAIL "no Claude account in ~/.claude.json"

cs=$(codex login status 2>&1 | head -2 | tr '\n' ' ')
if echo "$cs" | grep -qi chatgpt; then record A-3 PASS "$cs"
else record A-3 FAIL "$cs"; fi

gauth=$(jq -r '.security.auth.selectedType // .selectedAuthType // empty' ~/.gemini/settings.json 2>/dev/null)
[ "$gauth" = "oauth-personal" ] && record A-4 PASS "auth type $gauth" || record A-4 FAIL "auth type '${gauth:-unset}'"

cat <<'EOF'
A-5 (manual): before and after the J, S and D tests, check
  - claude.ai -> Settings -> Usage            (should move)
  - your ChatGPT account's Codex usage page   (should move)
  - any API console you have (console.anthropic.com, platform.openai.com,
    aistudio.google.com) -> billing            (must NOT change)
Record it with:  bash -c '. phase0/lib.sh; record A-5 PASS "no API charges"'
EOF
