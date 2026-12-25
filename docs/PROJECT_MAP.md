# Project map

One line per file that matters. Read this before opening any code; open a file only when this map and `docs/STATE.md` don't answer the question.

## Top level

| Path | What |
| --- | --- |
| `AGENTS.md` | Rules for every agent and contributor (read order, scope, security, PRs) |
| `CLAUDE.md` | Points to AGENTS.md |
| `README.md` | What Illuminati is, layout, how to run tests |
| `VERSION` | App version (semver); CI adds the build number |
| `CHANGELOG.md` | One entry per version |
| `.github/workflows/build.yml` | CI, on `android/**` changes: builds the spike APK; publishes it to the `apk` branch and the `latest-build` release |
| `.github/workflows/backend.yml` | CI, on `backend/**` changes: backend tests |

## docs/

| Path | What |
| --- | --- |
| `docs/PROJECT_MAP.md` | This file |
| `docs/STATE.md` | Current phase, done, next, open problems. **Read second.** |
| `docs/DECISIONS.md` | Dated decisions with one-line reasons |
| `docs/ARCHITECTURE.md` | Summary of the frozen architecture + link to the full Claude Doc |
| `docs/VERSIONS.md` | Known-good CLI/runtime versions, upgrade and rollback |

## android/spike/ (runtime spike APK)

| Path | What |
| --- | --- |
| `fetch-runtime.sh` | CI only: pulls proot, loader, libtalloc, libandroid-shmem (Termux repo, arm64) into `jniLibs`, patches lib names, fails if any library need is unmet; exports `debian:bookworm-slim` arm64 into `assets` |
| `app/build.gradle` | targetSdk 28 (needed to run binaries from app storage), arm64 only, fixed debug key, commons-compress; packs `backend/illuminati/presets/models.json` as an asset |
| `app/src/main/AndroidManifest.xml` | INTERNET, WAKE_LOCK, battery-exemption permission; `extractNativeLibs=true` |
| `.../spike/Runtime.java` | Embedded runtime: unpack base (`extract`), DNS/apt/fake-/proc config, `run(cmd)` / `start(cmd)` via proot, `refresh()` copies the sign-in helper and shell profile on each launch |
| `app/src/main/assets/login_helper.py` | Generic sign-in helper (in runtime, stdlib): runs any registry entry's login in a hidden pty, JSON lines over stdin/stdout (no port), saves tokens 0600, hides secrets. No model-specific code |
| `.../spike/Models.java` | Model registry = built-in asset merged with your `models.user.json` (add/edit/remove/hide, council on/off, `check` validation, `words` argv split); quotes argv into shell commands |
| `.../spike/MainActivity.java` | Spike UI (dark cards). `buildPlan()` makes setup steps (base + one pinned install per model) and checks from the registry; sign-in rows per model; diagnostics; log. Names no model |
| `app/src/main/res/` | Launcher icon (eye in triangle, adaptive), colours, `values/styles.xml` (black window, dialog style), `drawable/dialog_bg.xml` |
| `spike-debug.keystore` | Debug signing key (spike only, password `android`) |

## backend/ (Python, tested with mocks only)

| Path | What |
| --- | --- |
| `illuminati/states.py` | `RunState`: 5 Paused, 5 Finished; `writes_final_pack` |
| `illuminati/budget.py` | Modes, call budgets (6/12/18 software, 5/10/16 other), retry and token caps |
| `illuminati/models.py` | Pydantic `ReviewResponse` (strict, no extra fields) |
| `illuminati/validator.py` | `extract_single_json` (exactly one object), `check_state` (run/round/agent/version/IDs), `parse_review` |
| `illuminati/agents/base.py` | `AgentAdapter` protocol, `AgentResult`, `ErrorKind` (auth/quota/network/timeout/other) |
| `illuminati/agents/mock.py` | `MockAdapter`: replays recorded responses and errors |
| `illuminati/agents/cli.py` | `CliAdapter`: runs any registry entry's CLI; effort args; classifies errors from the entry's own patterns |
| `illuminati/registry.py` | Plug-and-play models: `ModelEntry`, `Capabilities` (from test results, `None` = untested), `Registry` (add/remove/enable/disable, `record_test`), `RoleSettings` (task type < project < council), `check_roles` |
| `illuminati/presets/models.json` | **The model registry, shared by backend and app.** Pinned versions, install, login (command, check, env, prepare, quit, token pattern/file/env), error patterns. Add a model here; no code change |
| `tests/` | 37 tests, zero model calls (mocks and a fake runner); `fixtures/` holds recorded responses |

