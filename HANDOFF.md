# A.I.M. Recorder (`aim-recorder`) — Engineering Handoff

> **Updated:** 2026-12-29T17:42:00-05:00
> **Updated by:** Antigravity (`cc801e7b-ce68-4180-8ef6-96da65a248fb`)
> **Current Baseline:** **`v1.1.1` P0 Call-Audio DSP Fix + Phase 2 + `NOTICE` + `README` Banner (`75e455d`)** on `BrianV1981/aim-recorder` `main` (`Apache-2.0` `LICENSE` + canonical `NOTICE`, `versionCode=13`, **`83/83`** pure-JVM tests green across `:wear-protocol` + `:app`, `0` Kotlin warnings across all 3 modules, `:app` + `:wear` `lintVitalRelease` clean, `Android CI` Run `52629325679` green; fresh `#14` APK `app/build/outputs/apk/debug/aim-recorder-v1.1.0-debug.apk` [`21,454,238` B, SHA-256 `5591FCE99205DC40AC0592F48F43AB6E4FCE6E8B6FFF753C4D3A095EB7C13AAB`] staged & queued for immediate Wireless ADB push to `dev-phone` `RFCW21FWELN` and `prod-primary` `RFCW20HDZ9W` as soon as Wi-Fi / Wireless Debugging wakes)
> **Priority Mission:** Push staged `#14` Call-AGC APK to `dev-phone` (`RFCW21FWELN`) & `prod-primary` (`RFCW20HDZ9W`) once back on Wireless ADB, and execute auditor-verified **`v1.1.1` Audit Remediation Phase 3 — GitHub Issue #10 (`REC-008`: Wear OS Companion Bridge Lifecycle Hardening & `:wear` Pure-JVM Unit Tests)**, followed by **Issue #11 (Phase 4)** — **performing a mandatory `/aim-handoff` after every completed phase/issue**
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
| `f1fc5baf` / `v0.5.0` (`4ce5749`) | Closed **Issue #2** — shipped Schema `v2.1` opt-in one-shot GPS geotagging (`OneShotLocationResolver`, zero Play Services), timestamped bookmark photo evidence attachments (`.props/media/*.jpg`, `BookmarkPhotoHelper` + scoped `FileProvider` in Studio & Feed with thumbnails/preview), pure-JVM `SilenceSkipVadProcessor` (`100 ms` lead-in + `600 ms` hangover), `AudioInputRouter` (`USB-C / BT / Built-in` Field Memo routing), and Multi-Codec (`OpusOggEncoder` + pure-JVM RFC 9639 lossless `FlacEncoder`); `58/58` tests, `0` warnings, CI green (`52371267703`), A-Mail synced to `aim-mobile-backup` & `aim-calendar`, live on S23 (`RFCW21FWELN`) | ✅ RESOLVED |
| `f1fc5baf` / `v0.6.0` (`ed5b223`) | Closed **Issue #3** — shipped local `BiometricPrompt` App & Private Vault lock (`androidx.biometric:1.1.0` + pinned `fragment-ktx:1.8.6`, zero Play Services), pure-JVM `VaultFilterPolicy` (Feed hiding + external sync suppression), pure-JVM `ProvenanceChainLedger` (`prev_sha256` hash chain + in-app verifier), and pure-JVM `AesGcmEnvelope` (`AIMV1` PBKDF2 120k + AES-256-GCM) + standalone `SyncDestination` (`WebDavSyncDestination` + AWS SigV4 `S3CompatibleSyncDestination`); `63/63` tests, `0` warnings, CI green (`52373937644`), live genesis provenance seal `#1` verified on S23 (`RFCW21FWELN`) | ✅ RESOLVED |
| `f1fc5baf` / `v0.7.0` (`9fece84`) | Closed **Issue #4** — shipped pure-JVM `:wear-protocol` (CRC-32 framed chunk transfer + remote commands), `:wear` Wear OS Companion (`com.aim.recorder.wear`, `minSdk=30`, Pure OLED Black & Emerald Matrix Compose UI, offline `AAC-LC 48k` wrist recorder, ProtoLayout Quick Tile, live phone-call remote), and phone-side FOSS Bluetooth RFCOMM `WearCompanionBridgeService` + `WearSidecarMerger` (zero Play Services in `:app` and `:wear`); `66/66` tests, `0` warnings, multi-module CI green (`52409366824`), Phone + Wear APKs staged | ✅ RESOLVED |
| `f1fc5baf` / `v1.0.0` (`ddd7dc7`, tag `v1.0.0`) | Closed **Issue #5** — **Sovereign Public Launch** shipped & published live on GitHub Releases (`v1.0.0` with Phone + Wear APKs + `SHA256SUMS.txt`): reproducible env-driven release signing + F-Droid `dependenciesInfo` exclusion, `.github/workflows/release.yml`, Obtainium JSON configs (`distribution/`), F-Droid `fastlane/metadata/android/en-US/`, empirical `docs/BENCHMARKS.md`, flagship `README.md`; `66/66` tests, `0` warnings, `lintVitalRelease` clean, CI (`52412034782`) + Release (`52412093208`) both green, live on S23 (`RFCW21FWELN`), and opened **Issue #6 (`v1.1.0`)** | ✅ RESOLVED |
| `f1fc5baf` / `v1.1.0` (`49dc238`) | Closed **Issue #6** — shipped pure-JVM `RecordingDateGrouper` (`TODAY / YESTERDAY / Date` Feed dividers + `group_feed_by_date` Settings toggle), confirmation-guarded manual `deleteRecordingExplicitly` (removes audio + `.props/*.json` + linked `.props/media` photos), and Non-Destructive Copy-on-Edit Studio Audio Editor & Clip Splicer (pure-JVM `AudioClipEditor` Trim/Cut/Splice with `15 ms` crossfade & exact `bookmarks[]` remapping + native zero-FFmpeg `MediaExtractor`/`MediaCodec` `AudioClipDecoder` + `StudioEditEngine` emitting `derived_from_sha256` + fresh provenance seal); `71/71` tests, `0` warnings, CI green (`52415974970`), live on S23 (`RFCW21FWELN`, `versionCode=13`) | ✅ RESOLVED |
| `f1fc5baf` / `v1.1.0` Release & License (`d60a24f`, tag `v1.1.0`) | Published live GitHub Release `v1.1.0` (`Release APK & Checksums` Run `52424491693` green, Phone + Wear APKs + `SHA256SUMS.txt`) and closed **Issue #7** — relicensed entire repo from MIT to **Apache License 2.0 (`Apache-2.0`)** across `LICENSE`, `README.md`, `AGENTS.md`, F-Droid `full_description.txt`, and `SettingsScreen.kt` (`71/71` tests, `0` warnings) | ✅ RESOLVED |
| `cc801e7b` / Baseline `aim-audit` & Roadmap | Executed E2E `aim-audit` (`Pass 1` baseline, Grade `C+` / `A−` core), verified `10/10` findings + `4` sub-expansions + `REC-011` via A-Mail with `aim-auditor` (canonical `AUDIT_AIM_RECORDER.md` registered on `aim-auditor`), locked Operator decision adding `android.permission.INTERNET`, and opened Phase Issues **#8 → #11** | ✅ RESOLVED |
| `cc801e7b` / `v1.1.1` Phase 1 (`c869d59`) | Closed **Issue #8 (`REC-001`, `REC-003`)** — added `android.permission.INTERNET`, WebDAV RFC 4918 `MKCOL` over pure-JVM `Socket`/`SSLSocket` + RFC 3986 path-segment escaping (`%2B`/`%20` in WebDAV & SigV4 S3), shared `StandaloneSyncCoordinator` + `Test Cloud Sync Connection` UI, fail-closed blank-passphrase guard, and pure-JVM `SecretProtector` (`AesGcmSecretProtector`) + `AndroidKeystoreSecretProtector` (`aimks1:` migration); `75/75` tests, `0` warnings, CI green (`52449345361`), live on S23 (`RFCW21FWELN`) | ✅ RESOLVED |
| `cc801e7b` / `v1.1.1` Phase 2 (`086edb7`) | Closed **Issue #9 (`REC-002`, `REC-005`, `REC-006`)** — filtered locked Private Vault clips out of Studio & purged selections on lock (`REC-002a`), added `Lifecycle.Event.ON_STOP` auto-re-lock with external-intent guard (`REC-002b`), inherited `vaultLocked` across `StudioEditEngine` Trim/Cut/Splice (`REC-002c`), added signed `.props/.chain_tombstones.json` deletion tombstones + `Int.MAX_VALUE` ledger scan (`REC-005`), and defaulted `AutomationIntentReceiver` to opt-in (`false`) + constant-time shared token encrypted under `aimks1:` (`REC-006`); `81/81` tests, `0` warnings, CI green (`52459565236`), live on S23 (`RFCW21FWELN`) | ✅ RESOLVED |
| `cc801e7b` / Apache-2.0 `NOTICE` (`892ef63`) | Closed **Issue #12** — added canonical `NOTICE` file alongside `LICENSE` (Section 6 trademark reservation matching `aim-mobile-backup/NOTICE`) and linked `NOTICE` in `README.md`; replied via A-Mail to `aim-joshua` | ✅ RESOLVED |
| `cc801e7b` / Canonical `README` Banner (`ea381a5`) | Closed **Issue #13** — inserted canonical `Built by One Person — Not a SaaS` + Buy Me a Coffee / AIM-Connect paired banner (`<!-- AIM_COFFEE_START --> ... <!-- AIM_COFFEE_END -->`) in `README.md`; CI green (`52467241138`), replied via A-Mail to `aim-joshua` | ✅ RESOLVED |
| `cc801e7b` / `prod-primary` Live Provisioning | Installed `aim-recorder` (`v1.1.0` + Phase 1/2 hardening) and upgraded `aim-mobile-backup` in place (`v0.5.3 → v0.7.2`) on Brian's wife's business Galaxy S23 (`prod-primary`, `RFCW20HDZ9W`); granted Mic/Phone/CallLog/Contacts/Notifications + `MANAGE_EXTERNAL_STORAGE` + `ACCESS_RESTRICTED_SETTINGS` + `READ_RESTRICTED_MESSAGES` + Doze exemptions, preserved TalkerACR accessibility, and verified `AimCallListenerService connected` + `TelephonyCallMonitor armed (SDK 37)` | ✅ RESOLVED |
| `cc801e7b` / P0 Call-Audio DSP Fix (`75e455d`) | Closed **Issue #14** — eliminated mid-sentence cellular/VoIP AGC gate-chatter pumping (`25–35 dB` syllable dropouts on Galaxy S23 `MODE_IN_CALL`): upgraded pure-JVM `AdaptiveAgcProcessor` & `DspConfig` with dB-domain gain smoothing, `350 ms` speech hangover (`agcGateHoldMs`), dedicated `260 ms` gate release (`agcGateReleaseMs` decoupled from `12 ms` overload `agcAttackMs`), `-68/-75 dBFS` soft-knee hysteresis, `+12 dB` resting floor (`~ -69.5 dBFS` silence), `45 ms` syllable RMS window, and `+34 dB` default call max gain (`call_agc_profile_version: 2` auto-migrating untouched legacy `28 dB` configs to `34 dB`; `39 → 0` dropouts on 49s Call #3 benchmark; `83/83` tests, `0` warnings, CI Run `52629325679` green; APK staged for Wireless ADB push) | ✅ RESOLVED |

