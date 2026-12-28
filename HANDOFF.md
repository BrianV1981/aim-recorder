# A.I.M. Recorder (`aim-recorder`) — Engineering Handoff

> **Updated:** 2026-12-28T13:55:00-05:00
> **Updated by:** Antigravity (`3b2dd157-18b2-4fbb-b81f-a426ca91adc8`)
> **Current Baseline:** **`v0.3.4`** (`e28e9d1` on `BrianV1981/aim-recorder` `main`, `42/42` pure-JVM unit tests green, `0` Kotlin warnings, GitHub Actions CI green on Run `52357137085`, installed live on Brian's Galaxy S23 `RFCW21FWELN`)
> **Priority Mission:** Execute the codified **S-Class Sovereign Recorder Roadmap** — GitHub Issues **#1 (`v0.4.0`) → #2 (`v0.5.0`) → #3 (`v0.6.0`) → #4 (`v0.7.0`) → #5 (`v1.0.0`)**
> **Operator:** Brian (`@BrianV1981`)

---

## 0. COMPLETED WORK (DO NOT REVISIT)
| Version / SHA | Work | Status |
|---|---|---|
| `v0.1.0` (`2c4f57c`) | Published public `BrianV1981/aim-recorder`; scaffolded Android Kotlin/Compose (`compileSdk=36`, `minSdk=24`, JVM 17, pinned `fragment-ktx:1.8.6`, zero Play Services/ads) + pure-JVM DSP (`BiquadHighPassFilter`, `AdaptiveAgcProcessor`, `SoftClipLimiter`, `AudioDspPipeline`), `RecordingRulesEngine`, `SidecarMetadataModels` (`AAC-LC .m4a @ 48 kbps`), and `AudioCalibrationEngine` (`27/27` tests) | ✅ RESOLVED |
| `v0.2.0` (`dd149ab`) | Shipped `AimCallListenerService` (`TYPE_WINDOW_STATE_CHANGED`, `canRetrieveWindowContent=false`), `TelephonyCallMonitor` (`TelephonyCallback` API 31+ / fallback), `RecordingForegroundService` (`microphone` with Pause/+Mark/Stop notification), hardware `AacM4aEncoder` (`48 kbps / 32 kHz`), atomic storage + `AimBackupHandshake`; live verified on Galaxy S23 (`dev-phone`) | ✅ RESOLVED |
| `v0.3.0` (`30abf5c`) | Built 4-tab Emerald Matrix V4 UI (`Feed | Studio | Calibrate | Settings`), Recordings Feed with seekable player/bookmark jumps/inline notes, Voice Memo Studio + `FieldMemoTileService` Quick Settings Tile, live 10s Audio Calibration Wizard, `VoipCallDetector`, post-hangup `CallLog` caller-ID enrichment, and `docs/USER_GUIDE.md` + offline User Guide | ✅ RESOLVED |
| Ecosystem Sync | Coordinated via A-Mail with `aim-mobile-backup v0.5.4` (`9e34b6c`, sideloaded on S23) & `aim-calendar` (`ecc019d`, Issue #44, live `:8765/:8766`). Field A/B proved memos ranked #1 (`-27.9 dB`) and normalized cellular `.m4a` beat TalkerACR (`369` vs `327` and `41` vs `36` diarized words) | ✅ RESOLVED |
| `v0.3.1`–`v0.3.4` (`d27723f`, `a2c8fbb`, `6e9537f`, `839e2ba`, `e28e9d1`) | Unified 6 canonical `aim-grammar` themes + `AimMatrixScramble` + Sovereign Hero + Buy Me a Coffee (`v0.3.1`), added GitHub Actions CI (`a2c8fbb`, Run `52357137085` green), added dedicated `-18 LUFS` Cellular/VoIP AGC (`+28 dB`, `-64 dB` gate, `3 ms/180 ms`, `0.89` ceiling) + 3s post-hangup caller-ID (`v0.3.2`), wired press-any-button Matrix scramble (`v0.3.3`), fixed `Save` button wrapping + added Bookmark Edit/Nudge/Remove controls (`v0.3.4`, `42/42` tests, `0` warnings, live on S23), and dispatched UI overhaul A-Mail (`20261228T185045029050Z_d5d60ddf`) to `aim-mobile-backup` | ✅ RESOLVED |
| Roadmap | Published Competitive Paywall Audit & Sovereign Moat Blueprint (`memory-wiki/pages/competitive_moat_blueprint.md`) and opened GitHub Issues **#1 → #5** on `BrianV1981/aim-recorder` | ✅ RESOLVED |

---

## 1. PROJECT IDENTITY & LIVE STATE
- **Repo:** `https://github.com/BrianV1981/aim-recorder` (`C:\Users\kingb\aim-recorder`, package `com.aim.recorder`, MIT License)
- **Locked Default Codec:** **`AAC-LC (.m4a, 48 kbps, 32 kHz mono)`** with split DSP profiles:
  - Cellular / VoIP Calls: `-18 LUFS` target, `+28 dB` max AGC (`14..34 dB`), `-64 dBFS` noise gate, `3 ms` attack / `180 ms` release, `0.89` limiter ceiling.
  - Field Voice Memos: Crisp studio profile (`+14 dB` max AGC, `-48 dBFS` gate — untouched #1 winner).
- **Canonical Storage:** `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/<stem>.json` (Schema `v2.0` + TalkerACR aliases) → instant broadcast `com.aim.recorder.ACTION_RECORDING_FINALIZED` to `com.aim.mobilebackup`.
- **Staged Latest APK:** `C:\Users\kingb\aim-recorder\app\build\outputs\apk\debug\aim-recorder-v0.3.4-debug.apk`

---

## 2. EXECUTION QUEUE — CODIFIED S-CLASS ROADMAP (ISSUES #1 → #5)

1. **Issue #1 (`v0.4.0`) — Instant Capture Triggers:** https://github.com/BrianV1981/aim-recorder/issues/1
   - Pure-JVM `PreRollRingBuffer` (`30s / 60s / 180s` circular RAM Audio Dashcam) + `ShakeToMarkDetector` (haptic bookmarks) + `1×1` & `4×1` Home Screen Widgets + Public Automation Intent API (Bluetooth/Flic/volume buttons, Tasker/MacroDroid, Android Auto voice triggers).
2. **Issue #2 (`v0.5.0`) — Field Evidence & Studio Pro:** https://github.com/BrianV1981/aim-recorder/issues/2
   - Opt-in GPS Geotagging (Schema `v2.1`), Timestamped Bookmark Photo Evidence Attachments, pure-JVM `SilenceSkipVadProcessor`, External USB-C/Bluetooth Mic Routing (`AudioDeviceInfo`), and Multi-Codec (`Opus .ogg` / lossless `FLAC`).
3. **Issue #3 (`v0.6.0`) — Zero-Trust Privacy Vault & Cryptographic Provenance:** https://github.com/BrianV1981/aim-recorder/issues/3
   - Local `BiometricPrompt` App & Per-Recording Private Vault Lock, tamper-evident `ProvenanceChainLedger` (`prev_sha256`), and optional standalone `SyncDestination` export (WebDAV / S3 + AES-256-GCM).
4. **Issue #4 (`v0.7.0`) — Wear OS Companion (`com.aim.recorder.wear`):** https://github.com/BrianV1981/aim-recorder/issues/4
   - Galaxy Watch / Pixel Watch offline wrist memo recorder + Wear Tile + live phone-call Pause/+Mark/Stop remote synced over Wear DataLayer.
5. **Issue #5 (`v1.0.0`) — Sovereign Public Launch:** https://github.com/BrianV1981/aim-recorder/issues/5
   - Signed Release APK workflow + `SHA256SUMS`, Obtainium & F-Droid `fastlane` metadata, and published Whisper/Pyannote benchmark suite (`docs/BENCHMARKS.md`).

---

## 3. CRITICAL TRAPS & HARDWARE RULES
1. **Wireless ADB on Windows 11:** Always set `$env:ADB_MDNS_OPENSCREEN = "1"; & $adb start-server; Start-Sleep -Seconds 3` inside the same PowerShell session to discover Brian's Galaxy S23 (`dev-phone`, `RFCW21FWELN`). **NEVER** touch `prod-primary` (`RFCW20HDZ9W`).
2. **Preserve Existing Accessibility Services:** Never overwrite `enabled_accessibility_services` blindly — always read and append `com.aim.recorder/.capture.AimCallListenerService`.
3. **Windows Worktrees & Gradle:** Always set `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"`, stop Gradle daemon (`.\gradlew.bat --stop`) before `..\..\aim.ps1 promote`, stage files surgically (never `git add .`), and never put `/*` inside Kotlin KDoc.
4. **Pinned `fragment-ktx:1.8.6`:** Never drop when adding `androidx.biometric:biometric:1.1.0` in Issue #3.
5. **No-Wrap Buttons:** Always use `AimMatrixButton` / `AimMatrixOutlinedButton` (`softWrap = false`) and give sibling `Row` text `Modifier.weight(1f)`.

---

## 4. IMMEDIATE NEXT STEPS
1. Check `aim-mail check aim-recorder --json` (verify `aim-mobile-backup`'s reply to UI overhaul dispatch `20261228T185045029050Z_d5d60ddf`).
2. Confirm with Operator Brian to launch **Issue #1 (`v0.4.0`: `.\aim.ps1 fix 1`)** — Pre-Roll Audio Dashcam RAM Buffer, Shake-to-Mark, Home Screen Widgets, and Public Automation Intent API.
