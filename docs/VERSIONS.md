# Version baseline

Filled in from Phase 0 results (`phase0/results/versions.txt`). Only versions that pass every Phase 0 test go in the known-good column.

| Component | Tested version | Known-good | Notes |
| --- | --- | --- | --- |
| Termux | not used | | replaced by the in-app runtime |
| Debian (proot-distro) | bookworm-slim (in app) | | runs (build #9); auth/JSON/security not tested yet |
| Node.js | v22.24.0 | | runs (build #9); auth/JSON/security not tested yet |
| Python | 3.11.2 | | runs (build #9); auth/JSON/security not tested yet |
| Claude Code | 2.1.353 | | runs (build #9); auth/JSON/security not tested yet |
| Codex CLI | 0.179.0 | | runs (build #9); auth/JSON/security not tested yet |
| Gemini CLI | 0.74.1 | | runs (build #9); auth/JSON/security not tested yet |

## Upgrade procedure

1. Get approval for the upgrade. One CLI at a time.
2. `npm install -g <package>@<new version>`
3. Rerun `phase0/tests/v_versions.sh`, `a_auth.sh`, `j_json.sh`, `s_security.sh` for that CLI.
4. All pass: update this table. Any fail: roll back.

## Rollback

```bash
npm install -g @anthropic-ai/claude-code@<known-good>
npm install -g @openai/codex@<known-good>
npm install -g @google/gemini-cli@<known-good>
```

- Antigravity CLI: latest from Google's installer (unpinnable); version recorded in `~/.illuminati/capabilities.json` by the safety tests. Gemini CLI 0.74.1: retired (Google sign-in ended 2026-06-18).
