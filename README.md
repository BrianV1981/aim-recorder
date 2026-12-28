# A.I.M. Recorder (`com.aim.recorder`)

Open-source, zero-paywall, single-APK Android 14/15 **Call, VoIP, and Field Voice Memo Recorder** built in 100% Kotlin and Jetpack Compose (`aim-connect` V4 Emerald Matrix design system).

Engineered as a sovereign replacement for ad-laden, split-Helper call recorders (like Talker ACR), featuring:
- **Single MIT APK:** Native `AccessibilityService` + `AudioRecord` — zero Play Store restrictions, zero split Helper APK, zero `AD_ID` / `BILLING` / Google Play Services bloat.
- **AI-First Audio DSP:** 16–48 kHz PCM capture → 80 Hz High-Pass Filter → Adaptive Software AGC (boosting far-end voice clarity) → Soft Limiter → hardware-accelerated **`AAC-LC (.m4a, 48 kbps)`** default (plus optional `Opus .ogg` & legacy `.amr`).
- **Live In-Call Bookmarks & Field Voice Memos:** Drop timestamped bookmarks during calls and record 1-tap field/job-site memos from the Lock Screen or Quick Settings tile.
- **Open Storage Contract:** Writes recordings and rich `v2` `.props/*.json` sidecars (including `bookmarks[]` and `sha256`) atomically to `/storage/emulated/0/Documents/AIMRecorder/All/` for zero-lock-in playback and seamless auto-discovery by [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup).

See [HANDOFF.md](HANDOFF.md) and [memory-wiki/index.md](memory-wiki/index.md) for the complete phased build plan and ecosystem architecture.
