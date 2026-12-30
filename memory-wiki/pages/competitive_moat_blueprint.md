# Competitive Paywall Audit & Sovereign Moat Blueprint (`aim-recorder`)

> **Updated:** 2026-12-28
> **Mission:** Catalogue every paywalled "Pro" feature across top App Store & Play Store call/voice/AI recorder apps, map user rage points, and architect **A.I.M. Recorder's** decisive feature superiority and uncopyable Sovereign Moat.

---

## 1. What Top Recorder Apps Paywall (Empirical Market Audit)

| Competitor Category | Apps | Typical Paywall / Rent | Features Locked Behind Paywall | Top User Complaints |
|---|---|---|---|---|
| **Call & VoIP Recorders** | **Cube ACR**, **Talker ACR Plus**, **TapeACall Pro** | `$10–$90/yr` recurring | Cloud backup (Drive/Dropbox/Email), PIN/Biometric app lock, **Shake-to-Mark**, **Geotagging**, smart storage rules, ad removal, iOS call recording, transcription add-on packs | Play Store split 2-app Helper hack, ad/tracker bloat (`AD_ID`), narrowband 8 kHz `.amr` defaults, silent broken recordings on OS updates |
| **Pro Voice Recorders** | **Easy Voice Recorder Pro**, **Hi-Q MP3**, **Voice Record Pro**, **Dolby On** | `$5–$20` one-time or IAP | **1×1 Home Screen Widgets**, **Silence Skipping** (auto-pause dead air), Bluetooth / external USB-C mic gain, FLAC/WAV/MP3/AAC formats, folder tags, cloud auto-upload, studio EQ/limiter polish, timeline markers + photo attachments | No automatic phone/VoIP call capture; zero speaker diarization or personal knowledge-base pipeline |
| **AI Note / Hardware Recorders** | **Otter.ai**, **Plaud Note / NotePin**, **Notta**, **AudioPen** | `$159–$189` hardware + `$98–$240/yr` SaaS | Unlimited transcription minutes, AI summaries, speaker labels, action items, multi-hour recordings, custom prompt templates, translation | **Double paywall** ($189 hardware + $100–$240/yr), **3-min / 30-min / 1,200-min hard cutoffs**, non-rolling quotas, cloud throttling on "Unlimited", zero data sovereignty (audio trapped on vendor servers) |
| **Wearables & Triggers** | **Wave AI**, **Wear Audio Recorder**, **MacroDroid/Tasker bridges** | `$5–$100/yr` | **Wear OS / Galaxy Watch** wrist recording & phone auto-sync, **Bluetooth media button / hardware key** blind start/stop, **Android Auto / Voice Assistant** hands-free memo routines | Fragmented multi-app glue (users have to duct-tape 3 apps together); **Fitbit** lacks an open third-party audio SDK (Wear OS / Galaxy Watch is the real wrist platform) |
| **Retroactive / "Audio Dashcam"** | **Flashback**, **Life Recorder**, **Retrocord** | `$5–$30` | **Pre-Roll Circular RAM Buffer** (constantly buffers last 30s–5 min in RAM so tapping "Save" *after* a quote/idea captures what just happened) | Single-purpose gimmick apps with poor DSP, no call capture, no transcription/calendar pipeline |

---

## 2. Features to Ship Free That Destroy Every Paywall (Tier 1–3 Parity + Surpass)

