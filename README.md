# A.I.M. Recorder (`com.aim.recorder`) — `v1.0.0`

**Own your audio. Zero ads. Zero paywalls. Zero Google Play Services.**

A.I.M. Recorder is an open-source (Apache-2.0), single-APK Android **Call, VoIP, Field Voice Memo & Wear OS Recorder** engineered from the ground up in 100% Kotlin + Jetpack Compose for **Whisper transcription, speaker diarization, cryptographic provenance, and sovereign personal infrastructure**.

---

## Why A.I.M. Recorder Exists

Play Store call recorders are forced into broken 2-APK Helper workarounds, ad/tracker bloat (`AD_ID`), narrowband `8 kHz .amr` audio, and `$10–$240/yr` subscriptions for basic features like widgets, shake-to-mark, geotagging, silence skipping, biometric lock, and watch capture. **A.I.M. Recorder ships all of them free, open-source, and completely offline-first:**

| Capability | A.I.M. Recorder `v1.0.0` (Apache-2.0) | Typical Paid Competitors |
|---|---|---|
| **Single-APK Call & VoIP Capture** | Native `AimCallListenerService` (`TYPE_WINDOW_STATE_CHANGED` only, `canRetrieveWindowContent=false`) | Split 2-APK Play Store Helper hack |
| **Whisper-First Real-Time DSP** | Pure-Kotlin 80 Hz HPF + split `-18 LUFS` Call AGC / Studio Memo AGC + `tanh` limiter (`+12.8%–13.9%` more diarized words vs. 8 kHz `.amr`) | Raw narrowband 8 kHz `.amr` |
| **Multi-Codec Pro Audio** | Locked default `AAC-LC (.m4a @ 48 kbps / 32 kHz)` + `Opus (.ogg @ 24k)` + pure-Kotlin RFC 9639 lossless `FLAC (.flac)` | Paywalled IAP |
| **Pre-Roll "Audio Dashcam"** | `30s / 60s / 180s` circular PCM-16 RAM buffer (`0` flash wear until Save) + seamless call preemption | `$5–$30` separate app |
| **Instant Triggers & Widgets** | Shake-to-Mark haptic bookmarks, `1×1` & `4×1` 6-theme Home Widgets, Quick Tile, Public Automation Intent API (Tasker, MacroDroid, Bluetooth buttons, Android Auto) | `$5–$30/yr` paywall |
| **Field Evidence & Studio Pro** | Opt-in one-shot GPS Geotagging (`Schema v2.1`), timestamped job-site photo attachments (`.props/media/*.jpg`), pure-JVM Silence Skipping VAD, USB-C/BT external mic routing | `$10–$30/yr` paywall |
| **Zero-Trust Privacy & Provenance** | Local `BiometricPrompt` App & Private Vault lock, SHA-256 tamper-evident provenance hash chain + verifier, optional standalone WebDAV/S3 export with `AES-256-GCM` | Paid lock; zero provenance chain |
| **Wear OS Companion (`:wear`)** | Standalone offline wrist recorder + ProtoLayout Quick Tile + live phone-call remote over 100% FOSS Bluetooth RFCOMM | `$5–$100/yr` SaaS |
| **Telemetry, Ads & Play Services** | **Zero** (`0` ads, `0` trackers, `0` Play Services — F-Droid reproducible ready) | Ad SDKs + cloud lock-in |

---

## Install & Distribution

