# A.I.M. Recorder (`aim-recorder`) — Engineering Handoff

> **Updated:** 2026-12-28T10:20:00-05:00
> **Updated by:** Antigravity (`0b42fcf7-b3a2-4b3c-8d04-85066e54c83c`, spawned from sibling `aim-mobile-backup`)
> **Priority Mission:** Execute **Phase 1 (`v0.1.0`)** — Bootstrap Android Kotlin/Compose project (`com.aim.recorder`, Emerald Matrix V4 UI) + build and empirically unit-test pure-JVM DSP pipeline (`80 Hz HPF + Adaptive AGC + Soft Limiter`), `RecordingRulesEngine`, and `SidecarMetadataModels` (`AAC-LC .m4a @ 48 kbps` default)
> **Operator:** Brian (`@BrianV1981`)

---

## 0. COMPLETED WORK (DO NOT REVISIT)
| Session | Work | Status |
|---------|------|--------|
| `0b42fcf7` | Scaffolded `C:\Users\kingb\aim-recorder` with clean non-contributor J.O.S.H.U.A. OS install (`v1.8.0` shared MCP engine), `git init -b main`, MIT `LICENSE`, Android `.gitignore`, and `README.md` | ✅ RESOLVED |
| `0b42fcf7` | Personalized `AGENTS.md` (`Operator: Brian`, Section `1b` `com.aim.recorder` identity & invariants, locked default codec **`AAC-LC .m4a @ 48 kbps`**) | ✅ RESOLVED |
| `0b42fcf7` | Seeded complete `memory-wiki/` (`index.md`, `log.md`, `pages/architecture_and_build_plan.md`, `pages/apple_ios_and_ecosystem_strategy.md`), indexed LanceDB (`.\aim.ps1 index`), verified `.\aim.ps1 doctor`, and registered `aim-recorder` in A-Mail (`agy-desktop-sidecar`) | ✅ RESOLVED |

---

## 1. PROJECT IDENTITY
**A.I.M. Recorder** (`C:\Users\kingb\aim-recorder`, package `com.aim.recorder`, MIT License) is a sovereign, zero-ad, zero-paywall, single-APK Android 14/15 **Call, VoIP, and Field Voice Memo Recorder** designed to replace Talker ACR (which requires a split 2-app Helper hack, bundles `AD_ID` / `ACCESS_ADSERVICES_*` / `BILLING` permissions, and defaults to narrowband 8 kHz `.amr`).

