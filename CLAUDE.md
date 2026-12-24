# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

XPlayer2 — an Android video player app (`com.teleteh.xplayer2`) that turns XR glasses (XREAL/RayNeo/VITURE,
plus generic USB-C DisplayPort dongles) into a personal 3D cinema. Kotlin, View-based UI (no
Compose), Media3/ExoPlayer for playback, TensorFlow Lite for
on-device 2D→3D depth conversion ("Lazy 3D"), OpenGL for stereo rendering.

## Build commands

```bash
./gradlew :app:assembleFullRelease   # GitHub/sideload build, VITURE SDK included (what CI builds)
./gradlew :app:bundlePlayRelease     # Google Play AAB, VITURE excluded (16 KB page-size compliant)
./gradlew :app:assembleFullDebug     # local debug build (pick playDebug/fullDebug variant in Android Studio)
./gradlew testPlayDebugUnitTest      # JVM unit tests (app/src/test), no VITURE AAR needed
./gradlew :app:assemblePlayDebug     # debug build that needs no VITURE AAR
./gradlew test                       # JVM unit tests for every variant
./gradlew connectedAndroidTest       # instrumented tests (app/src/androidTest), needs a device/emulator
```

`./gradlew test` and everything in the `full` flavour need the VITURE AAR in `app/libs/`. For local
checks without it, use `testPlayDebugUnitTest` and `:app:assemblePlayDebug`.

There is no lint/format step wired into CI beyond the Gradle build itself.

### Flavors: `play` vs `full`

Two product flavors on dimension `distribution` (see `app/build.gradle.kts` and `BUILDING.md`):
- **`play`** — no VITURE One SDK → 16 KB page-size compliant → Google Play upload.
- **`full`** — includes VITURE (`app/libs/*.aar`, fetched at CI build time, not committed — no
  redistribution) for glasses-native 2D/3D switching → GitHub sideload APK.

`VitureController` is the real SDK wrapper in `app/src/full/java/.../data/glasses/` and a no-op stub in
`app/src/play/java/.../data/glasses/`. When touching glasses 2D/3D-mode code, check both variants exist
and stay in sync.

### FFmpeg audio decoders