- **GitHub Releases (Direct Sideload + Verified Checksums):** Download `aim-recorder-v1.0.0-*.apk` (and optional `aim-recorder-wear-v1.0.0-*.apk`) from [GitHub Releases](https://github.com/BrianV1981/aim-recorder/releases) and verify against `SHA256SUMS.txt`.
- **Obtainium (Automatic GitHub Updates):** Import [distribution/obtainium-aim-recorder.json](distribution/obtainium-aim-recorder.json) (Phone) or [distribution/obtainium-aim-recorder-wear.json](distribution/obtainium-aim-recorder-wear.json) (Wear OS).
- **F-Droid Metadata:** Complete reproducible Fastlane metadata lives in [fastlane/metadata/android/en-US/](fastlane/metadata/android/en-US/) with `dependenciesInfo` disabled and zero proprietary blobs.

---

## Architecture & Multi-Module Layout

- **`:app` (`com.aim.recorder`, `minSdk 24`, `targetSdk 36`):** 100% Kotlin + Jetpack Compose with 6 canonical A.I.M. themes (`Emerald Matrix`, `Pure OLED Black`, `Daylight Crisp`, `Classic AIM Navy`, `Cyber Amethyst`, `Tactical Amber`) and press-any-button Matrix scramble.
- **`:wear-protocol` (Pure JVM):** Length-prefixed CRC-32 framed protocol shared by phone and watch for chunked wrist memo sync and live phone-call remote control.
- **`:wear` (`com.aim.recorder.wear`, `minSdk 30`, `targetSdk 36`):** Compose for Wear OS companion app (Pure OLED Black + Emerald Matrix) with offline `AAC-LC 48k` capture, ProtoLayout Quick Tile, and FOSS Bluetooth RFCOMM phone bridge.

### Open Storage & A.I.M. Ecosystem Pipeline

Recordings write atomically to `/storage/emulated/0/Documents/AIMRecorder/All/` with Schema `v2.1` `.props/<stem>.json` sidecars (`sha256`, `provenance`, `location`, `bookmarks[]`, `notes`) and `.props/media/*.jpg` evidence photos:

1. **[`aim-recorder`](https://github.com/BrianV1981/aim-recorder)** captures Whisper-first `.m4a`/`.ogg`/`.flac` audio + `.props` sidecars and broadcasts `com.aim.recorder.ACTION_RECORDING_FINALIZED`.
2. **[`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup)** instantly bundles new recordings, sidecars, and SMS/MMS/RCS deltas into encrypted Delta ZIP archives.
3. **[`aim-calendar`](https://github.com/BrianV1981/aim-calendar)** runs local Whisper `large-v3` + Pyannote speaker diarization into searchable Daily Notes and LanceDB memory — **infinite minutes, `$0/month` forever**.

---

## Building & Testing Locally

```bash
# Run all pure-JVM unit tests across :wear-protocol, :app, and :wear
./gradlew :wear-protocol:test :app:testDebugUnitTest :wear:testDebugUnitTest

# Assemble Phone + Wear OS APKs
./gradlew :app:assembleDebug :wear:assembleDebug
```

## Documentation

- [Sovereign User Guide](docs/USER_GUIDE.md) — 60-second setup, DSP profiles, Pre-Roll Dashcam, Automation Intents, Field Evidence, Privacy Vault & Wear OS pairing.
- [Empirical Audio Benchmarks](docs/BENCHMARKS.md) — Live Galaxy S23 Whisper/Pyannote A/B word recovery vs. TalkerACR, codec sizing, and Pre-Roll RAM math.
- [Competitive Paywall Audit & Sovereign Moat Blueprint](memory-wiki/pages/competitive_moat_blueprint.md)

<!-- AIM_COFFEE_START -->
## ☕ Built by One Person — Not a SaaS

> **Own your stack. Don’t rent a seat.**

I’m a solo developer — no corporate budget, no VC runway, no product team. I build and ship the **A.I.M. Ecosystem** in the open so more of us can own our stack instead of renting every layer until the terms change.

| Principle | What It Means Here |
| :--- | :--- |
| **Own your stack. Don’t rent a seat.** | Local, open-source infrastructure beats another meter, seat fee, or feature gate. |
| **Ask, don’t thrash.** | Agents should consult the Operator, their tools, and shared memory instead of blindly thrashing a repo until something sticks. |

**Why this stays open source:**

- **Paywall fatigue & rug-pulls are real.** Too many of us have built a daily workflow only to watch the good parts get metered, gated, or deprecated because someone else’s roadmap shifted. When a tool you rely on stops being *yours*, you rebuild — locally and portably.
- **“Just $X/seat/month” adds up fast.** Multiply that across every CLI, model host, browser, and dashboard, and independence dies by a thousand subscriptions.
- **Hope, not hype.** Share the wrenches. Keep the soul of the stack on your own machine.

**Apache-2.0** means you can self-host, audit, fork, and walk away with the code — with clear patent and brand boundaries (see [LICENSE](LICENSE) and [NOTICE](NOTICE)). If these tools save you time or seat fees, a coffee is optional gratitude — never required access:

<p align="center">
  <a href="https://buymeacoffee.com/brianv1981" target="_blank" rel="noopener noreferrer">
    <img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy Me A Coffee" height="44" />
  </a>
  &nbsp;&nbsp;
  <a href="https://github.com/BrianV1981/aim-connect" target="_blank" rel="noopener noreferrer">
    <img src="https://img.shields.io/badge/FLAGSHIP_COCKPIT-AIM--Connect-00FFA3?style=for-the-badge&logo=github&logoColor=050505&labelColor=050505" alt="AIM-Connect on GitHub" height="44" />
  </a>
</p>
<p align="center">
  <sub>Explore the flagship browser/mobile AI fleet cockpit: <a href="https://github.com/BrianV1981/aim-connect"><strong>AIM-Connect</strong></a> · <a href="https://brianv1981.github.io/aim-connect/"><strong>Live Interactive Demo</strong></a> · <a href="https://github.com/BrianV1981/aim-ecosystem"><strong>Full A.I.M. Ecosystem</strong></a></sub>
</p>
<!-- AIM_COFFEE_END -->

## License

Licensed under the **Apache License, Version 2.0** — see [`LICENSE`](./LICENSE) and [`NOTICE`](./NOTICE) (including Section 6 trademark protections for `"A.I.M."`, `"A.I.M. Recorder"`, and `"A.I.M. Ecosystem"`).
