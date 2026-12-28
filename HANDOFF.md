# A.I.M. Recorder (`aim-recorder`) — Engineering Handoff

> **Updated:** 2026-12-28T14:30:00-05:00
> **Updated by:** Antigravity (`f1fc5baf-f0f2-4a4b-a286-69c4b2c3230d`)
> **Current Baseline:** **`v0.4.0`** (`35c1f5a` on `BrianV1981/aim-recorder` `main`, `53/53` pure-JVM unit tests green, `0` Kotlin warnings, GitHub Actions CI green on Run `52368641053`, installed & live-verified on Brian's Galaxy S23 `RFCW21FWELN`)
> **Priority Mission:** Execute **Issue #2 (`v0.5.0`: Field Evidence & Studio Pro)** of the codified S-Class Sovereign Recorder Roadmap (**Issues #2 → #5**) — **and perform a mandatory `/aim-handoff` immediately after completing each phase/issue**
> **Operator:** Brian (`@BrianV1981`)

---

## 0. COMPLETED WORK (DO NOT REVISIT)
| Session / Version | Work | Status |
|---|---|---|
| `0b42fcf7` (`0c03891`) | Scaffolded `C:\Users\kingb\aim-recorder` with clean non-contributor J.O.S.H.U.A. OS (`v1.8.0` shared MCP engine), MIT `LICENSE`, personalized `AGENTS.md`, locked default codec **`AAC-LC .m4a @ 48 kbps`**, initial `memory-wiki/` & LanceDB index, and A-Mail registration | ✅ RESOLVED |
| `3b2dd157` / `v0.1.0` (`2c4f57c`) | Published public `BrianV1981/aim-recorder`; scaffolded Android Kotlin/Compose (`compileSdk=36`, `minSdk=24`, JVM 17, pinned `fragment-ktx:1.8.6`, zero Play Services/ads) + pure-JVM DSP (`BiquadHighPassFilter`, `AdaptiveAgcProcessor`, `SoftClipLimiter`, `AudioDspPipeline`), `RecordingRulesEngine`, `SidecarMetadataModels`, and `AudioCalibrationEngine` (`27/27` tests) | ✅ RESOLVED |
| `3b2dd157` / `v0.2.0` (`dd149ab`) | Shipped `AimCallListenerService` (`TYPE_WINDOW_STATE_CHANGED`, `canRetrieveWindowContent=false`), `TelephonyCallMonitor` (`TelephonyCallback` API 31+ / fallback), `RecordingForegroundService` (`microphone` with Pause/+Mark/Stop notification), hardware `AacM4aEncoder` (`48 kbps / 32 kHz`), atomic storage + `AimBackupHandshake`; live verified on Galaxy S23 (`dev-phone`) | ✅ RESOLVED |
| `3b2dd157` / `v0.3.0` (`30abf5c`) | Built 4-tab Emerald Matrix V4 UI (`Feed \| Studio \| Calibrate \| Settings`), Recordings Feed with seekable player/bookmark jumps/inline notes, Voice Memo Studio + `FieldMemoTileService` Quick Settings Tile, live 10s Audio Calibration Wizard, `VoipCallDetector`, post-hangup `CallLog` caller-ID enrichment, and `docs/USER_GUIDE.md` + offline User Guide | ✅ RESOLVED |
| `3b2dd157` / Ecosystem Sync | Coordinated via A-Mail with `aim-mobile-backup v0.5.4 → v0.5.8` (`9e34b6c`, `6632236`, live on S23) & `aim-calendar` (`ecc019d`, Issue #44, live `:8765/:8766`). Live A/B proved memos ranked #1 (`-27.9 dB`) and normalized cellular `.m4a` beat TalkerACR (`369` vs `327` and `41` vs `36` diarized words) | ✅ RESOLVED |
| `3b2dd157` / `v0.3.1`–`v0.3.4` (`d27723f`, `a2c8fbb`, `6e9537f`, `839e2ba`, `e28e9d1`) | Unified 6 canonical `aim-grammar` themes + `AimMatrixScramble` + Sovereign Hero + Buy Me a Coffee (`v0.3.1`), added GitHub Actions CI (`a2c8fbb`, Run `52357137085` green), added dedicated `-18 LUFS` Cellular/VoIP AGC (`+28 dB`, `-64 dB` gate, `3 ms/180 ms`, `0.89` ceiling) + 3s post-hangup caller-ID (`v0.3.2`), wired press-any-button Matrix scramble (`v0.3.3`), fixed `Save` button wrapping + added inline Bookmark Edit/Nudge/Remove controls (`v0.3.4`, `42/42` tests, `0` warnings, live on S23), and synced `aim-mobile-backup v0.5.8` to 100% tactile UI parity | ✅ RESOLVED |
| `3b2dd157` / S-Class Roadmap (`4e0071c`, `443c243`) | Published Competitive Paywall Audit & Sovereign Moat Blueprint (`memory-wiki/pages/competitive_moat_blueprint.md`) and opened codified GitHub Issues **#1 (`v0.4.0`) → #5 (`v1.0.0`)** on `BrianV1981/aim-recorder` | ✅ RESOLVED |
| `f1fc5baf` / `v0.4.0` (`8f51bcd`, `35c1f5a`) | Closed **Issue #1** — shipped pure-JVM `PreRollRingBuffer` (`30s/60s/180s` circular PCM-16 RAM buffer + live flush & call preemption), `ShakeToMarkDetector` (`Sensitive/Balanced/Firm` + `1.8s` debounce + `45 ms` haptic pulse), `1×1` & `4×1` 6-theme Home Screen Widgets (`AimRecorderWidgetProvider`), Public Automation Intent API (`AutomationIntentContract` / `AutomationIntentReceiver` + Tasker/MacroDroid/Android Auto recipes in `docs/USER_GUIDE.md`); `53/53` tests, `0` warnings, CI green (`52368641053`), live E2E verified on S23 (`RFCW21FWELN`) | ✅ RESOLVED |

---

## 1. PROJECT IDENTITY
**A.I.M. Recorder** (`https://github.com/BrianV1981/aim-recorder`, `C:\Users\kingb\aim-recorder`, package `com.aim.recorder`, MIT License) is a sovereign, zero-ad, zero-paywall, single-APK Android 14/15 **Call, VoIP, and Field Voice Memo Recorder** built in 100% Kotlin + Jetpack Compose using the unified 6-theme `aim-grammar` / Emerald Matrix V4 design system with press-any-button Matrix letter scramble.

- **Locked Default Codec:** **`AAC-LC (.m4a, 48 kbps, 32 kHz mono)`** with split DSP profiles:
  - **Cellular / VoIP Calls:** `-18 LUFS` target, `+28 dB` max AGC (`14..34 dB`), `-64 dBFS` noise gate, `3 ms` attack / `180 ms` release, `0.89` limiter ceiling.
  - **Field Voice Memos:** Crisp studio profile (`+14 dB` max AGC, `-48 dBFS` gate — untouched #1 winner).
- **Canonical Storage:** `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/<stem>.json` (Schema `v2.0` + TalkerACR aliases) → instant broadcast `com.aim.recorder.ACTION_RECORDING_FINALIZED` to `com.aim.mobilebackup` (`v0.5.8` live on S23) → `aim-calendar` (`ecc019d`, `:8765` / `:8766`).

### Your Knowledge Base
- `C:\Users\kingb\aim-recorder\memory-wiki\index.md`
- `C:\Users\kingb\aim-recorder\memory-wiki\pages\competitive_moat_blueprint.md`
- `C:\Users\kingb\aim-recorder\memory-wiki\pages\architecture_and_build_plan.md`
- `C:\Users\kingb\aim-recorder\memory-wiki\pages\apple_ios_and_ecosystem_strategy.md`
- `C:\Users\kingb\aim-recorder\AGENTS.md`
- `C:\Users\kingb\aim-recorder\docs\USER_GUIDE.md`

---

## 2. YOUR MISSION: EXECUTE S-CLASS ROADMAP ONE PHASE AT A TIME (WITH MANDATORY `/aim-handoff` AFTER EVERY PHASE)

> **⚠️ MANDATORY RELAY RULE (Operator Directive `2026-12-28`):**
> **After finishing EACH phase / GitHub Issue (`#1 → v0.4.0`, `#2 → v0.5.0`, `#3 → v0.6.0`, `#4 → v0.7.0`, `#5 → v1.0.0`) — once tests pass, worktree is promoted to `main`, APK is verified on `dev-phone` (when connected), and the GitHub Issue is closed — you MUST immediately perform a full `/aim-handoff` (update `memory-wiki/` + `HANDOFF.md`, seal blackbox vault, commit & push directly to `origin/main`) before handing off to a fresh session for the next phase.** Do NOT chain multiple phases in one bloated context window without executing `/aim-handoff` at the end of each phase.

### Execution Queue (in order — 1 phase per session → `/aim-handoff`)

#### 1️⃣ Issue #2 (`v0.5.0`) — Field Evidence & Studio Pro (NEXT UP)
- **GitHub Issue:** https://github.com/BrianV1981/aim-recorder/issues/2
- **Problem:** Field contractors, journalists, and studio power users currently lack geotagged `.props` sidecars, timestamped job-site photo attachments linked to bookmarks, dead-air Silence Skipping VAD for long walkthroughs/lectures, explicit USB-C/Bluetooth external mic selection, and optional Opus/FLAC codecs (all paywalled across Cube ACR, Easy Voice Recorder Pro, Hi-Q MP3, and Voice Record Pro).
- **Fix:** Inside `.\aim.ps1 fix 2`:
  1. **Opt-In GPS Geotagging (Schema `v2.1`):** Backwards-compatible `location: {lat, lon, accuracy_m, label}` captured strictly one-shot at recording start (zero background GPS tracking when idle; opt-in toggle in Settings → Capture).
  2. **Timestamped Bookmark Photo Evidence Attachments:** Capture/attach photos mid-memo or in Feed stored atomically in `.props/media/<stem>_<offset_ms>.jpg` and linked in `bookmarks[].attachment`; coordinate via A-Mail with `aim-mobile-backup` and `aim-calendar` so `.props/media/*.jpg` ships in Delta ZIP and embeds into Daily Notes.
  3. **Pure-JVM Silence Skipping (`SilenceSkipVadProcessor.kt`):** Optional RMS dB VAD with configurable threshold, hangover tail, and pre-speech lead-in buffer so long memos/lectures trim dead air without clipping word onsets.
  4. **External USB-C / Bluetooth Mic Routing & Multi-Codec Pro Modes:** Explicit `AudioDeviceInfo` input selector (`Built-in Mic`, `USB-C External Mic`, `Bluetooth HFP Mic` for field memos) + optional `OpusOggEncoder` (`.ogg @ 24 kbps`) and lossless `FlacEncoder` (`.flac`) alongside the locked default `AAC-LC (.m4a @ 48 kbps)`.
  5. Bump to `v0.5.0` (including `SidecarMetadataV2.RECORDER_VERSION`!), verify 0 warnings & CI green, promote, close Issue #2, install & live-verify on S23 (`RFCW21FWELN`), and **execute `/aim-handoff`**.
- **Key files:** `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\storage\SidecarMetadataModels.kt`, `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\dsp\`, `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\codec\`, `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\capture\RecordingForegroundService.kt`, `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\ui\screens\`

#### 2️⃣ Issue #3 (`v0.6.0`) — Zero-Trust Privacy Vault & Cryptographic Provenance
- **GitHub Issue:** https://github.com/BrianV1981/aim-recorder/issues/3
- Local `BiometricPrompt` App & Per-Recording Private Vault Lock (keep `fragment-ktx:1.8.6` pinned!), tamper-evident `ProvenanceChainLedger` (`prev_sha256`), and optional standalone `SyncDestination` export (WebDAV / S3 + AES-256-GCM). Finish → **execute `/aim-handoff`**.

#### 3️⃣ Issue #4 (`v0.7.0`) — Wear OS Companion (`com.aim.recorder.wear`)
- **GitHub Issue:** https://github.com/BrianV1981/aim-recorder/issues/4
- Multi-module `:wear` companion for Galaxy Watch & Pixel Watch: offline wrist memo recorder + Wear Tile + live phone-call Pause/+Mark/Stop wrist remote synced via Wear DataLayer. Finish → **execute `/aim-handoff`**.

#### 4️⃣ Issue #5 (`v1.0.0`) — Sovereign Public Launch
- **GitHub Issue:** https://github.com/BrianV1981/aim-recorder/issues/5
- Reproducible signed Release APK workflow + `SHA256SUMS`, Obtainium & F-Droid `fastlane` metadata, and published Whisper/Pyannote benchmark suite (`docs/BENCHMARKS.md`). Finish → **execute `/aim-handoff`**.

---

## 3. DETAILED ANALYSIS / BREAKDOWN (FOR NEXT PHASE: ISSUE #2 `v0.5.0`)
1. **Schema `v2.1` Opt-In Geotagging & Bookmark Photo Attachments (`SidecarMetadataModels.kt`):**
   - Keep `schemaVersion` backwards-compatible (`v2.0` readers already use `ignoreUnknownKeys = true`); add nullable `location: RecordingLocation? = null` (`lat`, `lon`, `accuracyM`, `label`) on `SidecarMetadataV2` and nullable `attachment: String? = null` (relative path like `.props/media/<stem>_<offset_ms>.jpg`) on `RecordingBookmark`.
   - Use Android's native `LocationManager` (`ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION`, zero Google Play Services `FusedLocationProvider`!) strictly one-shot (`getCurrentLocation` on API 30+ / `getLastKnownLocation` fallback) ONLY when the opt-in setting is enabled and a recording starts.
   - For bookmark photos, use `ActivityResultContracts.TakePicture` (via `FileProvider` temp file) or `PickVisualMedia`, resize/compress cleanly to JPEG (`<= 1600px`, quality 85), and save atomically into `.props/media/<stem>_<offset_ms>.jpg`.
2. **Pure-JVM Silence Skipping VAD (`SilenceSkipVadProcessor.kt`):**
   - Pure-JVM frame classifier (`zero android.* imports`) with configurable `silenceThresholdDb` (default `-44 dBFS`), `hangoverMs` (default `600 ms` so trailing syllables/breaths are never chopped), and a tiny `preSpeechLeadInFrames` ring (e.g., `100 ms` = 5 × 20 ms frames) so hard consonant onsets are flushed cleanly before speech resumes!
   - Expose `evaluateFrame(pcm16, length): VadDecision` returning ordered frames to encode (empty when skipping sustained silence; lead-in + current frame on speech onset; current frame during speech/hangover) plus `totalSkippedMs` telemetry for Studio UI.
3. **External USB-C / Bluetooth Mic Routing (`AudioDeviceInfo`) & Multi-Codec (`Opus` / `FLAC`):**
   - Query `AudioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)` for `TYPE_USB_DEVICE` / `TYPE_USB_HEADSET` / `TYPE_BLUETOOTH_SCO` / `TYPE_BUILTIN_MIC`, and call `audioRecord.setPreferredDevice(selectedDevice)` when capturing Field Voice Memos (with clear UI note that cellular calls remain bound to handset earpiece/speakerphone on non-root Android).
   - Implement `OpusOggEncoder` (API 29+ hardware `MediaCodec` `MIMETYPE_AUDIO_OPUS` + `MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG` @ `24 kbps / 48 kHz` or `24 kHz`, graceful fallback to AAC-LC on API < 29) and pure-JVM/hardware `FlacEncoder` (`.flac` lossless via `MediaCodec` `MIMETYPE_AUDIO_FLAC` or clean PCM-in-FLAC/WAV framing, keeping `AAC-LC .m4a @ 48 kbps` as the locked default!).
4. **Ecosystem Coordination (`aim-mobile-backup` & `aim-calendar`):**
   - After designing the `.props/media/*.jpg` layout, check whether `aim-mobile-backup` already walks `.props/` recursively or needs a quick A-Mail heads-up so bookmark photos travel in Delta ZIP into `aim-calendar` Daily Notes.

---

## 4. IMPLEMENTATION STRATEGY
1. **Strict 1-Phase Relay Cadence:** Work one GitHub Issue per worktree (`.\aim.ps1 fix <issue_number>`), prove every pure-JVM module with unit tests (`0` failures, `0` Kotlin warnings), copy the versioned APK to root `app/build/outputs/apk/debug/`, stop Gradle daemon (`.\gradlew.bat --stop`), promote (`..\..\aim.ps1 promote`), close the GitHub Issue with commit SHA & CI run link, install onto Brian's S23 (`RFCW21FWELN`) if connected, and **immediately execute `/aim-handoff`** so the next phase begins with a fresh context window.
2. **Pure-JVM TDD First:** Keep all DSP, ring buffer, accelerometer math, VAD, provenance ledger, and sidecar logic 100% pure JVM (`zero android.* imports`).
3. **Zero-Regression Visual Discipline:** Use `AimMatrixButton`, `AimMatrixOutlinedButton`, `AimMatrixChip`, and `LocalMatrixScramblePulse` for every new UI control so press-any-button Matrix scramble and single-line no-wrap protection stay uniform across the entire app.

---

## 5. THE CRITICAL TRAPS & WARNINGS
> **⚠️ EPISTEMIC / OPERATIONAL WARNINGS**
> 1. **WIRELESS ADB ON WINDOWS 11 (`dev-phone` ONLY):** Always run `$env:ADB_MDNS_OPENSCREEN = "1"; & $adb start-server; Start-Sleep -Seconds 3` in the same PowerShell invocation and **assert `ro.serialno == "RFCW21FWELN"`**. **NEVER** touch `prod-primary` (`RFCW20HDZ9W`, Brian's wife's S23).
> 2. **NEVER OVERWRITE `enabled_accessibility_services`:** Always read existing services and **append** `:com.aim.recorder/.capture.AimCallListenerService` (preserving `com.talker.acr.helper/...` if present).
> 3. **WINDOWS WORKTREE, GRADLE & POWERSHELL TRAPS:** Always set `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"`, stop Gradle daemon (`.\gradlew.bat --stop`) before `..\..\aim.ps1 promote`, stage files surgically (never `git add .`), never invoke bare `python3` on Windows (`rc=9009` — use `.\aim.ps1`), and never put `/*` inside Kotlin KDoc.
> 4. **KEEP `androidx.fragment:fragment-ktx:1.8.6` PINNED:** Required so `androidx.biometric:biometric:1.1.0` (Issue #3) never crashes Compose `rememberLauncherForActivityResult` with 32-bit `requestCode` errors.
> 5. **NO-WRAP BUTTONS & SINGLE-LINE PILLS:** Always use `AimMatrixButton` / `AimMatrixOutlinedButton` (`softWrap = false`) and give sibling `Row` text `Modifier.weight(1f)` + `maxLines = 1, overflow = TextOverflow.Ellipsis`.
> 6. **A-MAIL CLI QUOTING ON WINDOWS:** Always pass `--body-file <path>` to `aim-mail send` / `aim-mail reply` when body text contains quotes; omit `--wake` when messaging Windows `agy-desktop-sidecar` peers, and run `wsl bash -lc "amail pulse --agent <target> --json"` when waking WSL2 `tmux` peers (`aim-calendar`, `aim-joshua`).
> 7. **BUMP ALL 4 VERSION STRINGS ON EVERY RELEASE:** Remember to update `app/build.gradle.kts` (`versionCode` + `versionName`), `MainActivity.kt` top pill, `SettingsScreen.kt` Coffee card, AND `SidecarMetadataV2.RECORDER_VERSION` in `SidecarMetadataModels.kt`!
> 8. **ADB SHELL BROADCAST QUOTING IN POWERSHELL:** Wrap the entire `am broadcast ...` command inside a single quoted string (`& $adb -s $target shell "am broadcast ..."`) so PowerShell does not split multi-word `--es` extras into bogus package tokens.

---

## 6. KEY PATHS
- **Project Root:** `C:\Users\kingb\aim-recorder`
- **Constitution & Launcher:** `C:\Users\kingb\aim-recorder\AGENTS.md`, `C:\Users\kingb\aim-recorder\aim.ps1`
- **Memory Wiki:** `C:\Users\kingb\aim-recorder\memory-wiki\index.md`, `C:\Users\kingb\aim-recorder\memory-wiki\log.md`, `C:\Users\kingb\aim-recorder\memory-wiki\pages\competitive_moat_blueprint.md`
- **User Guide & CI:** `C:\Users\kingb\aim-recorder\docs\USER_GUIDE.md`, `C:\Users\kingb\aim-recorder\.github\workflows\ci.yml`
- **Latest Staged APK:** `C:\Users\kingb\aim-recorder\app\build\outputs\apk\debug\aim-recorder-v0.4.0-debug.apk`
- **Core Sources:** `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\` (`dsp/`, `capture/`, `codec/`, `storage/`, `calibration/`, `ui/`)
- **Sibling Repos:** `C:\Users\kingb\aim-mobile-backup` (`v0.5.8` @ `6632236`), `aim-calendar` (WSL2 `~/aim-calendar`, `ecc019d`, `:8765/:8766`)

---

## 7. THE FULL PICTURE / WHAT COMES AFTER
- Once Issues **#1 (`v0.4.0`) → #5 (`v1.0.0`)** ship, `aim-recorder` will unify every paywalled feature across Cube ACR, Talker ACR Plus, Easy Voice Recorder Pro, Hi-Q MP3, Voice Record Pro, Flashback/Life Recorder, and Wave AI Wear OS into a single MIT-licensed APK backed by infinite local Whisper `large-v3` + Pyannote diarization (`aim-calendar`) and instant delta backup (`aim-mobile-backup`).
- Post-`v1.0.0` expansion path: optional iOS companion (`aim-recorder-ios` field memo + iOS 18.1 call export) documented in `memory-wiki/pages/apple_ios_and_ecosystem_strategy.md`.

---

## 8. OPERATOR PREFERENCES
- **Direct, concise, zero fluff.** End every response with the mandatory `🔊` Spoken Summary block (`AGENTS.md` §1).
- **Mandatory Per-Phase `/aim-handoff`:** Complete one roadmap phase/issue at a time, then immediately execute `/aim-handoff` before moving to the next phase.
- **YOLO Restraint Mandate:** Answer Inquiries and STOP; never mutate code or send A-Mail unprompted.
- **Sovereignty & Zero Play Services:** Zero ads, zero trackers, zero Play Services, zero silent auto-deletes, MIT open source, unified 6-theme `aim-grammar` + Matrix button scramble across `aim-recorder` and `aim-mobile-backup`.

---

## 9. IMMEDIATE NEXT STEPS
1. Run `.\aim.ps1 doctor`, `git status -sb`, `gh issue list --repo BrianV1981/aim-recorder --state open`, and `aim-mail check aim-recorder --json`.
2. Read `C:\Users\kingb\aim-recorder\memory-wiki\pages\competitive_moat_blueprint.md` and `gh issue view 2 --repo BrianV1981/aim-recorder`.
3. Confirm with Operator Brian whether to immediately spawn `.\aim.ps1 fix 2` to build **Issue #2 (`v0.5.0` — Opt-In Geotagging, Timestamped Bookmark Photo Evidence Attachments, Pure-JVM Silence Skipping VAD, External USB-C/BT Mic Routing & Multi-Codec Opus/FLAC)**, and remember to run **`/aim-handoff`** immediately after completing and promoting `v0.5.0`!