## phase0/ (superseded Termux route, reference only)

Scripts for the old Termux-based Phase 0. Not used by the app. Their checks move into the spike.

- `android/spike/app/src/main/assets/safety_tests.py` — Phase 0 safety tests run on the phone; writes `~/.illuminati/capabilities.json` (fail closed). Copied to `/opt/illuminati/` by `Runtime.refresh()`.
- `backend/illuminati/engine.py` — debate engine (stdlib only). Request JSON on stdin, events (roles/thinking/message/note/done) as JSON lines. Token use: `code_for()` decides which repo material each prompt gets, `answer_diff()` sends critics only changed lines, `history_text()` drops the duplicate earlier answer. Copied into the APK by gradle task `copyCouncil` (with budget.py, states.py) and to `/opt/illuminati/illuminati/` by `Runtime.refresh()`.
- `android/.../HomeActivity.java` — launcher: projects, project (instructions, chats), chat (turns: user, folded debate, final card; mode chips; Stop).
- `android/.../Store.java` — projects/chats/messages/settings in `filesDir/store.json` (atomic writes).
- `android/.../Council.java` — app-wide runner; one engine process per chat; saves events as messages.
- `android/.../MainActivity.java` — now "Settings": setup, sign-in, safety tests, diagnostics.
- `android/.../Theme.java` — two palettes (Black default, Warm) chosen in Settings → Appearance (`theme` setting), fonts (assets/fonts: Inter, Source Serif 4), avatars, `icon()`; used by every screen.
- `android/.../Logo.java` — the woven triangle-and-eye mark drawn in code (same geometry and crossing trims as `res/drawable/ic_launcher_foreground.xml`), bare or on its tile.
- HomeActivity also holds the side menu (`openDrawer`: Projects and Chats by last use, each its own ScrollView), the brief (`briefCard`) and usage rows (`usageSection`, `limitRow`, `resetLine`, `tightestLimit`).
- `res/drawable/ic_launcher_{foreground,background,monochrome}.xml` — adaptive launcher icon layers (gold gradients via `aapt:attr`).
- `android/.../Icons.java` — line icons drawn in code on a 24-unit grid (back, settings, send, stop, sync, code, branch, copy, share…).
- `android/.../Md.java` — Markwon setup (theme, tables, serif bold/italic). `Theme.FontSpan` is shared.
- `backend/illuminati/repo.py` — repo mode: docs/tree/file bundle for prompts, edit-block parse + safe all-or-nothing apply, branch + diff, CLI (clone/sync/push/pr) used by the app. `sync` = fetch + fast-forward that never moves local work (tests: `tests/test_repo_sync.py`).
- `android/.../Council.java` also syncs repos: `syncRepo` (HomeActivity's 2-minute ticker while open), `syncNow` (one per repo at a time), `pullFirst` before every code chat.
- `backend/illuminati/usage.py` — plan + limits per model from its own tool, tidied (`tidy_limits`: same names/order, `parse_reset` turns reset text into a time); JSON line per model; parsers tested in `tests/test_usage.py`.
- Plug-and-play models: Settings → Council models (`MainActivity.buildModelsCard`, `editModel`); `Runtime.writeRegistry` writes the merged registry to `/opt/illuminati/models.json`; `engine.usable`/`fingerprint` (fail closed; same fingerprint in `safety_tests.py`); tests in `backend/tests/test_model_plugins.py`.
- `backend/illuminati/freeapi.py` — free-key models: text-only client for OpenAI-compatible APIs (`ask`, prompt on stdin) and key sign-in (`key`: getpass, checked with GET /models, saved 0600 in `~/.config/illuminati/keys/`); saves limit headers + call times to `~/.illuminati/freeapi/` for `usage.py` (`free_limits`, `read_free`). Copied by gradle `copyCouncil` and `Runtime.refresh`. Engine `keep_code_private` keeps `shares_prompts` models out of code chats unless `code_ok`. Settings: `addFreeKeyModel`, `setCodeAccess`, `Models.freeKeyEntry`. Tests: `tests/test_freeapi.py`.
- Sign-in panel (MainActivity `startSignIn`, `scrollToSignPanel`, `signNote`): one sign-in at a time, a new one replaces the open one; registry `sign_in_note` shown above the steps. `login_helper.plain()` turns cursor moves into spaces.
- Council roles: MainActivity `buildRolesCard`, `editRole`, `editRules` (ROLE_IDEAS, RULE_IDEAS); Council.ask adds `critics`/`roles`/`rules` to the request; engine `with_rules`, `role_prompt` (tests: `tests/test_roles.py`). Usage dropdown: HomeActivity `openUsage`, `limitLine`, `linesBox`.
- `android/.../Rich.java` — splits an answer into Markdown text (tables stay tables), choice cards (```choices JSON block only) and screens (```screen HTML); `toMarkdown` for previews. `android/.../Images.java` — card pictures: https only, no redirects, 3 MB/8 s caps, hidden unless loaded. Chat memory: engine `gist`, `memory_text` (tests `tests/test_memory.py`); Council `earlier`, `projectMemory`, `gistOf`.
- `android/.../Attachments.java` — chat attachments: pictures (≤1600 px JPEG), video → 6 stills, PDF → first 5 pages as pictures, text/code ≤200 KB; refuses the rest. HomeActivity `pickFiles`, `onActivityResult`, `paintPending`, `attachmentChip`, `sentFiles`. Engine `safe_attachment`, `with_attachments`, `picture_note`, `argv_and_input(images)`; freeapi `image_part`. Tests: `tests/test_attachments.py`. `Models.fingerprint`/`pyJson` = engine.fingerprint in Java; `Council.tested` uses it.
- `backend/illuminati/connectors.py` — connectors: MCP client (initialize, tools/list, tools/call; JSON or SSE answers), `mode_of` (auto only for read-only tools unless you choose), `catalog_text`, `parse_tool_request`, CLI `list <id>`. Tests `tests/test_connectors.py`. App: `android/.../Connectors.java` (settings + token files), MainActivity `buildConnectorsCard`/`addConnector`/`toolModes`, HomeActivity `approvalCard`, `pictureView`.
- `backend/illuminati/pictures.py` — pictures made by a model's own image tool: `new_files`, `from_output`, `keep` (magic-byte check), `roots_for`, `cleanup`. Engine `generate_picture` (user's photo as base, copies of it ignored), `run_pictures`, `wants_picture`, `picture_status`, `p_pictures`, `parse_image_requests`; safety test `picture_test`. Council `withEarlierPictures` sends the chat's latest photo. Tests `tests/test_pictures.py`. App: HomeActivity `madePicture`, `saveFileToPictures`.
- Voice input: HomeActivity `toggleSpeech`, `startSpeech`, `putSpeech`, `stopSpeech`, `speechByDialog` (Android SpeechRecognizer; RECORD_AUDIO asked on first tap); Icons `MIC`.
- Screens: engine `picture_kind`, `p_screens`, `parse_screens`, `without_screens`, `trim_screens`, `likely_makers`; app `android/.../Screens.java` (page prep: no scripts/frames, viewport width) and HomeActivity `screenView`, `fitScreen`, `saveScreen`; `Rich.SCREEN` segments. Tests: `tests/test_pictures.py` (v0.22.0 block).