`libffmpegJNI.so` (AC-3/E-AC-3/DTS/TrueHD/etc., codecs `MediaCodec` can't decode) ships **prebuilt** in
`app/src/main/jniLibs/<abi>/` — do not expect a normal build to compile FFmpeg from source. Regenerating
it is a deliberate, manual process described in `BUILDING.md`; only do it if asked to change the decoder
set or bump FFmpeg/Media3 versions.

### ARM-only

`abiFilters` is `arm64-v8a` + `armeabi-v7a` only — no x86/x86_64, by policy (every real target is ARM;
emulators need an ARM system image).

### Media3 / FFmpeg build graph

Media3 is consumed as **published Google Maven artifacts** (`androidx.media3:*`, version pinned as
`media3` in `gradle/libs.versions.toml`). The one module Google never publishes — the FFmpeg audio
decoder (`media3-decoder-ffmpeg`) — is checked in as a prebuilt AAR under `external/prebuilt/`, built
once from the `external/media3` submodule **at the same media3 version** with media3's *own* Gradle
wrapper/AGP (see `BUILDING.md`). Media3 is NOT built inside this project's Gradle build: its build
system pins its own AGP/Kotlin/Gradle versions that are incompatible with ours when configured in one
build (tried both including its modules and its `includeMedia3()` composite — same wall). When bumping
media3, bump the version in the catalog, check out the matching tag in `external/media3`, rebuild the
AAR, and verify the Java glue's `native` methods still match the prebuilt `libffmpegJNI.so`.

`external/media3` and `external/ffmpeg` are git submodules and must stay pristine — don't edit files in
there; the manual FFmpeg/AAR procedures in `BUILDING.md` are the only thing that uses them.

## Architecture

### Two-screen split: phone = remote, glasses = screen

The core interaction model: the phone acts as a remote control/UI, while the actual video renders on the
external display (the glasses, presented as a secondary `Display`).

- `PlayerActivity` (`player/`) — the real player: owns the Media3 `ExoPlayer`, format/track selection,
  SBS/OU detection, subtitle handling, resume position, and orchestrates everything below. Large/central
  file (~4100 lines) — most player-facing changes touch this.
- `GlassesScreen` — the glasses' screen for the player: shows and drops the presentation, holds the film
  while the screen is away, tells a change between 2D and 3D from glasses taken off
  (`GlassesModeSwitch`), and switches the mode for a picture that needs it. It asks the player through
  `GlassesScreen.Film`.
- `ExternalPlayerPresentation` — an Android `Presentation` shown on the glasses' `Display` that hosts the
  actual `PlayerView`/video surface.
- `RemoteControlActivity` — the phone-side UI once video is playing on the glasses (play/pause/seek/etc.
  without touching the glasses' own screen).
- `PlayerLink` — where the player and the screens around it find each other. The remotes, their sheets
  and `MainActivity` see the player only as `PlayerControls`, the player sees the film's remote only as
  `PlayerRemote`. Do not add a static to an activity for this; the PC Link remote still has one, used
  by `PcLinkCast`.
- `MenuMirrorPresentation` — mirrors the phone's menu/UI onto the glasses per-eye (`SbsMirrorLayout`) so
  menus are visible in the headset, laid out to reflect phone focus.
- `PlaybackService` — foreground `MediaSession` service so playback survives backgrounding and gets
  proper system media controls/notification.
- `OuToSbsGlView` — GLSurfaceView that receives decoder output via `SurfaceTexture` and does the actual
  stereo format conversion (Over-Under → Side-by-Side) and any depth-based stereo warp, via a custom GL
  shader pipeline.

### Glasses integration (`data/glasses/`)

- `GlassesController` — USB HID glue: detects/connects to XR glasses (VID/PID list mirrored from
  wheaney/XRLinuxDriver covers most brands). The "set 2D/3D display mode" command exists for XREAL
  (`GlassesProtocol`, ported from xspace/nrealAirLinuxDriver; not for self-managed models), Rokid, the
  RayNeo models that have a HID toggle, and VITURE (`full` flavour only). `supportsRemoteSwitch()` is
  the source of truth.
- `XrealImuReader` — reads the raw gyro stream off XREAL glasses over USB HID (reverse-engineered
  packet format).
- `HeadOrientationTracker` — Mahony filter over gyro and accelerometer (quaternion state): pitch and
  roll are corrected toward gravity, yaw can still drift (magnetometer correction is off by default).
  Used for head-locked viewing and the PC Link virtual screen. Not a 6-DoF pose. The head-as-D-pad
  menu navigation in `MainActivity` works from raw gyro rates instead.
- `VitureController` — VITURE-brand glasses SDK wrapper; real implementation in `full` flavor only, no-op
  in `play` (see flavors above).

### XREAL One control (`data/glasses/XrealOne*`, `ui/glasses/`)

XREAL One-series glasses (One, One Pro, 1S) appear as a USB network adapter and serve a TCP control
port at a fixed link-local address; `XrealOneNetwork` binds the socket to that network.
`XrealOneProtocol` is the wire format (reverse-engineered, not verified on real hardware, so every
reply is validated), `XrealOneLink` the connection, `XrealOneController` the state shown by the
Glasses tab (`GlassesControlFragment`). The tab appears only when the glasses answer on that port.

### Lazy 3D — on-device 2D→3D conversion (`data/depth/`)

- `DepthModelManager` — resolves/downloads the TFLite depth model. Resolution order is bundled asset →
  cached download → fetch from a GitHub-release URL, validated by size + TFLite magic bytes,
  single-flighted. The `DepthModel` enum can hold several models, but only one (`MIDAS`) is selectable
  now, so the user gets no model choice; `V_MODEL` is kept dormant.
- `DepthEstimator` — wraps the TFLite interpreter (NNAPI/GPU delegate) for a MiDaS-family monocular
  depth model; fixed verified I/O shape, output normalized to inverse-depth 0..1.
- `DepthFrameWorker` — single-thread worker owning a `DepthEstimator`, fed via a **latest-only slot**
  (never queues stale frames — always processes the newest frame available, skipping ahead if inference
  falls behind). This is the pattern to follow for any other "keep up with real-time, drop is fine"
  pipeline stage.
- Depth output feeds `OuToSbsGlView`'s shader to warp 2D into stereo SBS in real time.

### Content sources (`data/network/`, `ui/network/`, `util/`)

Local files, DLNA/UPnP (`DlnaDiscovery`/`DlnaBrowser`), SMB (`SmbStorage`), arbitrary pasted/shared URLs,
and Share-target intents from VK/OK/Yandex Disk/etc. (`VkClubActivity`, `CloudFolderActivity`,
`WebSourceClassifier`, `VideoStreamExtractor`) which need per-service URL resolution (some behind a
Chrome-UA spoof) to extract the actual playable stream. `CloudFolderActivity` is the one screen for
shared Yandex Disk and Mail.ru Cloud links; what differs between the two is in `ui/CloudShare.kt`.

### PC Link (desktop streaming)

Shows a PC's screen in the glasses; the PC runs the companion XPlayer Link server.

- `ui/pclink/PcMirrorFragment` (PC-Mirror tab) and `ui/network/PcConnectActivity` — paired PCs,
  discovery (`PcLinkDiscovery`), manual IP, pairing with a 6-digit code (`PairingSession`,
  `PcLinkPairingClient`, `PcLinkPairingStore`).
- `data/network/PcLinkClient` — control and video connections; `PcLinkEnvelope` encrypts the control
  channel; `PcLinkInput*` sends mouse/keyboard input; `PcLinkDepth` carries the 3D settings.
- `player/PcLinkCast` — the session: link, decoder (`PcStreamDecoder`), sound (`PcAudioPlayer` with
  `PcAudioJitterBuffer`) and `PcLinkOverlay` over the picture. `PlayerActivity` owns the screens and
  lends them through `PcLinkCast.Screen`; `VirtualDesktopGlView` is the world-fixed virtual monitor;
  `PcLinkSession` exposes the session's figures to other screens.
- `ui/pclink/PcLinkRemoteActivity` — the phone as remote, touchpad and keyboard.
- The wire protocol is defined by the server's `protocol.md`; the fixtures in `app/src/test/resources/`
  are copies of its test vectors, so do not edit them alone.

### Native code

The app builds no native code of its own (no CMake/NDK step). The only native library in the tree is
the prebuilt `libffmpegJNI.so`.

## CI / release

GitHub Actions builds only on a release tag (Actions time is limited). Do not add branch, pull
request, schedule or manual triggers. There is no CI on pull requests: before a merge, run
`./gradlew testPlayDebugUnitTest :app:assemblePlayDebug` and then `./gradlew :app:lintPlayDebug`
locally.

`.github/workflows/android-release.yml` triggers on `v*` tags: downloads the VITURE SDK, runs
`:app:testFullDebugUnitTest`, builds `:app:assembleFullRelease`, and attaches the APK to the
GitHub Release. It does not touch the Play Store flavor/build — that's built and uploaded
locally.

A push whose head commit says `[skip ci]` starts nothing, a tag push included: never tag such a
commit.

Actions are pinned to commit SHAs, with the tag in a comment; update both together.
