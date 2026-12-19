# Illuminati

A phone-only Android app where several AI agents (by default Claude, Codex and Gemini) work as a council: one proposes, the others critique, and the debate converges on a reviewed result. It works for software design, decisions, plans, writing and everyday questions.

Everything runs on one Galaxy S25 Ultra: the Android app, a Python backend inside Termux + Debian (proot), and the agent CLIs signed in with existing subscriptions. **No API keys, no servers, no paid services.**

**Architecture status:** approved and frozen (19 Dec 2026). See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Repository layout

| Path | What |
| --- | --- |
| `phase0/` | Feasibility kit for the phone: setup scripts, tests, results sheet |
| `backend/` | Python backend (orchestrator, adapters, validator); tested with mock agents only |
| `android/` | Android app (Kotlin + Compose), starts in Phase 4 |
| `docs/` | Architecture pointer, version baseline |
| `AGENTS.md` | Rules every coding agent and contributor follows |

## Current phase

**Phase 0: feasibility on the phone.** Start with [phase0/README.md](phase0/README.md).

## Running the backend tests (no model calls)

```bash
cd backend
python3 -m venv .venv && . .venv/bin/activate
pip install -e ".[dev]"
pytest
```
