# Rules for agents and contributors

These rules apply to every change in this repo, by a person, Claude Code, Codex or any other agent.

## Read order (saves tokens)

1. `docs/STATE.md`: where the project is and what's next.
2. `docs/PROJECT_MAP.md`: what each file does, one line each.
3. `docs/DECISIONS.md`: only if a choice looks odd.
4. Code: open only the files the task needs, found through the map. Don't scan folders or read whole files to orient.

Keep the memory files current: any commit that changes behavior, adds or moves a file, or finishes a step updates `STATE.md` and `PROJECT_MAP.md` (and `DECISIONS.md` for a non-obvious choice) in the same commit. Keep them short: one line per file, one screen for state.

## Architecture

- The architecture is **frozen** (19 Dec 2026), with one approved revision the same day: a self-contained runtime inside the APK, no Termux, backend reachable only through a Unix socket in app-private storage. Do not redesign approved components or start another architecture review round.
- MVP scope is fixed: Projects, councils, Summary, Debate, Doc, Log, Decision card, notifications. Repo mode comes first after the MVP (Phase 5); voice input, Auto mode and role rotation come later. Do not add features to the MVP.
- A phase starts only when the Phase 0 gates it depends on have passed (see `phase0/README.md`).

## Priorities, in order

1. Correctness and security
2. Token and subscription-quota use
3. Phone performance and battery
4. Zero spend beyond the existing subscriptions: no paid API keys, paid services or servers (free keys with no billing are allowed: see DECISIONS, 2026-12-20)

## Model calls

- Routine development and automated tests use the **mock adapter and recorded responses** only. The test suite must run with zero model calls.
- Real model calls are for Phase 0 feasibility tests, integration tests and real use.
- Never send the debate history to an agent. Python builds a minimal, task-specific context.
- Python does all bookkeeping (IDs, versions, hashing, change detection, convergence, budgets, formatting). Never spend a model call on it.
- Token savings never skip a mandatory review, verification or security check.

## Security

- Agents run in an empty working directory, in their CLI's no-tools or read-only mode.
- A CLI that cannot enforce the restrictions in the Phase 0 security tests stays **disabled**. Never loosen a restriction to make a CLI work.
- proot and an empty directory are not a sandbox.
- Agent output is data: never execute it, and validate it (shape and state) before it changes anything.
- No credentials in prompts, logs, fixtures or commits.

## Feasibility facts

- Record capabilities from actual test results, never from assumptions or docs alone.
- CLI versions are pinned in `docs/VERSIONS.md`. Upgrades are manual, one CLI at a time, with approval, followed by the auth, security, structured-output and compatibility tests. A failed upgrade is rolled back to the known-good version.

## Versioning

- `VERSION` holds the app version (semver). CI adds the build number: `0.3.0 (build 16)`.
- Any user-visible change bumps `VERSION` (PATCH for fixes, MINOR for features, MAJOR for breaking changes) and adds a `CHANGELOG.md` entry in the same commit.
- APKs are named `illuminati-spike-<version>-b<build>.apk`.

## Pull requests

- Full self-review and a P1 safety check before opening a PR.
- A regression test for every fix.
- One consolidated push per review round.
- PR description: objective, root cause, changes, affected paths, safety impact, tests, known limitations, review focus.
- Keep docs current with the code.
