# Current state

Updated in the same commit as any change that moves the project. Keep it under one screen.

**Phase:** 0, runtime spike (self-contained APK).
**Last update:** 2026-12-19, spike UI polish (build #7+).

## Done

- Build #8 on phone: base unpacked; proot failed to start (`CANNOT LINK EXECUTABLE`): proot also needs `libandroid-shmem.so`, now shipped; CI now fails if any shipped library need is missing.

- Architecture approved and frozen; revised the same day to a self-contained runtime (no Termux).
- Backend skeleton: states, budgets, strict models, validator, mock adapter; 23 tests pass.
- Plug-and-play models: registry + generic CLI adapter + role settings (task type < project < council); 37 tests pass. Any CLI model can be added as data; enabling needs passed security and JSON tests; API-key models are refused.
- Spike APK builds in CI and is published to the `apk` branch and the `latest-build` release.
- Fixed: AAPT unpacks `.gz` assets, so the base ships as `debian-rootfs.tar` (Runtime reads either form).

## Next

1. Install spike build #6 on the Galaxy S25 Ultra; run setup; record each step's ✅/❌, timings, storage.
2. If proot fails inside the app: read the log, fix `Runtime.run` or `fetch-runtime.sh`.
3. When all three CLIs run: in-app sign-in screens (show link/code, open browser, accept pasted code).
4. Then the Phase 0 tests inside the app: JSON output, security (fail closed), survival, performance.

## UI direction (Phase 4)

Claude-style layout: projects list → project page (councils, instructions, files) → council as a chat thread with one bubble colour per agent and a composer. Illuminati's own look. **Settings → Models** holds every model change: add, remove, enable/disable, test sign-in, default roles per task type.

## Open problems

- Untested on a device: proot from `nativeLibraryDir`, libtalloc loading, DNS, apt as fake root, npm installs.
- Phantom process limit with the Developer option off: unknown until tested.
- Real CLI flags (`--tools ""`, JSON modes, auto-update settings) unconfirmed.

## Phone

Galaxy S25 Ultra, 12 GB RAM. Termux and Termux:API removed; child-process toggle back to default.
