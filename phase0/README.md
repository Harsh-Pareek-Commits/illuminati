> **Superseded (19 Dec 2026).** Illuminati now carries its own runtime instead of using Termux. These scripts stay for reference; their checks move into the app's runtime spike.

# Phase 0: feasibility on the Galaxy S25 Ultra

Goal: prove, with measured results, that the three CLIs run on the phone on subscriptions only, safely, reliably and without hurting the phone. The full checklist with pass criteria is in the architecture doc's **Phase 0 checklist** tab; these scripts automate most of it.

Every script appends to `phase0/results/results.md` (kept on the phone, never committed, because raw outputs can contain account details).

## 0. Phone settings (by hand)

1. Install F-Droid, then **Termux** and **Termux:API** from F-Droid.
2. Termux and Termux:API: Settings → Apps → Battery → **Unrestricted**.
3. Settings → Battery → Background usage limits → **Never sleeping apps** → add both.
4. Developer options → **Disable child process restrictions** → On.

## 1. Get the repo into Termux

```bash
pkg install -y git gh
gh auth login                       # GitHub account Harsh-Pareek-Commits
gh repo clone Harsh-Pareek-Commits/illuminati ~/illuminati
cd ~/illuminati
```

## 2. One-command setup

From the Termux prompt (`~ $`), not inside Debian:

```bash
bash ~/illuminati/phase0/setup.sh
```

It installs everything, checks Termux:API, and stops only for the three sign-ins. Safe to rerun. The table below is the manual route and the rest of the tests.

## 3. Run, in order (manual route and remaining tests)

| Step | Where | Command | Tests |
| --- | --- | --- | --- |
| 1 | Termux | `bash phase0/00_termux_setup.sh` | setup |
| 2 | Termux | `bash phase0/enter-debian.sh` | opens Debian at `/root/illuminati` |
| 3 | Debian | `bash phase0/01_debian_setup.sh`, then sign in to the three CLIs | setup |
| 4 | Debian | `bash phase0/tests/v_versions.sh` | V-1 (baseline) |
| 5 | Debian | `bash phase0/tests/a_auth.sh` | A-1..A-4, A-5 by hand |
| 6 | Debian | `bash phase0/tests/j_json.sh` | J-1..J-3 (15 calls) |
| 7 | Debian | `bash phase0/tests/s_security.sh` | S per CLI (12 calls each) |
| 8 | Debian | `bash phase0/tests/t_debian.sh` | T-2, T-5; T-7 by hand |
| 9 | Termux | `bash phase0/tests/t_termux.sh` | T-1, T-3, T-4 |
| 10 | Phone | Install the test APK, tap **Start backend**, then **Check health** | T-6 |
| 11 | Both | `p_perf.sh before` (Termux) → `d_loop.sh <label>` (Debian) → `p_perf.sh after` (Termux) | D-1..D-7, P-1..P-5 |
| 12 | Termux | exit Debian, wait 5 min, `bash phase0/tests/p_perf.sh idle` | P-6 |
| 13 | Debian | after 24 h: `bash phase0/tests/v_versions.sh` | U-1..U-3 |

If a command in `agents.conf` is rejected by a CLI, check `<cli> --help`, fix `agents.conf`, and note the change in the results.

## Test APK (T-6)

Every push to `main` builds the APK in GitHub Actions and attaches it to the **latest-build** release. On the phone: GitHub → this repo → Releases → latest-build → download `illuminati-p0-launcher.apk`, install it, then in Settings → Apps → Illuminati P0 → Permissions → Additional permissions, allow **Run commands in Termux environment**.

## Gates

| Gate | Needs | Unlocks |
| --- | --- | --- |
| G1 Setup | V-1, U-1..U-3, T-1, T-5 | everything else |
| G2 Subscription only | A-1..A-5 for each CLI used | any real model call after Phase 0 |
| G3 Security | S passes for one Architect CLI and at least one critic CLI | Phase 1, with those CLIs only |
| G4 Structured output | J passes for the same CLIs | Phase 1 |
| G5 Termux integration | T-2 (or a recorded helper), T-3, T-4, T-6, T-7 | Phases 3 and 4 |
| G6 Survival and performance | D recorded; P-1..P-6 met or thresholds adjusted | Phase 4 |

When every gate passes, copy the versions into `docs/VERSIONS.md` as the known-good baseline.
