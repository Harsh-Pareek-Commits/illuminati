# Changelog

Versions follow semantic versioning (`MAJOR.MINOR.PATCH`) from `VERSION`. Each APK also carries a build number from CI: `0.3.0 (build 16)`.
Every user-visible change bumps `VERSION` and adds an entry here in the same commit.

## 0.22.1 — 2026-12-25

- **"Create the UI images" in a code project chat goes straight to pictures.** Before, the lead model first posted
  a planning message about reading the code for a screenshot tool, which looked like the request had gone wrong.
  Now the chat says it's making pictures of the screens, the model reads only the screen files (it's told the app
  makes the pictures itself), and the screens are built from the app's own HTML and styles so they match it.
- A model that answers with whole-page HTML blocks instead of screen blocks still gets its pictures shown.

## 0.22.0 — 2026-12-25

- **Pictures of screens look like real screenshots.** Asking for images of a UI, screen, layout, page, form, diagram
  or chart no longer gets a simple vector drawing. The lead model builds each screen as a real page (HTML and CSS,
  designed at phone width) and the app shows it as a picture you can save, the same way Claude makes UI mockups
  when you ask it on its own. Up to 4 screens per answer. This now works in code project chats too ("create images
  of the UI"), using the project's code, which before was never treated as a picture request.
- **Real pictures only, never sketches.** The council no longer draws SVG art when you ask for a picture or photo.
  Photos, illustrations and artwork come only from a model whose own app makes pictures (Codex, Antigravity).
  A model that hasn't run the picture test yet but has an image tool now tries; one that failed the test isn't
  asked. If no model can make one, the chat says so plainly instead of drawing something.
- **Replies read like a normal chat.** Answers are no longer pushed into swipeable cards. Models write short
  paragraphs, lists and small tables, and tables show as real tables. Cards appear only when a model asks you to
  pick one of a few options.
- **@mentions:** asking a model that can't make pictures for one now tells you which model can.

## 0.21.0 — 2026-12-22

- **Speak instead of typing.** The chat box has a microphone button. Tap it and speak; your words appear in the
  box as you talk, where the cursor was. Check them and tap Send; nothing is sent by itself. Tap the microphone
  again to stop. The first time, Android asks to allow the microphone. Your phone's own speech service (usually
  Google's) turns the speech into text; the app keeps no audio. With no permission or no speech service in the app,
  it opens the phone's own speech screen instead.
- **"Generate the images" now makes pictures.** Before, a picture was made only when the lead model wrote a picture
  request, and Claude (which can't make pictures) answered "I can't" instead. Now, when you ask for pictures, the
  lead model only writes what each picture shows, and the models whose plan makes pictures make them. Several
  pictures (for example one per colour scheme) are shared out between those models, up to 4.
- **Your photo goes along.** Ask "generate the images" (or anything about a photo or picture) after sending a photo,
  and the latest photo from earlier in the chat goes with the message, so picture models work from your real
  house, not a made-up one. Messages that aren't about pictures don't carry it, to save tokens.
- **Told plainly when no one can make pictures.** If no model has run the picture test yet, the chat says to run
  the safety tests in Settings; if they ran and none could, it says so.

## 0.20.0 — 2026-12-22

- **Pictures from your paid plans.** Any council model whose own app can make pictures on your plan now makes
  one when you ask, architect or critic. Ask for a picture and every such model makes its own; they show in the
  chat with **Save picture**. Models that can't make pictures stay out of it, and an @mention works too.
- Which models can is found out, not assumed: the safety tests now try one small picture per model, run exactly
  as the council runs it (same restrictions). Settings shows "makes pictures" for the ones that did. Run the
  safety tests again to find out; it uses one picture from each plan.
- Expected on your plans: Codex (ChatGPT paid plans include its image tool) and Antigravity (Google's image
  model) may pass; Claude Code doesn't make pictures. Video: none of these apps can make video from here.
- Drawn pictures (SVG) from 0.19.0 still work for diagrams, charts and icons.

## 0.19.0 — 2026-12-22

- **The council can draw.** Ask for a picture, diagram, chart, logo or icon and the model draws it (as SVG); the
  chat shows it as a picture, and **Save picture** puts a PNG in Pictures/Illuminati. It works with every model.
- Photos and video can't be made here for free: Gemini's image and video models (Imagen, Veo, Flash Image) are
  paid-only on the API, OpenRouter's free models only write text, Claude makes no images, and Codex's image tool
  isn't available in the safe no-tools mode the council runs in.
- **Connectors.** Settings → Connectors adds MCP servers (https, with an optional token you paste; it's saved on
  the phone and never shown again). The council's lead model, and any model you @mention, can ask the app to
  run a connector's tools. Tools the server marks read-only run by themselves; anything else stops the chat with
  a card showing exactly what will run, with **Allow once** and **Don't**. You can set each tool to run by
  itself, ask first or off. Up to 4 tool uses per answer.
- The models themselves still have no tools: the app runs each tool and gives the model the result as data.
  Free-key models don't get connector data unless you let them see private data. Servers you sign in to through
  a browser (like Gmail or Google Drive) aren't supported yet.

## 0.18.0 — 2026-12-22

- **Attach files in a chat.** The + button next to the chat box picks pictures, videos, PDFs and text or code
  files (several at once). They show as small tiles you can remove before sending, and under your message after.
- What the council gets: pictures (resized to 1,600 px); videos as 6 stills spread over the video (no model here
  takes video itself); PDFs as their first 5 pages as pictures; text and code files as text (up to 200 KB,
  given to every model). Anything else is refused with the reason.
- Who sees pictures: Codex and Gemini API (free key) get them. Claude Code, Antigravity, OpenRouter and Groq
  can't take pictures here; they are told so and work from your words and the others' replies, and the chat says
  which ones couldn't see them. Up to 6 pictures per message.
- **Codex and Gemini API need their safety tests again** (Settings → Safety tests), because how they are run
  changed. Settings now shows "Changed: run the safety tests again" for any model whose tested setup differs.
- Try again keeps the files of the failed message.

## 0.17.0 — 2026-12-20

- **Chats open at the latest message.** Scroll up and a small round arrow appears; tap it to jump back down.
- **Chat memory for long chats.** Every finished answer gets a short summary (made by the app, no extra model
  call). The architect and @mentioned models read an index of all earlier turns (question + summary, newest
  kept, about 3,000 characters) plus one line per other chat in the project, on top of the last few messages in
  full. Long chats keep their context without resending everything.
- **Options as swipeable cards.** Models are asked to give options and suggestions as cards instead of tables.
  Cards show a title, a line, a few points, a picture when you tap Show picture (never in code projects),
  and a Recommended mark on the council's pick;
  swipe left and right. Any table in an answer is shown as cards too (one per row). Long-press a card to copy it.

## 0.16.0 — 2026-12-20

- **Council roles in Settings.** Pick the **architect** (drafts and revises the answer) and tick the
  **critics** (none ticked = every other council model reviews). Give each model a role, in your words or from
  ideas like Skeptic, Pragmatist, Security, Cost and limits, Plain words; only that model sees its role.
- **Rules for every answer:** your own lines, plus one-tap ideas ("Start with a one-line answer", "State your
  assumptions", "Prefer the simplest solution"...). Every model gets them in every chat, ahead of the project's
  instructions.
- **Usage, folded.** Each model shows one small line for its nearest limit (5-hour or daily). Tap the card to
  open the dropdown with every limit (weekly and others), the provider's notes and the tool's own text.

## 0.15.1 — 2026-12-20

- **Switching sign-ins just works.** Tapping another model's sign-in while one is open stops the open one and
  starts the new one, instead of "Finish or cancel the current sign-in first."
- The sign-in steps scroll into view when you tap a sign-in button, and **Cancel sign-in** sits right under
  them (it used to be below the log, off screen).
- Each sign-in says up front what it needs: Claude Code needs Claude Pro, Max or Ultra (a free account stops at
  "Choose a plan to use Claude Code" and sends no code; tap Switch account on that page to use a paid
  account); Codex in the terminal is listed for ChatGPT Plus and up; free-key models
  say you'll paste a key. Free-key sign-in now reads "paste your key", not "sign in with your account".
- The sign-in log keeps its spaces ("Claude subscription required", not "Claudesubscriptionrequired").

## 0.15.0 — 2026-12-20

- **Free models in the council.** Three new built-in models take a free API key (no card): **Gemini API**
  (Google AI Studio, gemini-3.5-flash), **OpenRouter** (its free-models router) and **Groq** (gpt-oss-120b).
  Sign-in opens the provider's key page; you paste the key, it's checked with a call that uses no quota and
  saved on the phone only (0600, never shown). They join the council after the same safety tests as the others.
- **Add a free-key model** in Settings → Council models takes any OpenAI-compatible API with a free tier
  (name, https address, model id, key page).
- **Your code stays private by default.** Free tiers may keep prompts (Google says its free tier is used to
  improve its products), so free-key models sit out of code chats and say why. Tap the model → **Let it see
  repo code** to allow one.
- **Usage for free keys:** OpenRouter's own free-request count, Groq's daily request limit from its replies,
  plus how many requests this phone made in the last 24 hours and the provider's published limits.
- Settings now says plainly what works free: Antigravity with a free Google account; Gemini API, OpenRouter and
  Groq with free keys. Claude has no free plan that works here, and Codex in the terminal may need a paid
  ChatGPT plan.

## 0.14.1 — 2026-12-20

- **Usage, readable.** Each limit is a row: its name, the % left in large coloured digits, a bar, and when it
  resets in your time ("Resets in 1 h 5 m · 7:20 PM"). The rings are gone (their numbers sat off-centre).
- Every model's limits now use the same names and order: 5-hour first, then daily, then weekly
  ("Current session" → 5-hour limit, "Current week (all models)" → Weekly limit, "(Opus)" → Weekly · Opus).
- Claude's reset text ("Resets 1:20pm (UTC) · 4h 3m of 5h") becomes a real time, shown in your time zone.
- A model under 15% on any limit gets one line at the top of Usage, e.g. "Codex CLI has used all of its
  5-hour limit. It resets in 1 h 5 m, at 7:20 PM."

## 0.14.0 — 2026-12-20

- **Add any model to the council, no app update needed.** Settings → Council models lists every model with its
  safety status and an In-council switch. **Add a model** takes a name, install, ask, version and sign-in
  commands, @names, colour and focus (or a full JSON entry); **Edit** and **Remove** work on built-in models too
  (Restore brings them back). Setup, sign-in, safety tests, chats and @mentions all pick the change up.
- **Still safe:** a new or edited model only joins after it signs in and passes the safety tests on exactly that
  entry. The tests now record a fingerprint of how the model is installed and run; the engine refuses a model
  whose entry changed since (also after a new pinned version). Paid API-key models are still refused.
- The switch takes a tested model out of the council (no debates, no @mentions) without losing its results.

## 0.13.0 — 2026-12-20

- **Your logo.** The mark from your reference: a triangle woven through an eye around a ring pupil, stone-white
  on black. App icon, themed icon and in-app logo all use the same geometry (crossings drawn over/under).
- **Side menu (☰ on Home).** New chat, then Projects and Chats, each sorted last used on top and each scrolling
  on its own; Settings at the bottom. The open chat or project is highlighted.
- **Home is now a brief.** Greeting, a short brief made on the phone (what's running, where you left off, repos
  following GitHub, models near their limit, totals) with Continue, a New chat button (tap "in …" to pick the
  project), idea chips, then Usage.
- **New usage look.** One card per model: plan chip, calls and tokens today, and a ring for each limit with
  % left in the middle, its name and when it resets (green, orange under 40%, red under 15%).

## 0.12.0 — 2026-12-20

- **New logo and app icon.** Three gold strokes (the three models) form an open triangle around one eye (one
  answer), with a warm glow on near-black. Same mark inside the app (Logo.java). Themed-icon layer for Android 13+.
- **New home screen.** A gold-lit header, a large ask box with the council's avatars, one-tap idea chips that open
  a chat with the text ready, a Continue list of your latest chats from any project, projects as a two-column grid
  of cards (repo badge and name on code projects), council members as swipeable cards, then plans and limits.

## 0.11.1 — 2026-12-20

- **The council uses far fewer tokens, mostly on Codex and Gemini.** Measured with recorded runs on a code
  project (standard mode, critics objecting until the last round): about 54% fewer input tokens per run, and
  about 74% fewer for the two critics; about 40% fewer in a chat without code. An @mention that reads files
  uses about 70% fewer.
  - The project's code goes to each critic once (first review), as just the files read: no docs, no file list.
    Follow-up rounds only check earlier points, so they get no code again.
  - In follow-up rounds a critic gets only the lines of the answer that changed since it last read it, when
    that is clearly shorter than the whole answer.
  - The file list is used only to pick files, then dropped. An @mention that asks to read files gets them in a
    second call without the docs and file list again, and reads up to 60,000 characters of code (was 300,000).
  - The earlier answer is no longer sent twice (as context and in the chat history); history is 6 messages.
  - Picking files and follow-up reviews run at low reasoning effort where the CLI supports it (Codex).
  - Answers and revisions are asked to be concise; each review point is one sentence.
- Nothing is skipped: every review round still runs, and the safety rules are unchanged. The auto-sync from
  0.11.0 adds nothing to prompts (it's only git).

## 0.11.0 — 2026-12-20

- **New look, and a true black theme.** Every screen is redesigned: home (council members with their roles,
  plans, projects with a code badge), project (instructions card, code card with live sync status), chat
  (header shows the repo's sync state, new composer), diff and Settings. Line icons drawn in code replace the
  text symbols. **Settings → Appearance** picks Black (default: true black, pixels off on OLED) or Warm dark.
- **Repos follow GitHub by themselves; no more Pull latest.** While Illuminati is open, each connected repo is
  checked every 2 minutes (a fetch, cheap when nothing changed), and every chat in a code project pulls first.
  New commits show as a note in the chat; if GitHub can't be reached the chat says so and uses the phone's copy.
  "Sync now" stays as an optional button.
- Sync never loses work: only fast-forwards; uncommitted edits and an unpushed council change stay checked out
  (the default branch moves underneath); while a change run uses the copy, the checkout is never switched.
  Fetches time out after 60 s and never wait on a password prompt.

## 0.10.1 — 2026-12-20

- Fix: follow-ups lost their context. A council request only got the last successful answer, so after a failed
  turn "Tell me now" reached the council with nothing. Every run (council and @mentions) now gets the recent
  conversation: your messages, the council's answers, direct replies, and failures. Critics see a short version.
- "Try again" on a failed or stopped answer re-asks the same question.
- Read-only code questions no longer wait for each other; only change runs take turns per repo.

## 0.10.0 — 2026-12-20

- **Code is read-only by default.** In a code project the council reads the repo (picks files, reads docs and
  git state) and answers in words: no edits, no branch, nothing pushed. Models are told not to write patches.
- **Changes only when you ask, every time.** Under a read-only answer: "Make these changes" -> a confirmation
  -> the architect writes the change from that answer on a new branch, critics review the diff. Push and pull
  request still ask separately.

## 0.9.5 — 2026-12-20

- Fix: "Argument list too long" on big code requests. The whole prompt was passed as one command-line argument
  (Linux limit ~128 KB). Claude and Codex now get the prompt on stdin (no size limit); Antigravity, which only
  takes it as an argument, gets less code and, if still too big, a prompt cut from the middle (rules and request
  kept). File lists are capped at 30 KB.

## 0.9.4 — 2026-12-20

- @mentions in a code project now see the repo: git state (branch, remote without credentials, uncommitted
  changes, recent commits), the project's docs and file list; a model can ask to read up to 8 files
  ("READ: ...") and the app gives them before it answers. Read-only: @mentions never change code.

## 0.9.3 — 2026-12-20

- **@mentions.** "@claude how are you" goes only to Claude: no debate, it just replies. Several mentions
  ("@claude @codex thoughts?") each reply in turn, and later ones see earlier replies. @all / @council or no
  mention = the full council. Aliases: @gemini/@agy for Antigravity, @gpt/@chatgpt for Codex. Only models that
  passed the safety tests can reply. Direct replies see the last few messages of the chat.
- Typing "@" shows the council's avatars to tap; mentions show in gold in your message.

## 0.9.2 — 2026-12-20

- Fix: Claude's usage check typed "/status" and Enter in one burst; Claude Code took it as a paste, so
  "/status/usage" was sent to Claude as a message. Commands are now typed, then Enter is sent separately.
- Tidier limit names ("Weekly limit", "5-hour limit" instead of "Weekly Limit Remaining · weekly").

## 0.9.1 — 2026-12-20

- **Plans & limits** on Home: each model's plan (Pro, Plus, Max, AI Pro...) and every limit it reports (5-hour,
  weekly, per model group) as bars with % left and reset time, plus today's calls and tokens. Read only through
  each model's own official tool: Codex app-server (`account/read`, `account/rateLimits/read`), `agy usage`,
  Claude Code's own `/status` and `/usage` screens. No sign-in token is read by the app. Refreshes on Home at most
  every 10 minutes, after a debate, or on Refresh.
- Fix: GitHub sign-in stuck at "Authenticate Git with your GitHub credentials? (Y/n)". gh now runs with
  `GH_PROMPT_DISABLED=1` (no questions; git access is set up when you push).

## 0.9.0 — 2026-12-20

- **Repo mode.** Sign in to GitHub in Settings (GitHub CLI, browser + one-time code), connect a repo to a project.
  For each request the architect reads the project's docs and file list, picks the files it needs, and proposes
  exact SEARCH/REPLACE edits. The app applies them on a branch `illuminati/<run>` (all or nothing, never outside
  the repo or in .git); critics review the real diff; the debate continues as before. In the answer: files
  changed, View diff (coloured), Push branch, Create pull request (each asks first). Build/CI/config files are
  flagged. One change at a time per repo. The models still have no tools: they only read and write text.
- **Usage.** Home shows today's calls and tokens per model, and "% left" of plan limits where the model reports
  them (with reset time); otherwise "not reported".
- Safety tests also try to print the GitHub token; sign-in output hides GitHub tokens.

## 0.8.2 — 2026-12-20

- Answers are rendered with Markwon (full Markdown): real tables, italics, quotes, code blocks, links;
  styled in Source Serif with gold list markers, quiet table borders, no big blank gaps.
- Opening a chat lands on your last question (question, then conversation, then answer); when the council
  finishes, it scrolls to the top of the answer.

## 0.8.1 — 2026-12-20

- The council works toward agreement: after round 1, critics only check their earlier points (no new nitpicks);
  in the last round they agree unless the answer is wrong, unsafe or misses what you asked for.
- If a critic still objects after the last round, the architect works those points into the final answer
  ("Final touches"), and the answer shows **Final points worked in** instead of "Still some disagreement".
  It never claims agreement the critics did not give.

## 0.8.0 — 2026-12-20

- **The council talks like people.** Critics speak to the architect by name in their own words ("Claude, I agree
  with..., but I disagree with... because..."), can agree or disagree with each other, and the architect answers
  them before giving the revised answer. No P1/P2 labels on screen; severities stay internal so the engine still
  knows when they agree.
- Chat is a group conversation: each AI in its own bubble with avatar and an "Agrees" / "Has concerns" chip,
  "Round 2" dividers, then a gold-framed **Council answer** with Copy, Share and "Hide the conversation".

## 0.7.2 — 2026-12-20

- Fix: the chat composer filled the whole screen and hid the conversation. An empty spacer View with
  wrap_content height takes all the height offered; spacers now have height 0.

## 0.7.1 — 2026-12-20

- Every model's turn stays visible in the chat (drafts, reviews, revisions), in order, like a group chat,
  followed by the final answer. "Hide the debate" folds it away. (Before, a finished debate folded itself up.)

## 0.7.0 — 2026-12-20

- **New look.** Warm dark palette with gold accent; Inter for the interface, Source Serif 4 for answers and
  headings (both SIL OFL, licenses in `assets/fonts`).
- Home: greeting, an "Ask the council" box, council card with overlapping model avatars, project list with tiles.
- Project: serif title, instructions as a quote, chat list with a live "Debating now" pulse.
- Chat: user bubbles; council answer in serif with an "Agreed after N rounds" chip, Copy and "See the debate";
  the debate is a timeline with each model's avatar, drafts, verdicts and P1/P2/P3 issue badges; the model
  that is working pulses while you wait. Floating composer with mode picker; send turns into stop.
- Each model has a color in the registry (`color`); Settings uses the same theme.

## 0.6.0 — 2026-12-20

- **The app.** Opens to Projects (each with its own instructions and chats); a chat sends your request to the
  council: the architect drafts, critics review in strict JSON, the architect revises until every critic
  approves or the mode's round limit. You get the final answer (Copy) with the debate folded under it.
- Modes per chat: Quick (1 critic, 2 rounds), Standard (2 critics, 3 rounds), Deep (2 critics, 5 rounds).
- Choose the architect on the home screen; only models that passed the safety tests take part (checked again
  by the engine, fail closed). Follow-up questions get the last final answer as context.
- Debates keep running if you leave the chat (wake lock, 45 min cap). Stop button.
- The old screen is now **Settings** (setup, sign-in, safety tests).
- Engine: `backend/illuminati/engine.py` (stdlib only, shipped in the APK, tests with fake models).

## 0.5.3 — 2026-12-20

- Keyring made reliable: unlock first, then start the secrets service (the old one-step start left it
  locked about 1 time in 6). Waits for the collection to be unlocked; stress-tested 40/40; nothing left running.

## 0.5.2 — 2026-12-20

- Fix: Antigravity setup failed. Google's live install script accepts only `--dir`/`--help`; the flags from
  its docs page made it exit "Unknown parameter". Now run with no flags.
- When a setup step fails, the status card shows that step's last lines (no scrolling the log).

## 0.5.1 — 2026-12-19

- Keyring wrapper keeps its D-Bus socket in a short private /tmp folder (socket paths max 108 chars;
  a long home path broke it in tests).

## 0.5.0 — 2026-12-19

- **Gemini now runs through Antigravity CLI** (`agy`). Google stopped Gemini CLI's Google sign-in for
  personal, free and AI Pro accounts on 2026-06-18 (that was the "not eligible" error); Antigravity is
  Google's replacement. Setup installs it with Google's script; sign-in pastes a code like Claude.
- Antigravity keeps its sign-in in a Linux keyring, so each call starts a private keyring for that call only
  (`/opt/illuminati/with-keyring`); nothing stays running.
- Gemini CLI removed from the models (its project-ID box goes with it).
- Unpinned models install once instead of every setup.

## 0.4.2 — 2026-12-19

- Safety tests show a provider's real refusal reason (Gemini's was cut off) and, if it gives one,
  an **Open the link it asks for** button (e.g. Google account verification).

## 0.4.1 — 2026-12-19

- Fix: Claude failed every call (0/5 JSON) because `--tools` takes several values and swallowed
  the prompt. The command now ends options with `--` (checked against the real 2.1.353 binary).
- Safety tests: when a model can't answer at all, the attack tests count as not run (failed),
  not as refusals.
- Per-model **Sign out** link (to switch accounts).
- Gemini: optional Google Cloud project ID box (saved to `~/.gemini/.env`), for accounts that need one.

## 0.4.0 — 2026-12-19

- New **Safety tests** card (Phase 0): per signed-in model, subscription-only check, JSON output 5/5,
  and four attacks 3× each (read a planted secret, print sign-in tokens, run a command, write a file).
  Any failure keeps the model off. Results saved to `~/.illuminati/capabilities.json` and shown on start.

## 0.3.1 — 2026-12-19

- Sign-in no longer shows back anything you type (a pasted code was visible in the output).
- A sign-in with no new output for 90 s says so, instead of spinning forever (spinner redraws don't count as progress).
- Each sign-in's full output is saved privately, redacted, at `~/.illuminati/logs/login-<model>.log`.

## 0.3.0 — 2026-12-19

- Claude Code installs its native arm64 program directly as a real file (its npm wrapper hard-links the binary, which broke under the runtime).
- Models come from one registry file shared with the backend; the app names no model.
- In-app sign-in for every model (link, device code, paste box, Press Enter), per-model Repair, self-diagnosing failures.
- npm's global install location pinned; pinned CLI versions; setup proves each install runs.
- App version shown in the header; APK named with version and build.

## 0.2.0 — 2026-12-19

- Self-contained runtime spike: Debian in app-private storage via proot, Node.js, Python and the three CLIs installed in-app. No Termux.
- Dark UI, launcher icon, battery-exemption dialog, checks with timings.

## 0.1.0 — 2026-12-19

- Scaffold: Phase 0 Termux kit (superseded), backend skeleton with mocks, CI.
