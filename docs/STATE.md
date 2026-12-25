# Current state

Updated in the same commit as any change that moves the project. Keep it under one screen.

**Phase:** 0, runtime spike (self-contained APK).
**Last update:** 2026-12-25, v0.22.1: screen requests in code chats: scout told the app renders, no scout bubble (note instead), screens reuse the app's own HTML/CSS, ```html pages accepted. v0.22.0: screens/UIs/charts built as HTML and shown as pictures (WebView, scripts and network off); no SVG fallback, makers with `image_tool` try before the picture test; plain readable replies, tables kept as tables, cards only for a pick. v0.21.0: microphone in the chat box (phone speech service); asking for pictures goes straight to models that make them, with the chat's latest photo. v0.20.0: pictures from each model's own plan (probed in safety tests). v0.19.0: SVG pictures, MCP connectors run by the app. v0.18.0: attachments (pictures, video stills, PDF pages, text files); app now checks safety fingerprints itself. v0.17.0: chat opens at the bottom + jump arrow, chat memory index, choice cards. v0.16.0: Council roles (architect, critics, per-model role, rules) and folded Usage. v0.15.1: sign-in switching, notes per model (`sign_in_note`), log spaces. v0.15.0: free-key models (Gemini API, OpenRouter, Groq) via `freeapi.py`, kept out of code chats by default. v0.14.1: usage as rows with bars and local reset times. v0.14.0: add/edit/remove any model in Settings (safety-tested per entry). v0.13.0: Harsh's woven logo, side menu (projects/chats by last use), Home brief + New chat + usage rings.

## Done

- **Gate passed (runtime): build #9 on the S25 Ultra, all 6 checks green.** Setup times: packages 45 s, Node 24 s, Claude Code 21 s, Codex 17 s, Gemini 26 s (base was already unpacked). Versions in `docs/VERSIONS.md`.

- Build #8 on phone: base unpacked; proot failed to start (`CANNOT LINK EXECUTABLE`): proot also needs `libandroid-shmem.so`, now shipped; CI now fails if any shipped library need is missing.

- Architecture approved and frozen; revised the same day to a self-contained runtime (no Termux).
- Backend skeleton: states, budgets, strict models, validator, mock adapter; 23 tests pass.
- Plug-and-play models: registry + generic CLI adapter + role settings (task type < project < council); 37 tests pass. Any CLI model can be added as data; enabling needs passed security and JSON tests; API-key models are refused.
- Spike APK builds in CI and is published to the `apk` branch and the `latest-build` release.
- Fixed: AAPT unpacks `.gz` assets, so the base ships as `debian-rootfs.tar` (Runtime reads either form).

## Next

1. Test in-app sign-in on the phone for Claude (`claude setup-token`, paste code), Codex (`codex login`, browser returns to the app), Gemini (NO_BROWSER flow, paste code). Helper tested here against fake CLIs only.
2. Phase 0 tests inside the app: subscription-only auth, JSON output, security (fail closed), survival, performance, token benchmarks; results feed `Registry.record_test`.
3. Record storage used and a clean first-run time (base unpack included).

## UI direction (Phase 4)

Claude-style layout: projects list → project page (councils, instructions, files) → council as a chat thread with one bubble colour per agent and a composer. Illuminati's own look. **Settings → Models** holds every model change: add, remove, enable/disable, test sign-in, default roles per task type.

## Sign-in on phone (builds #11-12)

- Codex: device-code route blocked by a ChatGPT security setting; switched to browser sign-in.
- Codex ✓ and Gemini ✓ signed in.
- Claude: build #12 failed with `claude` not found; it worked at version check, so it likely moved (e.g. to ~/.local/bin). Fix: search ~/.local/bin, pinned reinstall on setup, clear message.
- App is now registry-driven: models, installs, checks and sign-in all from `models.json`.
- Build #13: Claude still "isn't installed" after setup. Root cause unknown (npm `claude` is a launcher; postinstall copies the native binary). Build #14: helper finds programs with the shell's own lookup (same as checks) and auto-prints diagnostics on a miss; setup proves each install runs; per-model Repair (reinstall + version + location).
- Build #14 on phone: npm reinstalled Claude ("changed 2 packages") yet `claude: command not found`, so its command link went to a different npm prefix. Build #15 pins `NPM_CONFIG_PREFIX=/usr` in the shell profile; Repair prints npm prefix and ~/.npmrc.
- Build #15 still failed. Root cause: Claude's npm postinstall **hard-links** its ~333 MB native binary; under proot `--link2symlink` the link is faked and broke on reinstall (dangling → "command not found"). v0.3.0 installs the native arm64 binary straight from the pinned `@anthropic-ai/claude-code-linux-arm64` package to `/usr/local/bin/claude` as a real file (tested here: 6 s, valid aarch64 ELF).
- v0.3.0 on phone: **6/6 checks incl. Claude 2.1.353** ✓. Claude sign-in stuck at "Finishing sign-in…" after pasting the code; cause unknown. v0.3.1 adds stall detection and a full redacted log to diagnose it; pasted input no longer echoed.