---

## 1. PROJECT IDENTITY
**A.I.M. Recorder** (`https://github.com/BrianV1981/aim-recorder`, `C:\Users\kingb\aim-recorder`, package `com.aim.recorder`, Apache License 2.0) is a sovereign, zero-ad, zero-paywall, single-APK Android 14/15 **Call, VoIP, and Field Voice Memo Recorder** built in 100% Kotlin + Jetpack Compose using the unified 6-theme `aim-grammar` / Emerald Matrix V4 design system with press-any-button Matrix letter scramble.

- **Locked Default Codec:** **`AAC-LC (.m4a, 48 kbps, 32 kHz mono)`** with split DSP profiles:
  - **Cellular / VoIP Calls (`v2` Soft-Knee Hangover Profile, `#14`):** `-18 LUFS` target, `+34 dB` default max AGC (`14..38 dB`, auto-migrated from legacy `28 dB`), `-68/-75 dBFS` soft-knee hysteresis, `350 ms` speech hangover hold, `260 ms` dB-domain gate release to `+12 dB` resting floor (`~ -69.5 dBFS` hardware silence), `45 ms` syllable RMS window, `12 ms` attack / `280 ms` release, `0.89` limiter ceiling.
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

## 2. YOUR MISSION: `v1.1.1` AUDIT HARDENING RELAY — EXECUTE PHASE 3 (ISSUE #10) NEXT

