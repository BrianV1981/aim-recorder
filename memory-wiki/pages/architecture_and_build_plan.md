# A.I.M. Recorder (`com.aim.recorder`) — Architecture, DSP Pipeline & Phased Build Plan

> **Updated:** 2026-12-28
> **Locked Codec Default:** **`AAC-LC (.m4a, 48 kbps)`** (Operator-approved `2026-12-28`), with optional `Opus (.ogg, 24 kbps)` and legacy `AMR (.amr)` modes.

---

## 1. Strategic Mission: Why `aim-recorder` Blows Talker ACR Out of the Water

Live forensic inspection of Talker ACR (`com.talker.acr` + `TalkerACRHelper_1.0.32.apk`) on Samsung Galaxy S23 (`Android 14/15`) exposed every architectural compromise forced by Play Store monetization:

| Talker ACR Limitation | `aim-recorder` (`com.aim.recorder`) Advantage |
|---|---|
| **Split 2-App Hack** (`com.talker.acr` + sideloaded `TalkerACRHelper`) forced by Play Store Accessibility bans | **Single Apache-2.0 APK:** Sideloaded via GitHub/ADB/F-Droid, so `AimCallListenerService` (`AccessibilityService`) lives natively inside `com.aim.recorder`. Half the install friction, half the battery exemptions. |
| **Ads, Trackers & Paywalls** (`AD_ID`, `ACCESS_ADSERVICES_*`, Play `BILLING`, paywalled cloud backup, PIN lock, VoIP tweaks) | **Zero Ads, Zero Trackers, Zero Paywalls:** Zero Play Services, zero ad SDKs, every pro feature (DSP, bookmarks, VoIP, biometric lock, sync triggers) free forever under Apache License 2.0. |
| **Narrowband 8 kHz `.amr` Default** (1999 telephony codec, muffled far-end voices, higher Whisper WER) | **AI-First DSP + Modern `.m4a` (`48 kbps` AAC-LC):** 16–48 kHz PCM capture → 80 Hz High-Pass Filter → Adaptive Software AGC (+12–18 dB quiet far-end lift) → Soft Limiter → native hardware `MediaCodec` `.m4a`. |
| **Unindexed Raw Audio Files** (manual scrubbing to find quotes/addresses) | **Live In-Call Timestamped Bookmarks & Inline Notes:** Tap floating pill or notification action mid-call to record `{"offset_ms": ..., "label": ...}` inside `.props/*.json` v2 so `aim-calendar` highlights key moments automatically. |
| **Blind Trial-and-Error Per-Phone Settings** | **30-Second Audio Calibration Wizard:** Empirically tests `VOICE_RECOGNITION`, `VOICE_COMMUNICATION`, `MIC`, and `UNPROCESSED` on the user's exact handset and locks the best SNR profile. |
| **Phone Calls Only** (weak memo UX) | **Dual-Engine: Call/VoIP + 1-Tap Field Voice Memos:** Dedicated Quick Settings tile & Lock Screen shortcut for job-site walk-throughs, estimates, and car thoughts — all entering the same transcription pipeline. |

---

## 2. Honest Non-Root Android 14/15 Capture Reality

- Direct baseband `MediaRecorder.AudioSource.VOICE_CALL` requires system/root `CAPTURE_AUDIO_OUTPUT` (unavailable to non-root apps, even via ADB).
- On non-root Android 10–15 handsets (like Galaxy S23), holding an active `AccessibilityService` (`AimCallListenerService`, minimal `TYPE_WINDOW_STATE_CHANGED`) allows `AudioRecord` (`VOICE_RECOGNITION` / `VOICE_COMMUNICATION` / `MIC`) to retain concurrent microphone capture during active phone/VoIP calls, picking up the remote party via earpiece acoustic coupling boosted by our Adaptive AGC DSP stage.
- **Known Non-Root Boundary:** Bluetooth headset two-way recording remains hardware-restricted by Android's SCO routing on non-root devices (explicitly documented in-app via `ⓘ` info bubbles so users aren't misled).

---

## 3. System Architecture & Module Layout

```text
app/src/main/java/com/aim/recorder/
├── capture/
│   ├── AimCallListenerService.kt       # Minimal AccessibilityService (audio focus + VoIP window detect)
│   ├── TelephonyCallMonitor.kt         # TelephonyCallback (API 31+) + PhoneStateListener fallback
│   ├── RecordingForegroundService.kt   # foregroundServiceType="microphone" + live Pause/Bookmark/Stop notification
│   └── RecordingRulesEngine.kt         # Pure-JVM Allowlist/Blocklist, min-duration discard, cellular/VoIP rules
├── dsp/
│   ├── AudioDspPipeline.kt             # Orchestrates pure-Kotlin PCM-16 frame processing + RMS dB meter
│   ├── BiquadHighPassFilter.kt         # 80 Hz 2nd-order Butterworth HPF (kills rumble/wind/handling noise)
│   ├── TwoPassCallMasterer.kt          # Pure-JVM 4-stage post-hangup call masterer (K-weighted bilateral leveler + dynamic spectral tilt + SNR guard)
│   ├── WienerSpectralDenoiser.kt       # Pure-JVM O(1) 512-pt STFT 2D broadband Wiener denoiser (-16 dB white-fuzz removal + 6.8 kHz taper)
│   ├── AdaptiveAgcProcessor.kt         # Live dB-domain studio memo AGC (+14 dB, -48 dB gate) & soft-knee fallback
│   └── SoftClipLimiter.kt              # Smooth tanh limiter preventing near-end clipping
├── codec/
│   ├── AudioStreamEncoder.kt           # Interface for streaming PCM -> compressed audio + SHA-256
│   ├── AacM4aEncoder.kt                # Default: MediaCodec AAC-LC + MediaMuxer (.m4a @ 48 kbps, 32 kHz mono)
│   ├── OpusOggEncoder.kt               # Optional: MediaCodec Opus (.ogg @ 24 kbps)
│   └── AmrCompatEncoder.kt             # Optional: Legacy .amr compatibility encoder
├── storage/
│   ├── RecordingStorageManager.kt      # Atomic writes to /sdcard/Documents/AIMRecorder/All/ + .props/
│   ├── SidecarMetadataModels.kt        # Schema v2 .props/*.json (compatible with TalkerACR parsers + bookmarks)
│   └── AimBackupHandshake.kt           # Secure local broadcast/MediaStore notify for aim-mobile-backup instant sync
├── calibration/
│   └── AudioCalibrationEngine.kt       # Pure-JVM SNR / clipping analyzer powering 30s Calibration Wizard
└── ui/
    ├── theme/Theme.kt                  # Shared aim-connect V4 Emerald Matrix 4-theme design system (Inter + JetBrains Mono)
    ├── components/AimComponents.kt     # AimGlassCard, AimMonospacePill, AimInfoBubble, LiveWaveformCanvas
    └── screens/
        ├── RecordingsFeedScreen.kt     # Waveform playback, bookmark jump markers, search, inline notes, sync pill
        ├── VoiceMemoStudioScreen.kt    # 1-tap Field Memo recorder, live waveform, bookmark button, tags
        └── SettingsScreen.kt           # 4-tab rail: Capture | Audio DSP | Rules | System (+ Calibration Wizard & 1-tap ADB cmd)
```

