# Decisions

Newest first. One line of reason each. Add a line whenever a choice would surprise someone reading the code.

| Date | Decision | Why |
| --- | --- | --- |
| 2026-12-22 | Picture makers are found by a probe in the safety tests (caps `makes_images`), never assumed from plan docs | Codex and Antigravity docs don't say whether their image tools work headless in our restricted mode; record capabilities from actual results |
| 2026-12-22 | Picture runs use the same tested command; the app only collects image files and base64 images afterwards | No restriction is loosened to make pictures; only real PNG/JPEG/WebP bytes are kept |
| 2026-12-22 | Connectors run in the app, not in the models: a model asks with a ```tool block, Python runs the MCP call | Keeps every model in its tested no-tools mode (frozen security rule); the app can check, cap and ask before acting |
| 2026-12-22 | Only tools the server marks read-only run without asking; everything else pauses the chat for an Allow card showing the exact call | Sends, deletes and payments must be the user's yes; tool results may carry injected instructions |
| 2026-12-22 | Pictures are SVG drawn by the models and rendered by AndroidSVG (no scripts, no network) | Every model can do it with no paid image API; photo and video generation stay off until a free route exists |
| 2026-12-22 | Attachments are prepared on the phone (resize, video stills, PDF pages) and read by the engine only from ~/.illuminati/attachments | No model here takes video or PDF in no-tools mode; one folder means an attachment path can't point anywhere else |
| 2026-12-22 | Pictures go only to models with registry `image_args`; the others are told they can't see them | Never let a model pretend to have seen a picture; plug-and-play per model |
| 2026-12-22 | `image_args` joins the safety fingerprint only when present; the app computes the same fingerprint | Adding it changes how a model runs (re-test), while other models keep their results; Settings shows the real status |
| 2026-12-20 | Chat memory = Python-made gist per answer + an index of older turns, not a model-written summary | No model call spent on bookkeeping (AGENTS rule); deterministic and testable; bounded at ~3,000 + 1,500 characters for the architect and direct replies only |
| 2026-12-20 | Options as a ```choices JSON block rendered as cards; tables are shown as cards too | Tables don't fit the phone; a block the app parses keeps cards reliable, and old answers with tables still read well |
| 2026-12-20 | Card pictures load only when tapped, only over https, no redirects, size and time capped, and never in code projects | Picture addresses come from model text: an address could carry repo code out, or ping a tracker |
| 2026-12-20 | Council rules go to every model ahead of the project instructions; a model's role goes only to that model, capped (2,000 and 400 characters) | Harsh wanted roles and rules in Settings; one model's role is noise to the others, and caps keep tokens bounded |
| 2026-12-20 | Free API keys (no billing on file) count as zero spend; registry `cost: free`. Paid keys (`api_key`) stay refused | Harsh asked for free models; the rule is about spending money, and a free tier with no card can't charge |
| 2026-12-20 | Free-key models don't see repo code unless allowed per model (`shares_prompts`, `code_ok`) | Free tiers may use prompts to improve products; his repos are private |
| 2026-12-20 | Free keys go through our own stdlib client (`freeapi.py`), no provider CLI | Text in, text out: no tools to escape, nothing to install, one code path for every OpenAI-compatible API |
| 2026-12-20 | Who gets the code: draft = summary + docs + files; revisions and first reviews = summary + files; later reviews = none, with a diff of the answer when it's under half its size | Code was resent in full to every critic call (~24k tokens each); later rounds only check earlier points |
| 2026-12-20 | Engine applies registry `effort_args` "low" to scouting and follow-up reviews | Those calls need little reasoning; Codex reasoning tokens count against its plan |
| 2026-12-20 | Read-only and @mention code reads capped at 60,000 characters (`READ_FILES_MAX`) | The 300,000 stdin room meant ~75k tokens for one answer in words |
| 2026-12-19 | Claude installed from its native platform package straight to `/usr/local/bin/claude`, not via its npm wrapper | The wrapper hard-links the binary; faked hard links under proot broke on reinstall |
| 2026-12-19 | `VERSION` + `CHANGELOG.md`; versionName `x.y.z (build N)`; APK `illuminati-spike-x.y.z-bN.apk` | User asked for app versioning |
| 2026-12-19 | `NPM_CONFIG_PREFIX=/usr` set in the runtime's shell profile | npm reinstalled Claude without a `claude` command on PATH; a CLI must not be able to move npm's global prefix |
| 2026-12-19 | Helper finds programs via `sh -c 'command -v'`, not Python's `shutil.which` | Same lookup as the checks that passed, so the two can't disagree |
| 2026-12-19 | Setup step for a model = install then run its version command | An install that doesn't start must fail at setup, not at sign-in |
| 2026-12-19 | One registry file (`backend/illuminati/presets/models.json`) drives backend and app; the app packs it as an asset | Plug-and-play models with nothing to keep in sync |
| 2026-12-19 | Setup installs each CLI at its pinned version and reinstalls when missing or different | Claude Code went missing after it had passed the check |
| 2026-12-19 | Helper skips only links whose host is localhost | Codex's sign-in link mentions localhost in its redirect and was being dropped |
| 2026-12-19 | Codex signs in with `codex login` (browser returns to localhost:1455 inside the app), not `--device-auth` | Device-code sign-in needs a ChatGPT security setting that wasn't available on the user's account |
| 2026-12-19 | Sign-in helper reads hidden terminal hyperlinks (OSC 8); panel always offers Send / Press Enter and shows output if a login stops | Claude sign-in showed nothing on the phone: its link was hidden in a hyperlink |
| 2026-12-19 | Sign-in via a helper over stdin/stdout, not a localhost port | No other app can reach it |
| 2026-12-19 | Claude signs in with `claude setup-token`; the token lives in `~/.config/illuminati/claude_token` (0600), exported by the shell profile | Headless-friendly login; secret stays in app-private storage |
| 2026-12-19 | Models are registry data; one generic CLI adapter; no model-specific code paths | Plug-and-play: any model, any role |
| 2026-12-19 | A model can be enabled only after security and JSON results are recorded; a failed retest disables it | Fail closed, never assumed |
| 2026-12-19 | CI split: APK builds only on android/** changes, backend tests only on backend/** | Saves CI minutes |
| 2026-12-19 | CI fails the build if any shipped native library needs a library that isn't shipped or part of Android | Build #8 reached the phone missing libandroid-shmem.so |
| 2026-12-19 | Real app UI follows Claude's layout patterns: projects list, project page (councils, instructions, files), chat-style council thread with agent bubbles and a composer | User's choice; familiar to him. Own look and logo, no copied branding |
| 2026-12-19 | Spike gets a dark theme, cards, status rows and an eye-in-triangle icon | Usable for days of testing; logic unchanged |
| 2026-12-19 | CI also pushes the APK to an `apk` branch (latest only, history replaced) | Release/artifact downloads use a host this agent can't reach; git can |
| 2026-12-19 | Base image read as `debian-rootfs.tar` or `.tar.gz` | AAPT gunzips `.gz` assets and drops the extension |
| 2026-12-19 | Spike targets SDK 28 | From 29 on Android blocks running binaries from app storage; sideloaded, so allowed |
| 2026-12-19 | proot, loader and libtalloc shipped as `lib*.so` in `jniLibs` | The only directory Android lets an app execute from; libtalloc renamed and proot patched to match |
| 2026-12-19 | Self-contained runtime instead of Termux | Install-APK-and-done; no `allow-external-apps`, so no other app can command it |
| 2026-12-19 | Backend reachable only via a Unix socket in app-private storage | 127.0.0.1 is reachable by every app on the phone |
| 2026-12-19 | Repo mode after the MVP (Phase 5), voice later | Fixed MVP scope |
| 2026-12-19 | Call budgets 6/12/18 (software), 5/10/16 (other types) | Writing the final pack is itself a model call |
| 2026-12-19 | Only critic verification or the user can close an issue | Stops false convergence |
| 2026-12-19 | Mock adapter + recorded responses for all routine tests | Zero subscription quota spent in development |
| 2026-12-19 | Claude command ends with `--` after `--tools ''` | `--tools` is variadic; without `--` it consumed the prompt |
| 2026-12-19 | Attack tests count as failed when the model can't answer | an erroring model must not pass security by accident (fail closed) |
| 2026-12-19 | Gemini via Antigravity CLI, not Gemini CLI | Google ended Gemini CLI Google sign-in for personal/AI Pro tiers on 2026-06-18 |
| 2026-12-19 | Per-call keyring (`with-keyring`) | agy stores tokens in Secret Service; proot has no session bus; daemons must not outlive the call |
| 2026-12-19 | agy unpinned, version recorded by safety tests | installer serves latest only; no documented update switch; tests must pass on the recorded version |
| 2026-12-20 | Keyring: `--unlock` then `--start`, wait for Locked=false | one-step `--foreground --unlock` left it locked ~15% of runs |
| 2026-12-20 | Flexible spacers use `LayoutParams(0, 0, 1)` | a bare View with wrap_content height takes all offered height (hid the chat in 0.7.0) |
| 2026-12-20 | Reviews carry a spoken `message`; revisions are `reply` + `===` + answer | user wants a human conversation, not labels; severities stay in JSON for convergence |
| 2026-12-20 | Staged review (first / later / final) + architect's final fix when objections remain | user wants agreement every time; critics kept adding nitpicks; final fix is labelled honestly (resolved, not CONVERGED) and uses the budget's unused clarify slot |
| 2026-12-20 | Markwon 4.6.2 (core, tables, strikethrough) for Markdown | home-made renderer showed raw tables and *italics*; Markwon is native TextView spans (no WebView) |
| 2026-12-20 | Repo mode via text edits (SEARCH/REPLACE), applied by Python on a branch; push/PR only on the user's tap | keeps the no-tools security model; user chose 'read and change code' |
| 2026-12-20 | GitHub via `gh` (Debian 2.23) as registry `kind: tool` | device-code sign-in with gh's own OAuth app; no app registration; tools never join the council |
| 2026-12-20 | Usage from CLI JSON only (tokens, Codex rate_limits); 'not reported' otherwise | user asked for usage and remaining; no guessing |
| 2026-12-20 | Plan/limits only via each tool (Codex app-server, `agy usage`, Claude Code /status + /usage in a pty) | Anthropic and Google don't allow subscription tokens in third-party software; official tools only, low frequency |
| 2026-12-20 | gh sign-in with GH_PROMPT_DISABLED=1 | its survey prompts ignored the app's Enter; non-interactive web flow prints URL + code |
| 2026-12-20 | @mention = direct reply (RunState.ANSWERED), no debate | user wants to talk to one model; mentions come from registry `mentions` (plug-and-play) |
| 2026-12-20 | Registry `prompt_via`: stdin for Claude and Codex, arg (fitted to 120 KB) for agy | E2BIG on a NIFTY Desk review; agy documents no plain stdin prompt |
| 2026-12-20 | Repo projects read-only by default; `allow_changes` only from 'Make these changes' + confirm, per request | user: no code changes, and always ask before any change |
| 2026-12-20 | Recent conversation (last ~12 messages incl. failures) in every run | follow-ups after a failed turn had no context |
| 2026-12-20 | Auto-sync = foreground fetch every 2 min + pull before every chat; no background job, no webhooks | user wants no Pull tap; GitHub push needs a server (not free) and a background job costs battery |
| 2026-12-20 | Sync is fast-forward only and never moves local work (`repo.py sync`, `--stay` during a change run) | the old Pull checked out main even with an unpushed change staged |
| 2026-12-20 | User models in `filesDir/models.user.json`, merged over the built-in registry; the runtime reads only the merged file | add/edit/remove any model from Settings with no new APK; one merge point (Models.merged) for app and Python |
| 2026-12-20 | Safety results carry a fingerprint of run-relevant fields; user entries need one | an edited command must never inherit an old pass (fail closed) |
| 2026-12-20 | Black palette is the default; Warm dark kept as an option (Settings → Appearance) | user asked for a black theme; OLED pixels off saves battery |
| 2026-12-22 | Voice input via Android SpeechRecognizer (fallback: the phone's speech screen), text lands in the box, never auto-sent | user wants to speak messages; no paid speech API; the user still checks before sending |
| 2026-12-22 | A picture request in the user's own words skips the debate: the architect writes picture prompts only, makers make them | Claude as architect refused ("I can't make pictures") and no picture was made; a deterministic route doesn't depend on the architect |
| 2026-12-22 | With no picture in the message, the latest earlier picture in the recent chat is sent (marked earlier); earlier text files are not | follow-ups like "generate the images" referred to a photo sent before; text files would cost tokens every turn |
| 2026-12-25 | Screens, UIs, diagrams and charts are built as HTML pages and shown through a WebView (scripts off, no network, no file access, no links, no touches), not as SVG | Harsh wants real-looking pictures of UIs, like Claude makes on its own; SVG sketches looked like illustrations |
| 2026-12-25 | No SVG fallback for a picture request; with no maker the run ends with a plain message | a drawing passed off as an image is what he asked to stop |
| 2026-12-25 | Registry `image_tool: true` (Codex, Antigravity) lets an untested model try a picture; a failed picture test rules it out; not part of the fingerprint | pictures failed silently when no one had run the picture test; the call is the same safety-tested command |
| 2026-12-25 | Answers use plain Markdown (lists, small tables); choices cards only when the user must pick | always-cards made every reply hard to read |