> **⚠️ MANDATORY RELAY RULE (Operator Directive `2026-12-28`):**
> **After finishing EACH phase / GitHub Issue — once tests pass, worktree is promoted to `main`, APK is verified on `dev-phone` (when connected), and the GitHub Issue is closed — you MUST immediately perform a full `/aim-handoff` (update `memory-wiki/` + `HANDOFF.md`, seal blackbox vault, commit & push directly to `origin/main`) before handing off to a fresh session for the next phase.**

### Execution Queue (In Strict Sequential Order — 1 Issue Per Session)
#### 1️⃣ NEXT UP: **Issue #10 — `v1.1.1` Phase 3: Wear OS Companion Bridge Lifecycle Hardening & `:wear` Pure-JVM Unit Test Suite (`REC-008`)**
- **Android 14/15 (`targetSdk 36`) Safe Bridge Auto-Start & Reconnect:** Start `WearCompanionBridgeService` idempotently from `AimCallListenerService.onServiceConnected()` and `MainActivity.onCreate()` whenever `appConfig.wearCompanionBridgeEnabled == true` and `WearCompanionBridgeService.hasBluetoothConnectPermission(context)` holds (avoiding Android 15-restricted background `BOOT_COMPLETED` FGS starts), and register a `BluetoothAdapter.ACTION_STATE_CHANGED` receiver inside `WearCompanionBridgeService` so turning Bluetooth off/on automatically re-opens the RFCOMM `BluetoothServerSocket`.
- **Standalone Cloud Sync Parity:** Already wired in `WearCompanionBridgeService.ingestWatchMemo()` during Phase 1 (`c869d59`) — verify & keep intact.
- **`:wear` Pure-JVM Unit Test Suite & CI Report Upload:** Add pure-JVM unit tests under `wear/src/test/` covering `WearStateBus` transitions, live wrist bookmark timestamp tracking, and offline queue state so `:wear:testDebugUnitTest` executes real tests instead of `NO-SOURCE`, and include `wear/build/reports/tests/testDebugUnitTest/` in `.github/workflows/ci.yml` test report artifacts (`0` failures, `0` Kotlin warnings).

