# A.I.M. Recorder — Empirical Whisper & Pyannote Audio Benchmarks

> **Test Handset:** Samsung Galaxy S23 (`SM-S911U`, Android 14/15, non-root, single-APK `com.aim.recorder`)
> **Downstream Pipeline:** [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup) (Delta ZIP) → [`aim-calendar`](https://github.com/BrianV1981/aim-calendar) (local Whisper `large-v3` + Pyannote speaker diarization)
> **Control Baseline:** Legacy TalkerACR (`8 kHz` narrowband `.amr`, split Play Store + sideloaded Helper APK)

---

## 1. Live Cellular Call A/B: Whisper Word Recovery & Diarization

Real cellular calls were captured concurrently on the Galaxy S23 (`SM-S911U`) using `aim-recorder`'s split cellular DSP profile (`80 Hz` Butterworth HPF → `-18 LUFS` noise-gated Adaptive AGC `+28 dB`, `-64 dBFS` gate, `3 ms` attack / `180 ms` release → `0.89` `tanh` soft-clip limiter → `48 kbps / 32 kHz` AAC-LC `.m4a`) versus narrowband `8 kHz` `.amr` (TalkerACR) and evaluated through the identical local Whisper `large-v3` + Pyannote diarization pipeline:

| Live Call Trial | TalkerACR (`8 kHz .amr`) | A.I.M. Recorder (`48k / 32 kHz .m4a` + `-18 LUFS` Call DSP) | Word Recovery Delta |
|---|---:|---:|---:|
| **Call Trial A (Multi-minute two-way cellular)** | `327` diarized words | **`369` diarized words** | **`+42` words (`+12.8%`)** |
| **Call Trial B (Short cellular check-in)** | `36` diarized words | **`41` diarized words** | **`+5` words (`+13.9%`)** |

**Why the gap occurs:**
1. **32 kHz vs. 8 kHz Bandwidth:** Narrowband `8 kHz` AMR rolls off all vocal energy above `~3.4 kHz`, obliterating sibilants (`s`, `f`, `th`, `t`) that Whisper relies on to disambiguate names, numbers, and addresses. `32 kHz` AAC-LC preserves crisp speech harmonics up to `16 kHz`.
2. **Split Call vs. Memo DSP:** Far-end earpiece bleed on non-root Android is typically `18–30 dB` quieter than near-end speech. The dedicated `-18 LUFS` cellular AGC lifts quiet far-end voices cleanly (`-64 dBFS` gate avoids pumping room noise), while the `3 ms` fast attack + `0.89` `tanh` limiter prevents near-end clipping.

---

## 2. Field Voice Memo Acoustic Clarity

| Capture Mode | DSP Profile | Measured Level / Outcome |
|---|---|---|
| **A.I.M. Field Voice Memo** | `80 Hz` HPF + Studio AGC (`+14 dB`, `-48 dBFS` gate, `5 ms / 250 ms`) + `0.98` limiter | **Ranked #1 (`-27.9 dB` RMS)** — clean studio-grade intelligibility for job-site estimates and car notes |

---

## 3. Storage Efficiency & Pre-Roll RAM Footprint

### Codec Bitrate & Hourly Storage

| Codec Profile | Container | Bitrate / Rate | Approx. Size / Hour | Best Use Case |
|---|---|---:|---:|---|
| **AAC-LC (Locked Default)** | `.m4a` | `48 kbps` / `32 kHz` mono | **`~21.6 MB/hr`** | Default for calls, VoIP, memos, Whisper + Pyannote |
| **Opus Pro (API 29+)** | `.ogg` | `24 kbps` / `48 kHz` mono | **`~10.8 MB/hr`** | Ultra-compact long lectures & multi-hour field walks |
| **FLAC Lossless (RFC 9639)** | `.flac` | Pure-Kotlin 16-bit lossless (`32 kHz`) | Variable (`CONSTANT` silence compression) | Bit-exact archival evidence & acoustic analysis |

### Pre-Roll "Audio Dashcam" RAM Footprint (Zero Flash Wear While Armed)

At `32 kHz` mono PCM-16 (`64,000 bytes/sec`):

| Pre-Roll Window | Circular RAM Buffer Size | Flash Disk Writes While Armed |
|---|---:|---:|
| **`30s`** | **`1.92 MB`** (`1,920,000` bytes) | **`0 bytes/sec`** |
| **`60s` (Default)** | **`3.84 MB`** (`3,840,000` bytes) | **`0 bytes/sec`** |
| **`180s`** | **`11.52 MB`** (`11,520,000` bytes) | **`0 bytes/sec`** |

---

## 4. Reproducing Benchmarks on Your Own Handset

1. Open **A.I.M. Recorder → Calibrate → Run 10-Second Calibration Sweep** to rank all 4 Android `AudioSource` pathways (`VOICE_RECOGNITION`, `VOICE_COMMUNICATION`, `MIC`, `UNPROCESSED`) on your exact handset for SNR, noise floor, and clipping, then tap **Apply Recommended Profile**.
2. Record a 60-second test call or memo in `/storage/emulated/0/Documents/AIMRecorder/All/` and inspect the atomic `.props/<stem>.json` sidecar (`duration_ms`, `audio_source`, `dsp_agc_db`, `sha256`, `provenance`).
3. Run your local Whisper `large-v3` + Pyannote pipeline (or `aim-calendar`) against the resulting `.m4a` and compare word error rate and speaker turn separation against legacy `8 kHz .amr` captures.
