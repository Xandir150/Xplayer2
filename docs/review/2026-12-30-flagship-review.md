# XPlayer2 Android — independent flagship engineering review

**Date:** 2026-12-30 · **Reviewed revision:** `5d600216113c99166ad14235ac4b772e2e89a538` · **Branch:** `review/openai-2026-12-30` · **App:** 1.1.5 (43), minSdk29, target36, compile37, ARM64/ARMv7.

**Decision: GO for staged review and targeted repairs; HOLD release until critical eligibility, actual device and compatibility checks.** Preserve native Media3/FFmpeg and stereo/graphics architecture; no wholesale rewrite. Primary reviewer and two independent critics examined pinned source and challenged proposed findings. This public review document describes functional behavior and safe release gates; sensitive defensive review details are kept out of public branch documentation.

No product source changes, user checkout/phone/existing AVD modifications, main branch writes, signing, release or production actions.

## Actual verification

| Check | Result |
|---|---|
| Exact pinned debug build | PASS, 49,670,291 byte APK |
| JVM unit baseline | **1,514/1,514 PASS**, 170 JUnit suites, 0 failure/error/skip |
| Android lint | PASS, 0 errors, 284 warnings |
| Instrumentation APK | PASS |
| Selected Android 10 ARM64 instrumentation | **35/35 PASS**, two groups 26 and 9, no fail/skip |
| Packaged ARM64 ELF PT_LOAD alignment | All four packaged native libraries 16 KiB |
| Debug APK ZIP alignment | `zipalign -c -P 16 4` PASS |
| Physical Android/TV/glasses/HDR, signed AAB/store artifact | Not verified |

Actual isolated exact Git checkout, cached ARM64 JDK21.0.11/SDK37, AGP9.4.0. First offline attempt failed during plugin resolution because Crashlytics Gradle marker3.0.8 was absent from cache. Bounded fetch of existing pinned dependencies allowed exact debug build, JVM tests and lint to succeed together in 2m30s; no private Firebase configuration. Instrumentation APK then built offline in 16s. No version changes or cache deletion.

Fresh disposable Android 10 (API29) ARM64 AOSP/no-GMS emulator from installed image; actual system exposed roughly 2GiB RAM despite 1.5GiB request, so not minimum-memory device proof. Explicitly targeted own local emulator; no physical phone/other existing emulator modified. Stopped own instance gracefully, retained isolated logs and evidence.

### Selected emulator runs

26/26 in 47.523s:
- Actual local synthetic H.264 320×180 15fps/AAC 30s playback reached READY; pause/seek 8s survived background/activity recreation and notification reopen.
- D-pad menu focus, compact/large Russian labels and fold geometry, PC remote layout/touch behavior, video picker compatibility.
- Five synthetic PCM spectral downmix cases AAC 5.1/7.1, AC-3, E-AC-3, DTS; AudioTrack buffer/drift test. These are NOT actual Dolby Atmos/DTS passthrough or physical speaker-chain tests.

9/9 in 23.11s:
- Synthetic loopback HEVC casting picture/remote control, reconnect same session, mute persistence, audio restored after exiting PC Link.
- 3D notification, phone remote controls movie, simulated secondary display 2D↔3D switch, rotation, preventing unrelated TV display taking glasses session.

Not full instrumentation suite, no real desktop host interop, actual GPU/NNAPI/USB or device codec-limit/HDR/battery proof.

## Prioritized findings and verified distinctions

P1 = correctness/release gate candidate; P2 = targeted life-cycle/performance/correctness; P3 = measured research. Source evidence is pinned to above revision. No real-device crash, hardware defect or security incident is inferred solely from static analysis.

### A01 · P1 · Source-confirmed: same-media seek retains previous Lazy3D depth

`app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt:3838–3841,3959,4249–4287`; `OuToSbsGlView.kt:944–953,1412–1422,1502–1503`. Ordinary seek path does not consistently advance timeline ownership; temporal reset occurs on depth resume/lifecycle rather than media discontinuity. Old texture and inference can still be accepted after seek. Both Android and iOS primary + quality critic identified equivalent class. Existing source-change issue from prior review fixed; this is separate same-source gap.