## Open problems

- Phantom process limit with the Developer option off: unknown until tested.
- Real CLI flags (`--tools ""`, JSON modes, auto-update settings) unconfirmed.

## Phone

Galaxy S25 Ultra, 12 GB RAM. Termux and Termux:API removed; child-process toggle back to default.

- v0.4.0: in-app safety tests (`assets/safety_tests.py`, tests in `backend/tests/test_safety_tests.py`). Results on the phone not yet recorded. Next after results: debate engine, then the Claude-style UI.
- Phone run of v0.4.0: Codex passed all (enabled). Claude 0/5 JSON (`--tools ''` swallowed the prompt; fixed 0.4.1). Gemini 0/5: account needs GOOGLE_CLOUD_PROJECT (personal AI Pro account, or set a project ID; 0.4.1 adds both paths).
- v0.4.1 on phone: **Claude ✓ and Codex ✓ passed, enabled.** Gemini: IneligibleTierError (reason was truncated; hint about GOOGLE_CLOUD_PROJECT is appended by gemini-cli `setup.js`). v0.4.2 surfaces the reason and any link.
- `backend/illuminati/engine.py` (stdlib debate engine) drafted, not committed until tested.
- v0.4.2 on phone: Gemini's link went to antigravity.google. Cause: Gemini CLI's Google sign-in ended 2026-06-18 for personal/free/AI Pro tiers. v0.5.0 replaces it with Antigravity CLI (`agy`). Unverified on phone: keyring under proot, `agy login --no-browser` flow, headless tool refusals (safety tests decide), self-update (no documented off switch).
- **Phase 0 done on phone (v0.5.3):** Claude 2.1.353, Codex 0.179.0, Antigravity 1.6.1 all passed (A, J 5/5, S-1..S-4 3/3). 
- v0.6.0: HomeActivity (projects -> chats -> chat), Store (filesDir/store.json), Council (runs `python3 -m illuminati.engine` in the runtime). Not yet tested on phone. Known gaps: no foreground service (Android may stop a long debate in the background), plain-text Markdown subset, no repo mode, no token stats.
- v0.9.0: repo mode (`backend/illuminati/repo.py`, engine `run_repo`), GitHub CLI as registry `kind: tool`, usage events. Not yet tested on phone: gh sign-in flow, clone of NIFTY Desk, real model edit quality, whether each CLI reports usage/limits.
- v0.9.1: usage readers and gh sign-in fix. Unverified on phone: Claude /usage screen scrape (layout may differ), `agy usage --json` schema (falls back to its text rows), Codex app-server on 0.179.
- Antigravity terms: headless `agy -p` called as a tool from another harness is allowed; using its credentials directly or as a raw model proxy for an external agent loop is not. Illuminati only runs the unmodified CLI.
- v0.10.0: repo read-only by default (engine `read_only_context`, prompts carry `code`), change runs only after per-request confirmation (`allow_changes`).
- v0.11.0: redesigned UI (Black default, Warm option), auto-sync replaces Pull latest. Not yet seen on the phone: the new screens (no emulator here; compiled against android-all only), sync timing and battery with a real repo.
- v0.11.1: token trim (see CHANGELOG). Measured with recorded runs only (`tests/test_engine.py` token tests); real per-call counts show in each model's usage. Not yet checked on the phone: Codex accepting `-c model_reasoning_effort="low"` before `exec` (if it errors, that review is left out and the run says so).
- v0.12.0: new logo + adaptive icon, new home (ideas, Continue, project grid, council cards). Icon preview rendered from the same geometry; the screens are still unseen on the phone.
- v0.13.0: woven logo from Harsh's reference, side menu, Home brief/New chat/usage rings. Unseen on the phone.
- v0.14.0: plug-and-play models (user registry merged over built-in, fingerprinted safety results, council switch). Not yet tried on the phone with a real new CLI.
- v0.15.0: free-key models. Free tiers checked 2026-12-20: Claude free has no Claude Code access (no free route); Codex CLI officially listed for Plus and up only (Free = desktop app); Antigravity takes free Google accounts; Gemini API, OpenRouter (`openrouter/free`, 50/day) and Groq (gpt-oss-120b ~100/day) give free keys. Unverified on the phone: key sign-in through the helper, safety tests against each provider, real limit headers.
- v0.15.1 from Harsh's screen recording (stills only): an open Claude sign-in blocked the Groq one (Cancel was off screen), and his free Claude account stopped at "Choose a plan". Now a new sign-in replaces the open one, the panel scrolls into view, and `sign_in_note` explains plan needs.
- v0.16.0: Settings → Council roles writes settings `architect`, `critics` (comma ids), `roles` (JSON id→text), `councilRules`; Council.ask sends them; engine `with_rules` (rules first in instructions) and `role_prompt` (role line in front of that model's prompts only). Usage cards fold to one `limitLine`; tap opens all rows. Unseen on the phone.
- v0.17.0: engine `gist`/`memory_text`/`CHOICES`; done event carries `gist` (stored on the final message); Council `earlier()` (turns older than the last 13 messages) and `projectMemory()` (8 other chats). App `Rich` (choices block / Markdown table -> cards), `Images` (https-only card pictures), HomeActivity `richText`, `cardStrip`, `scrollToLatest`, jump arrow. Unseen on the phone.
- v0.18.0: `Attachments.java` prepares files into `~/.illuminati/attachments/<chat>/`; engine `with_attachments` (text into the task, 120k cap; pictures only from that folder), `picture_note`, registry `image_args` (codex `--image`, gemini-free via freeapi `--image`). `image_args` joins the fingerprint only when present, so Codex and Gemini API need re-tests. Java `Models.fingerprint` reproduces Python json.dumps (checked against all presets). Claude: no pictures (print mode with tools off has no image input we tested). Unseen on the phone.
- v0.19.0: `backend/illuminati/connectors.py` (MCP Streamable HTTP client, stdlib; config `~/.illuminati/connectors.json`, tokens `~/.config/illuminati/connectors/<id>`); engine `tool_loop` (```tool block, ≤4 calls, auto/ask/off), `NeedsApproval` → done state NEEDS_DECISION with `approval`, `approved_calls` run first, `tool_data` for critics, free-key critics sit out. App: `Connectors.java`, Settings `buildConnectorsCard`, chat `approvalCard`; `Rich` PICTURE segments rendered by AndroidSVG 1.4 (`pictureView`, `savePicture`). No browser-OAuth connectors yet. Unseen on the phone.
- v0.20.0: `backend/illuminati/pictures.py` collects pictures a CLI made (new files in its work folder or home folders during the call, or base64 in its JSON output; real PNG/JPEG/WebP only) into `~/.illuminati/attachments/generated/`. Safety tests add picture probe P → caps `makes_images` (information only). Engine `makers`, `picture_how`, ```image block, `run_pictures` (every maker makes one), `generate_picture`. App shows `kind: picture` messages (`madePicture`, Save). Unverified on the phone: whether Codex exec (read-only sandbox) or agy -p produce pictures at all.
- v0.22.0: engine `picture_kind` (screen / photo / None; screens also in read-only code chats), `p_screens`, `parse_screens`, `without_screens` (screens' HTML kept out of every other prompt), `likely_makers` (registry `image_tool`), no SVG instruction; `CHOICES` now asks for plain Markdown. App: `Screens.java` (strips scripts/frames, sets viewport), HomeActivity `screenView`/`fitScreen`/`saveScreen`; Rich no longer turns tables into cards. Compiled here against android-all 34; unseen on the phone (WebView sizing and Save to be checked).
- v0.22.1: Harsh's "Create the ui images" (code chat, 0.22.0) showed the scout planning a jsdom/headless screenshot pipeline. Now `p_scout` gets a screens hint, `read_only_context` posts a note instead of the scout bubble for screens, `p_screens` asks to reuse the app's real markup, `as_screens` takes ```html pages. Unseen on the phone.
