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
- Global search (in progress, see [docs/nowme/search.md](docs/nowme/search.md)): the local
  message search index is on (`FeatureFlags.MessageSearch`), automatic back-pagination is on by
  default, and the index is backfilled 12 months deep on desktop and 3 months on the phone (Wi-Fi
  only, app in the foreground). Code in `chat.schildi.matrixsdk.nowme.search` (matrix module) and
  `chat.schildi.revenge.nowme.search` (app); upstream files touched only at lines marked `// NowMe`.
- External SchildiChat/SpiritCroc services are not used. Endpoints live in one place:
  `composeApp/src/jvmMain/kotlin/chat/schildi/revenge/nowme/NowMeConfig.kt`.
  - Bug reports (rageshake): disabled.
  - Push (Android): UnifiedPush only, through an external distributor. The intended setup is the
    ntfy Android app (F-Droid) subscribed to our ntfy server `https://gz-vm.tail37de5f.ts.net:8443`,
    which is also the Matrix push gateway (`/_matrix/push/v1/notify`). Upstream's embedded FOSS FCM
    distributor (Google FCM + SpiritCroc's gateway) is removed, together with its "Force FCM
    distributor" setting.

## Chat navigation and manual checks

With the default key bindings and the inbox split enabled on Linux, open a chat
with no menus, selections or details open.

1. Narrow the window until the list disappears. Click the top-left back arrow
   and verify that the list returns.
2. Reopen the chat and widen the window until the list appears beside it.
   Verify that the arrow disappears and no X replaces it.
3. Press Esc with focus in the chat. Verify that the chat is deselected and
   the list stays visible. Repeat in the narrow layout to return to the list.

See [Android navigation checks](ANDROID.md#chat-navigation).

## Matrix Rust SDK fork

The `matrix-rust-sdk` submodule points to our fork
[giacomozucco/nowme-matrix-rust-sdk](https://github.com/giacomozucco/nowme-matrix-rust-sdk)
(a fork of SchildiChat's fork, same Apache-2.0 license) instead of `SchildiChat/matrix-rust-sdk`.
This is the only build change: `.gitmodules` has the fork's URL and the submodule commit is on
the fork's `nowme/search` branch. The Gradle scripts are unchanged (they build `../matrix-rust-sdk`).

The fork's `nowme/search` branch is SchildiChat's SDK commit plus one small patch for global
search (every change marked `NowMe`):

- accent folding (`perche` finds `perché`) and prefix matching (`rist` finds `ristorante`) in the
  local search index; the index format changes, so an existing index is deleted and rebuilt, and
  the stored events are indexed again (`reindexed-v2-nowme` marker);
- exact room-set restriction for global search (`SearchService.setQueryInRooms`);
- search backfill with configurable depth and progress
  (`Client.runSearchBackfillWithDepth` + `SearchBackfillProgressListener`).

Existing checkouts must pick up the new URL once:

```shell
git pull
git submodule sync
git submodule update --init --recursive
```

Updating the SDK when upstream (Revenge) bumps its submodule: sync the fork's `main` with
SchildiChat (`gh repo sync giacomozucco/nowme-matrix-rust-sdk -b main`), rebase `nowme/search`
on the new upstream commit, push it, and point the submodule at the rebased commit. Expect a full
Rust rebuild.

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
app-name strings, the applicationId and the desktop package names, plus the `// NowMe` lines of
the search feature (`FeatureFlags.kt`, `ScPrefs.kt`, `RustMatrixClient.kt`, `RevengeApplication.kt`)
and the `matrix-rust-sdk` submodule pointer (see above).

### Desktop voice messages

Desktop recording uses Java Sound and [Concentus by Logan Stromberg and contributors](https://github.com/lostromb/concentus),
a pure Java port of Opus distributed under the [BSD license](third-party-licenses/Concentus.txt).
The desktop source set uses the upstream [v1.0-java release JAR](https://github.com/lostromb/concentus/releases/tag/v1.0-java)
in `composeApp/libs` (SHA-256 `67d0550ed097419cfb0ff7337fdf8668196f0c1f9bc3647c8ca908a7f678d3a2`).