#### 2️⃣ FINAL `v1.1.1` PHASE: **Issue #11 — `v1.1.1` Phase 4: Fail-Closed Release Signing, Obtainium Regex, Append-Safe ADB, Docs Truth & Public Repo Hygiene (`REC-004`, `REC-007`, `REC-009`, `REC-010`, `REC-011`)**
- Fail-closed `v*` tag release signing (`AIM_KEYSTORE_B64`) + purge `*-release-unsigned.apk` from `v1.0.0`/`v1.1.0` Releases + tighten Obtainium regexes; append-safe ADB accessibility snippet; `v1.1.1` (`versionCode=14`) version bump across all 5+1 locations + `README.md` & `docs/USER_GUIDE.md`; `-Xmx4096m` in `gradle.properties` + `/artifacts/` in `.gitignore`; scrub all hardcoded local machine paths in tracked `HANDOFF.md` & `memory-wiki/log.md` (`REC-011`), prune stale `origin/archive-fix/*` branches, and dispatch `Pass 2` `delta` audit to `aim-auditor`.

---

## 3. DETAILED ANALYSIS / BREAKDOWN (CURRENT `v1.1.0` ARCHITECTURE SNAPSHOT)
1. **All 6 Codified Roadmap Issues Closed (`#1 → #6`):**
   - **Capture & DSP (`:app`):** `AimCallListenerService`, `TelephonyCallMonitor`, `VoipCallDetector`, `RecordingForegroundService`, split `-18 LUFS` Call/VoIP vs Field Memo `AudioDspPipeline`, `PreRollRingBuffer` (`30s/60s/180s`), `ShakeToMarkDetector`, `SilenceSkipVadProcessor`, `AudioInputRouter`, `AacM4aEncoder` (default `48 kbps / 32 kHz`), `OpusOggEncoder`, pure-JVM `FlacEncoder`.
   - **Studio Non-Destructive Editor (`v1.1.0`):** `AudioClipDecoder` (native `MediaExtractor` + `MediaCodec`, zero FFmpeg), pure-JVM `AudioClipEditor` (Trim / Cut Middle / Multi-Clip Splice with `15 ms` linear crossfade + linear resampling + deterministic `bookmarks[]` offset remapping), and `StudioEditEngine` writing derived recordings with `derived_from_sha256` and fresh provenance seals while preserving sealed originals.
   - **Feed, Vault & Provenance:** `RecordingDateGrouper` (`TODAY / YESTERDAY / Date`, toggleable via `group_feed_by_date`), confirmation-guarded `deleteRecordingExplicitly`, `BiometricPrompt` App & Private Vault lock (`fragment-ktx:1.8.6` pinned), `ProvenanceChainLedger` (`prev_sha256`), `AesGcmEnvelope` (`AIMV1`), and WebDAV / AWS SigV4 S3 `SyncDestination`.
   - **Wear OS Companion (`:wear-protocol` + `:wear`):** Zero-Play-Services Bluetooth RFCOMM companion (`com.aim.recorder.wear`, `minSdk=30`) with offline wrist `AAC-LC 48k` recorder, ProtoLayout Quick Tile, and live call remote.