- **Locked Default Codec:** **`AAC-LC (.m4a, 48 kbps)`** (32 kHz mono, hardware-accelerated `MediaCodec` + `MediaMuxer`), with optional `Opus (.ogg, 24 kbps)` and legacy `.amr` compatibility toggles.
- **Canonical Output Path:** `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/<stem>.json` (Schema `v2` including `bookmarks[]` and `sha256`), designed for zero-lock-in playback and seamless auto-discovery by sibling [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup) (`C:\Users\kingb\aim-mobile-backup`, currently `v0.5.3`) into [`aim-calendar`](https://github.com/BrianV1981/aim-calendar).
- **UI System:** Port `aim-connect` V4 Emerald Matrix 4-theme design system directly from `C:\Users\kingb\aim-mobile-backup\app\src\main\java\com\example\smsbackuprestore\ui\theme\Theme.kt` and `AimComponents.kt` (offline `Inter` + `JetBrains Mono` `.ttf` fonts).

### Your Knowledge Base
- `.\memory-wiki\index.md`
- `.\memory-wiki\pages\architecture_and_build_plan.md`
- `.\memory-wiki\pages\apple_ios_and_ecosystem_strategy.md`
- `.\AGENTS.md`

---

## 2. YOUR MISSION: EXECUTE PHASED BUILD PLAN (PHASE 1 → PHASE 5)

### Execution Queue (in order)

#### 1️⃣ Phase 1 (`v0.1.0`) — Android Project Scaffold + Pure-JVM DSP, Rules & Metadata Engine (TDD)
1. Optionally create GitHub repo `BrianV1981/aim-recorder` (`gh repo create`) if Brian confirms, or run local-only GitOps worktree (`.\aim.ps1 fix phase-1`).
2. Scaffold clean Gradle Kotlin/Compose Android project (`applicationId = "com.aim.recorder"`, `compileSdk = 36`, `minSdk = 24`, `targetSdk = 36`, JVM 17, pinned `androidx.fragment:fragment-ktx:1.8.6`, zero Google Play Services, zero ad SDKs). Port Emerald Matrix V4 `Theme.kt`, `AimComponents.kt`, and offline `Inter` + `JetBrains Mono` fonts from `C:\Users\kingb\aim-mobile-backup`.
3. Build & TDD pure-JVM modules under `com.aim.recorder`:
   - `dsp/BiquadHighPassFilter.kt` (80 Hz Butterworth HPF)
   - `dsp/AdaptiveAgcProcessor.kt` (noise-gated fast-attack `5 ms` / smooth-release `250 ms` AGC lifting quiet far-end earpiece audio `+6..+20 dB`)
   - `dsp/SoftClipLimiter.kt` (`tanh` soft limiter)
   - `dsp/AudioDspPipeline.kt` (frame processor + RMS dB waveform meter)
   - `capture/RecordingRulesEngine.kt` (Allowlist/Blocklist, min-duration discard, cellular/VoIP toggles)
   - `storage/SidecarMetadataModels.kt` (Schema `v2` `.props/*.json` with `bookmarks[]`, `sha256`, TalkerACR-compatible fields)
   - `calibration/AudioCalibrationEngine.kt` (SNR & clipping analyzer)
4. Verify `.\gradlew.bat testDebugUnitTest assembleDebug --console=plain` (0 failures, 0 Kotlin warnings) and promote.

#### 2️⃣ Phase 2 (`v0.2.0`) — Live Call Capture, `AimCallListenerService` & `.m4a` (`48 kbps`) Encoder
1. Implement `AimCallListenerService` (`AccessibilityService`, minimal `TYPE_WINDOW_STATE_CHANGED`), `TelephonyCallMonitor` (`TelephonyCallback` API 31+ + fallback), `RecordingForegroundService` (`foregroundServiceType="microphone"` with Pause/Bookmark/Stop notification actions), and hardware-accelerated `AacM4aEncoder` (`48 kbps` AAC-LC default) + atomic `/sdcard/Documents/AIMRecorder/All/` + `.props/*.json` writer.
2. Live-test on Brian's Samsung Galaxy S23 (`dev-phone`, Wireless ADB), verify single-command ADB accessibility activation (`settings put secure enabled_accessibility_services com.aim.recorder/.capture.AimCallListenerService`), and A/B test Whisper transcription quality vs. Talker ACR `.amr`.

#### 3️⃣ Phase 3 (`v0.3.0`) — Field Voice Memo Studio, Live Bookmarks, VoIP & Calibration Wizard
1. Build **Recordings Feed** (waveform player, bookmark jump markers, search, inline notes), **Voice Memo Studio** (1-tap field memo + Quick Settings Tile), floating in-call Pause/Bookmark pill, VoIP call detection (WhatsApp/Signal/Teams/Zoom/Telegram/Meet), and the **30-second Audio Calibration Wizard**.

#### 4️⃣ Phase 4 (`v0.4.0`) — `aim-mobile-backup` Seamless Handshake & `aim-calendar` Bookmark Ingestion
1. Coordinate via A-Mail with `aim-mobile-backup` (`v0.6.0`) to auto-discover `Documents/AIMRecorder/All` + listen for instant-finish broadcast/URI triggers, and with `aim-calendar` to render `bookmarks[]` inside Daily Notes.

#### 5️⃣ Phase 5 (`v0.5.0`) — Optional Standalone `SyncDestination` Export & Public Release
1. Optional standalone destination export (WebDAV / S3 / Cloud PKCE + AES-256-GCM) + signed GitHub Releases + Obtainium / F-Droid metadata.

---

## 3. HARDWARE & ECOSYSTEM CONTEXT (LIVE `2026-12-28`)
- **Sibling Repo (`aim-mobile-backup`):** `C:\Users\kingb\aim-mobile-backup`, `v0.5.3` (`51/51` unit tests green, `0` warnings) installed on BOTH Brian's Galaxy S23 (`dev-phone`, `SM_S911U`, `adb-RFCW21FWELN-ixSaAN`) and Brian's wife's Galaxy S23 (`prod-primary`, `SM_S911U`, `adb-RFCW20HDZ9W-Eha9wu`).
- **Sibling Repo (`aim-calendar`):** Running in WSL2 (`aim-receiver.service` on `192.168.4.20:8765`, Hyper-V firewall TCP 8765 open).
- **Android SDK on Windows 11:** `$env:LOCALAPPDATA\Android\Sdk` (always set `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"` before running `.\gradlew.bat` in worktrees!).

---

## 4. CRITICAL TRAPS & WARNINGS
> **⚠️ OPERATIONAL WARNINGS (INHERITED FROM `aim-mobile-backup` FIELD LESSONS)**
> 1. **PIN `androidx.fragment:fragment-ktx:1.8.6`:** If `androidx.biometric:biometric:1.1.0` is used, never omit `fragment-ktx:1.8.6` or Compose `rememberLauncherForActivityResult` crashes with `Can only use lower 16 bits for requestCode`.
> 2. **NO `/*` INSIDE KOTLIN KDOC:** Writing `.props/*.json` inside `/** ... */` opens a nested Kotlin block comment and breaks compilation.
> 3. **NON-ROOT BLUETOOTH LIMITATION:** Document clearly via `ⓘ` info bubbles that non-root Android restricts two-way Bluetooth SCO call recording.
> 4. **WINDOWS WORKTREE & POWERSHELL TRAPS:** Set `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"`, stop Gradle daemon (`.\gradlew.bat --stop`) before `promote`, NEVER invoke bare `python3` on Windows (`rc=9009` stub — use `.\aim.ps1`), and NEVER edit `.kt` files via PowerShell double-quoted here-strings.
> 5. **NEVER TOUCH `prod-primary` (WIFE'S S23) DURING DEV TESTING:** Test all `aim-recorder` dev builds exclusively on Brian's S23 (`dev-phone`, `RFCW21FWELN`) until field-proven.

---

## 5. KEY PATHS
- **Project Root:** `C:\Users\kingb\aim-recorder`
- **Constitution:** `.\AGENTS.md`
- **J.O.S.H.U.A. CLI Launcher:** `.\aim.ps1`
- **Memory Wiki:** `.\memory-wiki\index.md`, `.\memory-wiki\pages\architecture_and_build_plan.md`, `.\memory-wiki\pages\apple_ios_and_ecosystem_strategy.md`
- **Reference Emerald Matrix UI & Fonts (Sibling Repo):** `C:\Users\kingb\aim-mobile-backup\app\src\main\java\com\example\smsbackuprestore\ui\theme\Theme.kt`, `AimComponents.kt`, and `app\src\main\res\font\`

---

## 6. OPERATOR PREFERENCES
- **Direct, concise, zero fluff.** End every response with the mandatory `🔊` Spoken Summary block (`AGENTS.md` §1).
- **YOLO Restraint Mandate:** Answer Inquiries and STOP; never mutate code unprompted.
- **Strict GitOps Worktrees (`.\aim.ps1 fix <id>` → TDD → `..\..\aim.ps1 promote`)** with surgical `git add <file>` staging (`memory-wiki/` and `HANDOFF.md` commit directly to `main`).
- **Wireless ADB Installs:** Push versioned APKs straight to Brian's S23 (`RFCW21FWELN`) via `adb install -r`.

---

## 7. IMMEDIATE NEXT STEPS
1. Run `.\aim.ps1 doctor`, `git status -sb`, and `aim-mail check aim-recorder --json`.
2. Read `memory-wiki/pages/architecture_and_build_plan.md`.
3. Confirm with Operator Brian whether to create the GitHub repo `BrianV1981/aim-recorder` first and immediately launch **Phase 1 (`v0.1.0`)** (Android Gradle/Compose scaffold + pure-JVM DSP pipeline, `RecordingRulesEngine`, and `SidecarMetadataModels` with unit tests).
