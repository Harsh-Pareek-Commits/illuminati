# Architecture

The full, frozen architecture lives in the Claude Doc **"Illuminati: plan, requirements and debate cycle"** (main tab), with the **Phase 0 checklist** in its second tab:
https://claude.ai/artifact/GGrMy6rdj6ByaiPW8aZ6ri

Status: **approved and frozen, 19 Dec 2026.**

## Summary

- **One phone.** Android app (UI only) + Python backend on 127.0.0.1 inside Termux/Debian proot + agent CLIs signed in with subscriptions.
- **Cycle.** Brief → Clarify (only if needed) → Lock requirements → Draft → Review + verify → Merge issues → Check state → Revise, looping until a finished state.
- **Issues.** Persistent IDs. The Architect can accept, modify, reject or defer, but never close; only the raising critic's verification or your ruling closes an issue. A closed issue reopens if its section changes.
- **Coverage.** Every locked requirement maps to a section; a critic must confirm it; a change to that section clears the confirmation.
- **Run states.** Paused (NEEDS_DECISION, PAUSED_AUTH, PAUSED_QUOTA, PAUSED_BATTERY, PAUSED_MANUAL) and Finished (CONVERGED, ROUND_LIMIT_REACHED, PARTIAL_REVIEW, FAILED, CANCELLED).
- **Modes and call budgets.** Software design: Quick 6, Standard 12, Deep 18. Other task types: 5 / 10 / 16. Ceilings, not targets.
- **Projects** isolate everything; a **model registry** makes every model pluggable; **task types** cover software design, decisions, plans, writing and questions.

When the doc and this summary differ, the doc wins.