### Tier 1 — Instant High-Impact Wins (Zero External Hardware Required)
1. **1×1 & 4×1 Home Screen Glance Widgets + Lock Screen Shortcut:** Instant 1-tap background memo start/stop & live waveform status directly from the launcher (beats Easy Voice Recorder Pro).
2. **Shake-to-Mark & Volume-Button Tactile Bookmarking:** Accelerometer shake detector (`Sensor.TYPE_ACCELEROMETER`) during active call/memo drops a timestamped bookmark + subtle haptic buzz without ever looking at the screen (beats Cube ACR / Talker ACR Plus paywall).
3. **Opt-In Geotagging & Reverse Address Context in Schema v2 `.props`:** Optional GPS `lat/lon` + coarse address tag inside `.props/*.json` for job-site estimates & field memos (beats Cube ACR / Talker ACR Plus + feeds directly into `aim-calendar` location timelines).
4. **Silence Skipping (VAD Auto-Pause Mode for Long Memos/Lectures):** Optional pure-JVM Voice Activity Detector (reusing our RMS dB meter!) that skips dead air during long field walkthroughs or lectures without clipping speech onsets (beats Hi-Q MP3 / Voice Record Pro).
5. **Pre-Roll "Audio Dashcam" Circular RAM Buffer (30s / 60s / 3 min):** Opt-in foreground circular PCM-16 ring buffer in RAM — hear a brilliant idea or sudden quote, tap **Save Last 60s**, and it retroactively encodes the buffered audio + continues live! Zero disk writes until you tap Save (beats Flashback / Life Recorder).
6. **Biometric / PIN Vault Lock (Zero Play Services):** Local `BiometricPrompt` lock (`androidx.fragment:fragment-ktx:1.8.6` already pinned!) + optional per-recording "Private Vault" tag so sensitive calls stay protected (beats Cube ACR / Talker ACR Plus paywall).
7. **Public Automation Intent API (`Tasker` / `MacroDroid` / `Android Auto` / `Google Assistant`):** Documented exported Broadcast/Activity intents (`START_MEMO`, `STOP`, `ADD_BOOKMARK`, `SAVE_PREROLL`) so power users can map **Bluetooth headset double-clicks, Flic buttons, Volume keys, or Android Auto `"Hey Google, start A.I.M. memo"`** in 30 seconds!
8. **External USB-C / Bluetooth Mic Selector & Stereo/FLAC/Opus Pro Modes:** Explicit `AudioDeviceInfo` input routing (USB-C lavalier / Rode / DJI Mic / Bluetooth HFP for field memos!) + selectable `AAC-LC 48k` (default), `Opus 24k`, `FLAC Lossless` (for music/studio), and `AMR` compat.

### Tier 2 — Wearable & Hardware Ecosystem Expansion
9. **Wear OS Companion App (`com.aim.recorder.wear` — Galaxy Watch / Pixel Watch):**
   - Standalone offline wrist memo recorder + 1-tap Watch Tile + live phone-call remote **Pause / +Mark / Stop** controls on your wrist!
   - Auto-transfers `.m4a` + `.props/*.json` to the phone over Wear DataLayer/Bluetooth the moment you're back in range (beats Wave AI & Wear Audio Recorder with zero subscription; note: Fitbit's closed OS blocks arbitrary third-party audio capture, whereas Wear OS covers Samsung Galaxy Watch & Pixel Watch natively).
10. **Photo / Evidence Attachments Linked to Timestamped Bookmarks:**
    - Snap a job-site photo (e.g., roof damage, meter reading, whiteboard) mid-memo and attach `{"offset_ms": 42000, "label": "North gable leak", "attachment": "photo_...jpg"}` directly inside `.props/*.json` (surpasses Voice Record Pro + flows straight into `aim-calendar` Daily Notes!).

---

## 3. THE UNCOPYABLE SOVEREIGN MOAT (What No App Store Competitor Can Replicate)

App Store competitors are structurally trapped by **three constraints** they can never escape:
1. **Google Play Store Accessibility Bans:** Play-distributed apps MUST hack around Google with broken 2-APK Helper installers or abandon real call recording. Sideloaded Apache-2.0 `aim-recorder` ships **1 native APK** with zero Play Store censorship.
2. **Cloud SaaS Unit Economics:** Otter, Plaud, and Notta *must* meter minutes (`300 / 1,200 / 1,800 min`), throttle "Unlimited" plans, and trap your audio on their servers to survive financially.
3. **Closed Siloed Storage:** Competitors trap your recordings inside proprietary cloud databases so switching hurts.

