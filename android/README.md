# Android

| Folder | What | When |
| --- | --- | --- |
| `p0-launcher/` | Throwaway Phase 0 test app (T-6): starts the backend through Termux's RUN_COMMAND intent and times `/health` | Now |
| *(app, to come)* | The Illuminati app, Kotlin + Jetpack Compose | Phase 4, after gates G1–G6 |

Every push to `main` builds the APK in GitHub Actions and attaches it to the **latest-build** release (also kept as a run artifact).

`p0-launcher` signs with a committed debug key (`p0-debug.keystore`, password `android`) so each build installs over the last one. That is acceptable only for this test app; the real app will sign with a key kept in a GitHub secret.