---

## 4. Open Storage & `.props/*.json` Schema v2 Contract

- **Canonical Folder:** `/storage/emulated/0/Documents/AIMRecorder/All/` (plus `.props/`).
- **Filename Patterns:**
  - Cellular: `phone_YYYYMMDD-HHMMSS_<sanitized_number>.m4a`
  - VoIP: `voip_<app>_YYYYMMDD-HHMMSS_<contact>.m4a`
  - Field Memo: `memo_YYYYMMDD-HHMMSS_<slug>.m4a`
- **Atomic Sidecar (`.props/<stem>.json`):**
  ```json
  {
    "schema_version": "2.0",
    "recorder": "aim-recorder",
    "recorder_version": "0.1.0",
    "source_type": "cellular",
    "direction": "incoming",
    "phone_number": "+17276411296",
    "contact_name": "Jane Doe",
    "started_at_iso": "2026-12-28T15:01:19Z",
    "duration_ms": 992000,
    "codec": "aac_m4a",
    "bitrate_bps": 48000,
    "sample_rate_hz": 32000,
    "audio_source": "VOICE_RECOGNITION",
    "dsp_agc_db": 14,
    "sha256": "<64-char hex>",
    "bookmarks": [
      {"offset_ms": 252000, "label": "Quote price & address"}
    ],
    "notes": ""
  }
  ```

---

## 5. Phased Build Roadmap

1. **Phase 1 (`v0.1.0`) — Android Project Scaffold + Pure-JVM DSP & Rules Engine (TDD):**
   - Bootstrap Gradle Kotlin/Compose project (`applicationId = "com.aim.recorder"`, `minSdk = 24`, `targetSdk = 36`, pinned `androidx.fragment:fragment-ktx:1.8.6`, bundled offline `Inter` + `JetBrains Mono`, Emerald Matrix V4 4-theme palette).
   - Implement & unit-test `BiquadHighPassFilter`, `AdaptiveAgcProcessor`, `SoftClipLimiter`, `AudioDspPipeline`, `RecordingRulesEngine`, `SidecarMetadataModels`, and `AudioCalibrationEngine` (pure JVM, zero Android Context required).
2. **Phase 2 (`v0.2.0`) — Live Call Capture, `AimCallListenerService` & `.m4a` (`48 kbps`) Encoder:**
   - Implement `AimCallListenerService`, `TelephonyCallMonitor`, `RecordingForegroundService` (`microphone`), `AacM4aEncoder` (`48 kbps` default), and atomic `/sdcard/Documents/AIMRecorder/All/` + `.props/*.json` writer.
   - Verify live on Brian's Samsung Galaxy S23 (`dev-phone`): ADB 1-command enablement, real call recording test, and Whisper transcription A/B benchmark vs. Talker ACR `.amr`.
3. **Phase 3 (`v0.3.0`) — Field Voice Memo Studio, Live Bookmarks, VoIP & Calibration Wizard:**
   - Add 1-Tap Field Voice Memo screen + Quick Settings tile, floating in-call Pause/Bookmark pill, VoIP window detection (WhatsApp/Signal/Teams/Zoom/Telegram/Meet), and the 30-second Audio Calibration Wizard.
4. **Phase 4 (`v0.4.0`) — `aim-mobile-backup` Seamless Handshake & `aim-calendar` Bookmark Ingestion:**
   - Coordinate via A-Mail with `aim-mobile-backup` (`v0.6.0`) to auto-discover `Documents/AIMRecorder/All` alongside `TalkerACR` and listen for `aim-recorder` instant-complete triggers; coordinate with `aim-calendar` to surface `bookmarks[]` in Daily Notes.
5. **Phase 5 (`v0.5.0`) — Optional Standalone `SyncDestination` Export & Public Release:**
   - Optionally embed the pluggable `SyncDestination` module (WebDAV / S3 / Cloud PKCE + AES-256-GCM) for standalone open-source users, add GitHub Release signed APKs & Obtainium/F-Droid metadata.

See also: [apple_ios_and_ecosystem_strategy.md](apple_ios_and_ecosystem_strategy.md).