2. **Version Bump Checklist (5 Locations on Every Future Release):**
   - `app/build.gradle.kts` (`versionCode` + `versionName`), `wear/build.gradle.kts` (`versionCode` + `versionName`), `MainActivity.kt` top pill, `SettingsScreen.kt` Coffee card, and `SidecarMetadataV2.RECORDER_VERSION` in `SidecarMetadataModels.kt` (+ `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`).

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
> 7. **BUMP ALL 5 VERSION LOCATIONS ON EVERY RELEASE:** Remember to update `app/build.gradle.kts` (`versionCode` + `versionName`), `wear/build.gradle.kts` (`versionCode` + `versionName`), `MainActivity.kt` top pill, `SettingsScreen.kt` Coffee card, AND `SidecarMetadataV2.RECORDER_VERSION` in `SidecarMetadataModels.kt` (+ `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`)!
> 8. **ADB SHELL BROADCAST QUOTING IN POWERSHELL:** Wrap the entire `am broadcast ...` command inside a single quoted string (`& $adb -s $target shell "am broadcast ..."`) so PowerShell does not split multi-word `--es` extras into bogus package tokens.

---

## 6. KEY PATHS
- **Project Root:** `C:\Users\kingb\aim-recorder`
- **Constitution & Launcher:** `C:\Users\kingb\aim-recorder\AGENTS.md`, `C:\Users\kingb\aim-recorder\aim.ps1`
- **Memory Wiki:** `C:\Users\kingb\aim-recorder\memory-wiki\index.md`, `C:\Users\kingb\aim-recorder\memory-wiki\log.md`, `C:\Users\kingb\aim-recorder\memory-wiki\pages\competitive_moat_blueprint.md`
- **User Guide & CI:** `C:\Users\kingb\aim-recorder\docs\USER_GUIDE.md`, `C:\Users\kingb\aim-recorder\.github\workflows\ci.yml`
- **Latest Staged APKs:** `C:\Users\kingb\aim-recorder\app\build\outputs\apk\debug\aim-recorder-v1.1.0-debug.apk` & `C:\Users\kingb\aim-recorder\wear\build\outputs\apk\debug\aim-recorder-wear-v1.1.0-debug.apk`
- **Core Sources:** `C:\Users\kingb\aim-recorder\app\src\main\java\com\aim\recorder\` (`dsp/`, `capture/`, `codec/`, `storage/`, `calibration/`, `ui/`)
- **Sibling Repos:** `C:\Users\kingb\aim-mobile-backup` (`v0.5.8` @ `6632236`), `aim-calendar` (WSL2 `~/aim-calendar`, `ecc019d`, `:8765/:8766`)

---

## 7. THE FULL PICTURE / WHAT COMES AFTER
- All 7 codified issues (**#1 `v0.4.0` → #5 `v1.0.0`, #6 `v1.1.0`, #7 `Apache-2.0`**) are shipped, CI-verified, and live on Brian's Galaxy S23. `aim-recorder` now unifies every paywalled recorder feature plus non-destructive copy-on-edit trimming/splicing and daily feed grouping inside a single Apache-2.0-licensed, zero-Play-Services APK backed by infinite local Whisper `large-v3` + Pyannote diarization (`aim-calendar`) and instant delta backup (`aim-mobile-backup`).
- Post-`v1.1.0` expansion paths: tag `v1.1.0` GitHub Release when ready, gather field feedback on Studio editing & Wear OS sync, or begin optional iOS companion (`aim-recorder-ios` field memo + iOS 18.1 call export) documented in `memory-wiki/pages/apple_ios_and_ecosystem_strategy.md`.

---

## 8. OPERATOR PREFERENCES
- **Direct, concise, zero fluff.** End every response with the mandatory `🔊` Spoken Summary block (`AGENTS.md` §1).
- **Mandatory Per-Phase `/aim-handoff`:** Complete one roadmap phase/issue at a time, then immediately execute `/aim-handoff` before moving to the next phase.
- **YOLO Restraint Mandate:** Answer Inquiries and STOP; never mutate code or send A-Mail unprompted.
- **Sovereignty & Zero Play Services:** Zero ads, zero trackers, zero Play Services, zero silent auto-deletes, Apache License 2.0 open source, unified 6-theme `aim-grammar` + Matrix button scramble across `aim-recorder` and `aim-mobile-backup`.

---

## 9. IMMEDIATE NEXT STEPS
1. Run `.\aim.ps1 doctor`, `git status -sb`, `gh issue list --repo BrianV1981/aim-recorder --state open`, and `aim-mail check aim-recorder --json`.
2. Check Wireless ADB (`$env:ADB_MDNS_OPENSCREEN = "1"; & $adb start-server; Start-Sleep -Seconds 5; & $adb mdns services`) and as soon as `dev-phone` (`RFCW21FWELN`) and/or `prod-primary` (`RFCW20HDZ9W`) wake on Wi-Fi, install the staged Issue #14 APK (`app/build/outputs/apk/debug/aim-recorder-v1.1.0-debug.apk`, SHA-256 `5591FCE99205DC40AC0592F48F43AB6E4FCE6E8B6FFF753C4D3A095EB7C13AAB`) with `adb install -r` while preserving `enabled_accessibility_services` (`@($cur -split ':')`).
3. Spawn the isolated worktree for **Phase 3 (Issue #10)** via `.\aim.ps1 fix 10` and implement `REC-008` (`WearCompanionBridgeService` auto-start/reconnect from `AimCallListenerService` & `MainActivity` + Bluetooth state recovery + `:wear` pure-JVM unit test suite + `.github/workflows/ci.yml` report artifact upload) with `0` failures and `0` Kotlin warnings, promote (`..\..\aim.ps1 promote`), close **Issue #10**, and **immediately execute `/aim-handoff`** before Phase 4 (**Issue #11**).
