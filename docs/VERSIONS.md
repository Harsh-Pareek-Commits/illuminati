# Version baseline

Filled in from Phase 0 results (`phase0/results/versions.txt`). Only versions that pass every Phase 0 test go in the known-good column.

| Component | Tested version | Known-good | Notes |
| --- | --- | --- | --- |
| Termux | | | |
| Debian (proot-distro) | | | |
| Node.js | | | |
| Python | | | |
| Claude Code | | | |
| Codex CLI | | | |
| Gemini CLI | | | |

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
