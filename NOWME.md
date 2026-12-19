# NowMe

NowMe is a personal fork of [SchildiChat Revenge](https://github.com/SchildiChat/schildi-revenge),
the Kotlin / Compose Multiplatform Matrix client for Android and desktop by SpiritCroc and the
SchildiChat contributors, itself based on the Matrix Rust SDK and on code from Element X.
All credit for the client goes to them.

The license is unchanged from upstream: see [LICENSE](LICENSE) (GNU GPL v3) and the SPDX headers
of the individual source files (most of them `AGPL-3.0-only`). This fork stays under the same terms.

## What differs from upstream

The fork is kept as close to upstream as possible, so that upstream merges stay easy.

- App name "NowMe", Android applicationId `com.giacomozucco.nowme` (debug: `com.giacomozucco.nowme.debug`),
  desktop package name `nowme` and config/data directories `NowMe`, so it installs next to SchildiChat.
- External SchildiChat/SpiritCroc services are not used. Endpoints live in one place:
  `composeApp/src/jvmMain/kotlin/chat/schildi/revenge/nowme/NowMeConfig.kt`.
  - Bug reports (rageshake): disabled.
  - Push (Android): UnifiedPush only, through an external distributor. The intended setup is the
    ntfy Android app (F-Droid) subscribed to our ntfy server `https://gz-vm.tail37de5f.ts.net:8443`,
    which is also the Matrix push gateway (`/_matrix/push/v1/notify`). Upstream's embedded FOSS FCM
    distributor (Google FCM + SpiritCroc's gateway) is removed, together with its "Force FCM
    distributor" setting.

## Building

Requirements are those of upstream (see [README.md](README.md) and [ANDROID.md](ANDROID.md)):
JDK 25, a Rust toolchain, and for Android the SDK platform 37, an NDK, `cargo-ndk` and the Rust
Android targets. Clone with submodules (`git submodule update --init --recursive`): the Matrix Rust SDK
is built from them on the first build, which takes a while.

```shell
# Android debug APK (arm64-v8a by default)
./gradlew :androidApp:assembleDebug
# -> androidApp/build/outputs/apk/debug/androidApp-debug.apk

# Desktop: run directly
./gradlew :composeApp:run
# Desktop: self-contained app directory (release Rust profile)
./gradlew :composeApp:createReleaseDistributable
# -> composeApp/build/compose/binaries/main-release/app/nowme/bin/nowme
```

Only debug builds for now: there is no release signing key.

## Merging upstream

```shell
git remote add upstream https://github.com/SchildiChat/schildi-revenge.git   # once
git fetch upstream
git merge upstream/main
git submodule update --init --recursive
```

Conflicts, if any, should be limited to the few call sites that refer to `NowMeConfig`, the
app-name strings, the applicationId and the desktop package names.