**A.I.M. Recorder's 5-Pillar Moat:**
1. **Zero-Cost, Unlimited Local AI Intelligence (Own Your Hardware):** Pair `aim-recorder` (`48 kbps / 32 kHz` Whisper-first DSP `.m4a` + `-18 LUFS` cellular AGC) → `aim-mobile-backup` (instant Delta ZIP handshake) → `aim-calendar` (self-hosted Whisper `large-v3` + Pyannote speaker diarization + LanceDB RAG). **Infinite minutes, $0/month forever, zero cloud lock-in**, already empirically proven to beat TalkerACR by `+13%` diarized words on real calls.
2. **Open Cryptographic Provenance (`SHA-256` + Schema `v2.0` + Optional Tamper-Evident Chaining):** Every recording ships with an atomic `.props/<stem>.json` containing exact `sha256`, UTC ISO timestamps, audio source, DSP settings, GPS (optional), bookmarks, and inline notes — ready for legal/business audit trails, Obsidian/Markdown vaults, or any third-party tool.
3. **Acoustic Handset Science (Empirical Calibration Wizard + Split Call/Memo DSP):** Nobody else benchmarks all 4 Android `AudioSource` pathways on the user's exact handset in 10 seconds and applies separate `-18 LUFS` cellular/VoIP AGC vs studio memo DSP.
4. **Full Life-OS Pipeline (Not Just a Dead Audio Folder):** Recordings aren't orphaned MP3 files — they automatically interleave with your SMS/MMS/RCS history, daily calendar timeline, timestamped `[MM:SS]` bookmarks, job-site notes, and searchable personal RAG memory (`aim-calendar` / `aim-connect`).
5. **Zero-Trust Privacy & Sovereign UX:** Zero ads, zero telemetry, zero Play Services, Apache-2.0-licensed open source, 6 canonical A.I.M. themes with Matrix scramble polish, and optional client-side AES-256-GCM encryption for any external cloud destination.

---

## 4. Codified S-Class Phased Roadmap (Live GitHub Issues)

