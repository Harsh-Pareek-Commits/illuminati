# Android

| Folder | What |
| --- | --- |
| `spike/` | **Runtime spike.** A self-contained APK: unpacks a Debian base into app-private storage, runs it through proot, installs Node.js, Python and the three CLIs, then checks each one. No Termux. |
| *(app, to come)* | The Illuminati app (Kotlin + Compose), built on whatever the spike proves. |

## How the spike is built

CI runs `spike/fetch-runtime.sh`, which pulls proot, its loader and libtalloc (arm64) from Termux's package repo into `jniLibs` (the only place Android lets an app run its own binaries), and exports the `debian:bookworm-slim` arm64 image into `assets`. Neither is committed. Gradle then builds the APK and CI attaches it to the **latest-build** release.

## Notes

- `targetSdk 28` is deliberate: from 29 on, Android blocks running programs from an app's own storage. Same choice as F-Droid Termux. The app is sideloaded, so no store rule applies.
- The spike signs with a committed debug key (`spike-debug.keystore`, password `android`) so each build installs over the last. The real app will use a key kept in a GitHub secret.