**Fix:** explicit real discontinuity generation (seek/reprepare/track or rendition change as appropriate), fence old pending GL/result, reset temporal after owned first post-seek frame, zero-disparity until valid current result. Preserve intentional reduced cadence/static/thermal behavior and don't reset each frame. Synthetic same-range opposite-scene local clip; seek forward/backward, while paused, delayed inference and resume. `DepthFrameWorkerTest.kt` fake deferred inference offers existing seam. Real visual discomfort not yet observed.

### A02 · P1 · Reproduced target/budget mismatch on weak devices, not an observed OOM

`player/NetworkBuffer.kt:17–22,49–53`, `NetworkPlayback.kt:19–35`; existing `NetworkBufferTest.kt:16–18` codifies floor.

Actual compiled exact class probe with 128MiB heap,1GiB RAM produces 137.5MiB target (also 192/256/512MiB heap cases hit floor). Critic challenge against exact [Media3 1.11.0 DefaultLoadControl](https://raw.githubusercontent.com/androidx/media/1.11.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultLoadControl.java) and [DefaultAllocator](https://raw.githubusercontent.com/androidx/media/1.11.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/upstream/DefaultAllocator.java): memory allocated lazily, not preallocated or guaranteed global ceiling. At high bitrate target may be approached; low bitrate may use only time-based buffering. Heap and graphics/native/model overhead separate. The floor defeats the weak-device heuristic, but no actual OOM/battery regression was measured. Manifest largeHeap is device-dependent.

**Fix candidate:** cap low-tier target using measured available Java headroom/margin, preserve higher-capacity behavior and startup/rebuffer policy. No blanket shrink or always-time-priority toggle. A/B same local synthetic network/bitrate/stall scenarios on weak real 1–2GiB TV/phone including high bitrate, measure allocator active/unused bytes, Java/native/graphics/PSS, startup/seek p50/p95, rebuffer count/time, drop and depth off/on. Accept only bounded resources with equal or improved playback.

### A03 · P1 · Defensive media-opening and request boundaries (private detailed review)

Verify intended media-request provenance, redirect handling, compatibility with ordinary public and supported service URLs, and trusted restoration versus freshly received shared media. Test authenticated and unauthenticated paths with synthetic local fixtures, no real accounts or credentials; preserve supported restore without granting inappropriate metadata trust. Review private findings with maintainer and fix in isolated order. Do not publish implementation-sensitive details in this public document or claim a real user incident.

### A04 · P1 · Model-update integrity/availability contract (private detailed review)

Android/iOS currently implement different deliberate availability/integrity policies. Independently verify release publication consistency; retain last-known-good accepted model, bounded retry, explicit first-download/absent-metadata behavior, and verify before activation. Preserve offline/no-GMS and optional accelerator fallback. Test mismatch/transient/rollback against locally generated harmless model metadata and fixtures. Do not silently break existing tested availability policy or publish detailed defensive analysis here.

### A05 · P2 · Source-confirmed: repeated depth inference failure can retain stale result

`DepthEstimator.kt:271–277`, `DepthFrameWorker.kt:150–157`, `PlayerActivity.kt:4254–4287`. Null inference leaves latest map; paced timer remains active, no bounded failure/recovery state. Critic: intentional thermal freeze can be useful for static frame, so distinguish moving input and owed inference, and don't disable on one failure. PC Link zero-disparity overdue inference policy useful precedent. Fake repeated failures and valid recovery, source/seek ownership and thermal-reduced fallback, no resource churn.

### A06 · P2 · Source-confirmed conditional PC Link audio ownership

`player/PcLinkCast.kt:643–652` old asynchronous player error callback checks active state but can release current replacement player; `PcAudioPlayer.kt:214–225` partial write/route exception behavior also merits controlled hardware tests. No occurrence in passing selected emulator reconnect. Guard exact owner/generation, mock old error after new player installed; ensure normal shutdown does not falsely indicate errors. Preserve mute, video session and current supported fixed audio-wire format.

### A07 · P2 · Reproduced pure HDR classification, physical output gate

`player/HdrToneMap.kt:24–29`. Exact compiled method decoder transfer SDR3 plus film PQ6 returns PQ. Test confirmed branch, not actual double tone-mapping on physical output. Confirm real decoder transfer reporting semantics when tone-mapped, source metadata/range and actual panel path before changing rule. Explicit known SDR output may need precedence, unknown decoder metadata may legitimately fall back to film HDR. Real SDR/HDR10/HLG color ramps and panel output; no blanket HDR claim.

### A08 · P2 · Source-confirmed conditional poster lifetime

`data/PosterStore.kt:71–85,114–120` checks wanted before blocking retrieval, late result can write after deletion, orphan persists until prune. Fence completion with exact current ownership and atomic write/delete; deferred synthetic lookup/remove check. Keep normal caching.

### A09 · P2 · Source-confirmed: case-sensitive source identity

`data/network/WebSourceStore.kt:25–29,35–37,69`. Lowercasing full URL and stripping trailing slash can collapse logically distinct case-sensitive paths/query components. Normalize only defined scheme/host and service-specific stable semantics; preserve path/query case and migration; fixture two distinct routes and remove one. No real credentials or remote services.

### A10 · P2 · Conditional: legacy FTP seeking without restart offset

`data/network/FtpClient.kt:78–82,94–102,120`. Fallback may read/discard whole prefix with no aggregate limit, potentially slow on large movies. Individual read deadline is not total seek deadline. Preserve sequential old-server playback, controlled limit or visible explicit slow-seek decision; synthetic local fixture rejecting REST and normal REST/timeout/seek. No live FTP test.

### Conditional PC Link device/compatibility gates

- Client independent MediaCodec max width/height/fps (`PcLinkClient.kt:2338–2370`), server negotiates independently and encoder-only fallback; client config returned size (`PcLinkCast.kt:886–900,1025–1030`) and original codec vector remain. Test actual supported combinations/low-resource decoder fallback on physical device; do not report known device failure without evidence.
- Input/readiness separate first renderable picture vs generic transport liveness. Audio/accepted video preamble can count live intentionally. Test reconnect audio-first/delayed new video before changing input gate; static desktop remains usable after first frame.
- Fixed negotiated 48 kHz stereo PC Link audio intentional; protocol permits server ignoring later reoffer for already-negotiated format, not current P1. Conditional initial absent→late compatible recovery, physical route and OS resampling. Don't break existing protocol.
- Actual core capability grant changes are latent future gate: current server core capability stable, only head field changes, both mobile parsers ignore it. Synthetic equal/revoke/replace and held input cleanup if future dynamic negotiation introduced; no claim shipped stuck-input.

## Previous 14 December review reconciliation

Prior `docs/review/README.md` report referred to 1.1.2b3 `b8304036d081360c2cfc9632e996057adcd38fa0`, not current source. Avoid duplicate stale findings.

| Old item | Current pinned disposition |
|---|---|
| 01 premature SBS/OU detection | Fixed in source, manual vs auto selection (PlayerActivity 3174–81,3330–66). |
| 02 Lazy3D failure blocks explicit stereo selection | Fixed explicit StereoChoice (3596–3672), remote (1168). |
| 03 conversion persists into next file | Fixed source ownership/stopLazy3d (1005–1012,4132–4226); A01 same-source separate. |
| 04 missing binocular layouts | Fixed PC/VK/cloud SbsMirrorLayout and pairing Sbs3dDialog. |
| 05 missing document picker | Fixed preflight/catch FilesFragment141–208; selected instrumentation passed. |
| 06 primary 32:9 without HID | Fixed in source GlassesPresence105–132, PcMirrorFragment292–306; real devices required. |
| 07 narrow remote | Fixed adaptive TransportLayout20–46/48dp action row; compact selected test passed. |
| 08 fold source/browser | Fixed in source MainActivity139/FoldBrowserLayout; actual Fold device gate. |
| 09 small controls/hidden actions | Substantially fixed 48dp/visible back,3D,More; some 44dp PC/URL remains; accessibility/font scaling gate. |
| 10 D-pad focus | Fixed MainActivity452–463/TvFocus52–77, selected test passed. |
| 11 source row focus/tap | Fixed touchfocus/adapter; selected test passed. |
| 12 folder navigation state | Fixed FolderNavigation41–59 commit only success. |
| 13 direct picture mode | Fixed direct playerView.pictureMode (3507–10), selected test passed. |
| 14 progress | Fixed PlaybackProgress.from/RecentStore96–107/read migration. |
| 15 failure handling | Fixed retry/error path (1962–2008), selected test passed. |
| 16 async title ownership | Fixed generation/URI and provider finally (3535–3569,MediaTitle22–41). |
| 17 raw URL logging | Original issue fixed; new telemetry/release-artifact declaration separate. |
| 18 empty history/startup | Fixed empty Recent and unmetered model startup, actual first startup physical gate. |

Source fixes and selected instrumented proof distinguished. No old issue reopened solely because prior report exists.

## Performance and dependency decisions

- **Media3 1.11.2 stable candidate**. Official [upstream release notes](https://github.com/androidx/media/blob/release/RELEASENOTES.md) show Dec15 offloaded consecutive audio timestamp fixes, prior 1.11.1 Sep10 secondary renderer prewarming stall and surface ownership after seek fixes; directly relevant. Current exact 1.11.0 matched FFmpeg extension AAR/JNI must be rebuilt and compared in a standalone candidate, no untested version bump. 1.12 prerelease allocation optimization not accepted as actual memory gain; wait for stable/verify corpus.
- LiteRT fallback retain CPU/GPU/no-GMS and ARM support. No blanket toolchain, engine or language rewrite. Profile readback `OuToSbsGlView.kt:1080–1131` synchronous 256×256 snapshot ≈256KiB/capture, ~7.5MiB/s at 30 captures/s, plus array/flip/inference; calculation, not measured bottleneck. Perfetto GL fence/alloc/GC and PSS before bounded two-slot ownership/pool; preserve ES2 fallback, no blanket PBO/ES3 mandate.
- Native alignment: all four **packaged ARM64** libraries (FFmpeg, DataStore, TFLite CPU/GPU) PT_LOAD0x4000 verified in debug, ZIP align PASS. ARMv7 FFmpeg/DataStore0x4000, TFLite CPU/GPU0x1000; this does not establish Play ARM64 failure. Six Aligned16KB warnings exactly repeated excluded x86_64 transitive LiteRT1.0.1 .so, absent from built APK; do not misstate all libs/ABIs. Signed release/AAB separately validate actual packed libraries and device install.
- Lint 284 warnings: UseKtx93, UnusedAttribute27, UnusedResources19, InlinedApi14, GradleDependency14, ObsoleteSdkInt11, DiscouragedApi10, HardcodedText8, UseTomlInstead7, NewerVersionAvailable6, Aligned16KB6, InflateParams5 and others. InlinedApi mostly guarded AppExitInfo/constants/cutout; actual selected API29 startup passed. Triage, don't suppress or blindly bump. Debug source uses no private Firebase config; actual release telemetry/privacy/Data safety and crash config must match shipped AAB. No full security/advisory clearance.

## Release/device acceptance plan

1. Target high-priority A01–04 with one logical change each after baseline reproduction, candidate pass and prior focused tests; remaining A05–10 with evidence before speculative changes. Re-run all 1514 prior baseline plus added tests, selected/full safe instrumentation and lint.
2. Android10 API29/no-GMS and latest supported builds; real weak ARMv7/ARM64 phone or TV box, Fold and actual XREAL Air2 Pro/Beam, supported One/other glasses. Primary/external display HDMI/DP/USB hotplug, media keys, D-pad/focus, font 130–150%, fold orientation, sleep/wake, network loss and physical detach. Sim tests do not prove hardware decoder, NNAPI/GPU driver, USB, TV SoC or battery.
3. Local synthetic H.264/HEVC/AV1 supported/unsupported, 2D/SBS/OU, SRT/ASS/PGS local/embedded, SDR/HDR10/HLG actual panel, PCM/surround downmix vs passthrough/Atmos actual receiver, BT/USB audio routes. Same known test fixtures and accurate format claims. No personal media.
4. PC Link actual older/current phone and PC hosts; synthetic loopback passed, real network quality packet loss/reorder/reconnect/format changes, mute/route/same-session and decoder caps, manual display, first renderable picture; verify old clients continue before new approvals. Shared golden protocol vectors exact 7 all 3 repos, Android UDP/eye also match server; do not unilaterally change contracts.
5. Measure p50/p95 first frame, seek, drop/rebuffer, Java/native/PSS/graphics, thermal/battery at depth off/on, source/seek/route changes and ≥30min soak. Re-evaluate A02/readback before accepting memory optimizations. No measured FPS/power gains yet.
6. Check actual signed APK/AAB and install on supported devices, all packaged libraries/16KiB, Data safety/manifest/permissions/telemetry and store declarations. Current debug test not a store artifact. No force-update; no release until owner accepts gates.

**Verdict:** Strong Android baseline and meaningful API29 verification. Prior review fixes retained. Review branch contains this report only; product changes and release are a separate stage.