| Phase / Version | GitHub Issue | Core Paywall-Killer & Moat Scope |
|---|---|---|
| **`v0.4.0`** ✅ | [#1](https://github.com/BrianV1981/aim-recorder/issues/1) (Closed `35c1f5a`) | **Instant Capture Triggers (SHIPPED):** Pre-Roll "Audio Dashcam" RAM Buffer (`30s/60s/180s`), Shake-to-Mark haptic bookmarks, `1×1` & `4×1` Home Screen Widgets, and Public Automation Intent API (Bluetooth buttons, volume keys, Tasker/MacroDroid, Android Auto). |
| **`v0.5.0`** ✅ | [#2](https://github.com/BrianV1981/aim-recorder/issues/2) (Closed `4ce5749`) | **Field Evidence & Studio Pro (SHIPPED):** Opt-in GPS Geotagging (Schema `v2.1`), Timestamped Bookmark Photo Evidence Attachments (`.props/media/*.jpg`), pure-JVM Silence Skipping VAD, External USB-C/BT Mic Routing, and Multi-Codec (`Opus` / pure-Kotlin RFC 9639 `FLAC` alongside locked `AAC-LC 48k`). |
| **`v0.6.0`** ✅ | [#3](https://github.com/BrianV1981/aim-recorder/issues/3) (Closed `ed5b223`) | **Zero-Trust Privacy Vault & Provenance (SHIPPED):** `BiometricPrompt` App & Per-Recording Private Vault Lock (`fragment-ktx:1.8.6` pinned), Cryptographic Provenance Hash Chain (`prev_sha256` + live verifier), and optional standalone `SyncDestination` (WebDAV/S3 SigV4 + `AES-256-GCM`). |
| **`v0.7.0`** ✅ | [#4](https://github.com/BrianV1981/aim-recorder/issues/4) (Closed `9fece84`) | **Wear OS Companion (`com.aim.recorder.wear`, SHIPPED):** Multi-module `:wear` + `:wear-protocol` for Galaxy Watch & Pixel Watch: offline wrist AAC-LC memo recorder + ProtoLayout Wear Tile + live phone-call Pause/+Mark/Stop wrist remote over 100% FOSS Bluetooth RFCOMM (zero Play Services). |
| **`v1.0.0`** ✅ | [#5](https://github.com/BrianV1981/aim-recorder/issues/5) (Closed `ddd7dc7`, Tag `v1.0.0`) | **Sovereign Public Launch (SHIPPED):** Reproducible signed Release workflow + `SHA256SUMS.txt` (GitHub Release live), Obtainium & F-Droid `fastlane` metadata, flagship `README.md`, and published Whisper/Pyannote A/B benchmark suite (`docs/BENCHMARKS.md`). |
| **`v1.1.0`** ✅ | [#6](https://github.com/BrianV1981/aim-recorder/issues/6) (Closed `49dc238`) | **Feed Organization & Non-Destructive Studio Editor (SHIPPED):** Toggleable Feed Date Dividers (`TODAY / YESTERDAY / Date`), Explicit Recording Delete (with confirmation), and Non-Destructive Copy-on-Edit Studio Audio Editor & Clip Splicer (`MediaExtractor`/`MediaCodec` + pure-JVM `AudioClipEditor` + bookmark offset remapping + `derived_from_sha256`). |
| **`v1.1.1` P1** ✅ | [#8](https://github.com/BrianV1981/aim-recorder/issues/8) (Closed `c869d59`) | **Network Permission, Fail-Closed Cloud Sync & Keystore Secrets (`REC-001`, `REC-003` — SHIPPED):** `android.permission.INTERNET`, WebDAV RFC 4918 `MKCOL` + RFC 3986 segment escaping (`%2B`/`%20`), shared `StandaloneSyncCoordinator` + `Test Cloud Sync Connection` UI, fail-closed blank-passphrase guard, and pure-JVM `SecretProtector` + `AndroidKeystoreSecretProtector` (`aimks1:`). |
| **`v1.1.1` P2** ✅ | [#9](https://github.com/BrianV1981/aim-recorder/issues/9) (Closed `086edb7`) | **Studio Vault Isolation, `ON_STOP` Re-Lock, Deletion Tombstones & Automation Guard (`REC-002`, `REC-005`, `REC-006` — SHIPPED):** Filtered locked Vault clips out of Studio + purged selections on lock, `ON_STOP` auto-re-lock with external-intent guard, `vaultLocked` inheritance across Trim/Cut/Splice, `.props/.chain_tombstones.json` signed deletion tombstones + `Int.MAX_VALUE` ledger scan, and opt-in + token-guarded `AutomationIntentReceiver`. |
| **`v1.1.1` P3** ✅ | [#10](https://github.com/BrianV1981/aim-recorder/issues/10) (Closed `6b24470`) | **Wear OS Companion Bridge Lifecycle Hardening & `:wear` Pure-JVM Unit Test Suite (`REC-008` — SHIPPED):** Pure-JVM `WearBridgeLifecyclePolicy` gating Android 14/15-safe idempotent auto-start from `AimCallListenerService.onServiceConnected()` & `MainActivity.onCreate()`, dynamic `BluetoothAdapter.ACTION_STATE_CHANGED` RFCOMM server-socket recovery, watch-memo `StandaloneSyncCoordinator` parity tests, pure-JVM `:wear` `WearPendingMemoQueue` + `WearStateBusTest` + `WearPendingMemoQueueTest` (`98/98` tests across all 3 modules), and `:wear` JUnit HTML report CI upload. |
| **`v1.1.1` P4** ✅ | [#11](https://github.com/BrianV1981/aim-recorder/issues/11) (Closed `90c4197`) | **Fail-Closed Release Signing, Obtainium Regex, Append-Safe ADB, `v1.1.1` Docs Truth & Public Repo Hygiene (`REC-004`, `REC-007`, `REC-009`, `REC-010`, `REC-011` — SHIPPED & GRADE `A` AUDITOR VERIFIED `aim-auditor@6198679`):** Fail-closed `v*` tag keystore & `apksigner` validation in `release.yml`, purged `*-release-unsigned.apk` from `v1.0.0` & `v1.1.0` GitHub Releases, tightened Obtainium `apkFilterRegEx` (`(?!.*unsigned)`), pure-JVM `AccessibilityServiceListMerger` + cross-shell append-safe `ADB_ENABLE_COMMAND`, bumped all 5+1 version locations to `v1.1.1` (`versionCode=14`) + updated `README.md` & `docs/USER_GUIDE.md`, raised Gradle heap to `-Xmx4096m` + `/artifacts/` in `.gitignore`, scrubbed tracked host paths, pruned all `25` stale `archive-fix/*` branches (`101/101` tests, CI green `52717882931`), and independently verified by `aim-auditor` (`Pass 2` `delta`, Grade `C+ → A`, `10/11` CLOSED, `0` CRIT/HIGH/MED, cleared for signed `v1.1.1` tag). |
