# A.I.M. Recorder (`com.aim.recorder`) — Sovereign User Guide

A.I.M. Recorder is a zero-ad, zero-paywall, single-APK Android 14/15 **Call, VoIP, and Field Voice Memo Recorder** engineered for Whisper speech transcription, speaker diarization, and seamless automatic backup via [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup) into [`aim-calendar`](https://github.com/BrianV1981/aim-calendar).

---

## 1. 60-Second Setup (No Second Helper APK Needed)

1. Install the signed/debug `aim-recorder` APK.
2. Open the **Calibrate** tab → **Single-APK Call Capture Setup**:
   - **Grant Mic & Phone:** Allows audio recording, cellular call detection, caller ID lookup, and live recording notification controls.
   - **Grant All Files:** Allows atomic writes directly into `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/` so `aim-mobile-backup` auto-discovers recordings immediately.
   - **Enable Accessibility:** Turn on **A.I.M. Call Audio Listener** (uses strictly minimal `TYPE_WINDOW_STATE_CHANGED` with `canRetrieveWindowContent="false"` — never reads screen text or passwords).
   - **Exempt Battery:** Prevents Samsung One UI / Android Doze from sleeping the call monitor.
3. **Optional 1-Command ADB Accessibility Activation** (avoids Android 13+ Restricted Settings friction):
   ```bash
   # Preserve any existing enabled accessibility services!
   adb shell settings put secure enabled_accessibility_services com.aim.recorder/.capture.AimCallListenerService
   ```

---

## 2. Default Whisper-First Audio & DSP Settings

Out of the box, A.I.M. Recorder ships ready for immediate daily use:
- **Locked Default Codec:** **`AAC-LC (.m4a)` at `48 kbps` / `32 kHz` mono** (~21.6 MB/hour — crisp vocal harmonics for Whisper & diarization at tiny file sizes).
- **80 Hz Butterworth High-Pass Filter (`ON`):** Strips wind rumble, AC hum, and pocket/handling thumps.
- **Noise-Gated Adaptive Far-End AGC (`ON`, `+14 dB` default, adjustable `+6..+20 dB`):** Gently lifts quiet far-end earpiece voices (`250 ms` smooth release), pulls back instantly (`5 ms` fast attack) when you speak loudly near the mic, and gates silence below `-48 dBFS` so room hiss is never amplified.
- **Smooth `tanh` Soft-Clip Limiter (`ON`):** Linear below `0.85` (zero normal distortion), smoothly bounds loud near-end peaks below `0.98` to prevent clipping.

### Run the 10-Second Audio Calibration Wizard
Open the **Calibrate** tab → tap **Run 10-Second Calibration Sweep** → speak a few normal words with a brief pause. The engine scores `Voice Recognition`, `Voice Communication`, `Standard Microphone`, and `Unprocessed` on your exact handset for SNR and clipping, then lets you apply the optimal profile in 1 tap.

---

## 3. Non-Root Android Bluetooth Limitation (Honest Reality)

On non-root Android 10–15 handsets, Android's Bluetooth SCO audio router restricts third-party apps from capturing the remote party over Bluetooth headsets. For clear two-way call capture, use the **handset earpiece** or **speakerphone**.

---

## 4. Instant Capture Triggers (`v0.4.0`)

### Pre-Roll "Audio Dashcam" Circular RAM Buffer (`30s / 60s / 180s`)
- Arm Dashcam mode from the **Studio** tab (`Arm Audio Dashcam`) or the **4×1 Home Screen Widget** (`ARM 60s`).
- Audio loops continuously in a pure-RAM PCM-16 ring buffer (`30s ≈ 1.9 MB`, `60s ≈ 3.8 MB`, `180s ≈ 11.5 MB`) with **zero flash storage wear** until triggered.
- Tap **Save Last 60s** (in Studio, notification shade, widget, Quick Tile, or Automation Intent) to retroactively flush the buffered audio through Whisper-first DSP into an `.m4a` file, stamp a `Pre-Roll Trigger` bookmark at the exact trigger moment, and seamlessly continue recording live until you tap **Stop**.
- Incoming cellular or VoIP calls automatically preempt Dashcam mode so calls always capture cleanly.

### Shake-to-Mark Eyes-Free Haptic Bookmarks
- Enabled by default (`Settings → Capture → Shake-to-Mark Bookmarks`, configurable `Sensitive / Balanced / Firm` with a `1.8s` debounce cooldown).
- Deliberately shake the handset mid-call or mid-memo to stamp a timestamped `Shake Mark` into `.props/<stem>.json` with a crisp `45 ms` haptic confirmation pulse — without waking or looking at the screen.

### `1×1` & `4×1` Home Screen Widgets + Quick Settings Tile
- **1×1 `A.I.M. Memo` Widget:** Instant 1-tap background Field Voice Memo start/stop (or Pre-Roll save when armed), dynamically themed to your active 6-theme A.I.M. palette.
- **4×1 `A.I.M. Studio Bar` Widget:** Live status header + `MEMO / STOP`, `+MARK`, and `ARM / SAVE Pre-Roll` buttons.
- **Quick Settings Tile:** Swipe down Android Quick Settings → **Edit** → add the **A.I.M. Memo** tile for lock-screen / any-screen memo capture.

### Public Automation Intent API (Tasker, MacroDroid, Bluetooth Buttons & Android Auto)
Enable or disable in `Settings → Capture → Public Automation Intent API` (default `ON`). Target package: `com.aim.recorder`, explicit receiver: `com.aim.recorder/.capture.AutomationIntentReceiver`.

| Action | Optional Extras | Effect |
|---|---|---|
| `com.aim.recorder.intent.START_MEMO` | `memo_slug` or `title` or `label` (String) | Starts background Field Voice Memo |
| `com.aim.recorder.intent.STOP` | — | Stops active recording or disarms Pre-Roll |
| `com.aim.recorder.intent.ADD_BOOKMARK` | `label` (String) | Drops live bookmark + haptic pulse |
| `com.aim.recorder.intent.ARM_PREROLL` | `duration_sec` (Int/String, `10..300`) | Arms Pre-Roll Audio Dashcam RAM buffer |
| `com.aim.recorder.intent.SAVE_PREROLL` | `memo_slug` / `title`, `label` (String) | Retroactively flushes Pre-Roll buffer to `.m4a` + continues live |

#### Copy-Paste Automation Recipes
- **ADB Quick Test:**
  ```bash
  adb shell am broadcast -a com.aim.recorder.intent.START_MEMO -n com.aim.recorder/.capture.AutomationIntentReceiver --es memo_slug "site_walk"
  adb shell am broadcast -a com.aim.recorder.intent.ADD_BOOKMARK -n com.aim.recorder/.capture.AutomationIntentReceiver --es label "Key Quote"
  adb shell am broadcast -a com.aim.recorder.intent.STOP -n com.aim.recorder/.capture.AutomationIntentReceiver
  ```
- **Tasker (`Send Intent` Action):** Action = `com.aim.recorder.intent.SAVE_PREROLL`, Package = `com.aim.recorder`, Class = `com.aim.recorder.capture.AutomationIntentReceiver`, Target = `Broadcast Receiver`, Extra = `label:Car Idea`.
- **MacroDroid (`Send Intent` Action):** Target = `Broadcast`, Action = `com.aim.recorder.intent.START_MEMO`, Package = `com.aim.recorder`, Class = `com.aim.recorder.capture.AutomationIntentReceiver`. Bind to **Bluetooth Media Button Double-Click**, **Flic Button**, or **Volume Key Long-Press** (via Key Mapper).
- **Android Auto / Google Assistant Voice Routine:** Create a Google Assistant Routine (`"Hey Google, start A.I.M. memo"` or `"Save last minute"`) that invokes a Tasker/MacroDroid shortcut firing `START_MEMO`, `ARM_PREROLL` (on Car Bluetooth connect), or `SAVE_PREROLL` completely hands-free!

---

## 5. Field Evidence & Studio Pro (`v0.5.0`)

- **Opt-In One-Shot GPS Geotagging (`Schema v2.1`):** Enable in `Settings → Capture → Opt-In GPS Geotagging`. Captures a single one-shot `lat/lon`, accuracy, and street/city label via native Android `LocationManager` + `Geocoder` strictly when a recording begins (zero background GPS tracking when idle; zero Google Play Services).
- **Timestamped Bookmark Photo Evidence (`.props/media/`):**
  - **Mid-Memo:** Tap **Snap Timestamped Evidence Photo** in the **Studio** tab to capture a job-site photo (roof damage, meter reading, whiteboard) tied to the exact recording offset.
  - **In Feed:** Tap **+Photo** at the current playhead, or tap any bookmark's Edit icon to **Snap Photo** / **Pick Photo**. Photos are compressed to JPEG (`<= 1600px`, quality 85), stored atomically in `.props/media/<stem>_<offset_ms>.jpg`, linked in `bookmarks[].attachment`, and previewable inline.
- **Silence Skipping VAD (Field Memos):** Enable in `Settings → DSP → Skip Dead Air in Field Memos` (`-50 / -44 / -38 dBFS` threshold) to trim long dead-air stretches during lectures and site walkthroughs while keeping a `100 ms` pre-speech lead-in and `600 ms` hangover tail so words are never clipped.
- **External USB-C & Bluetooth Mic Routing:** Select `Auto (Best)`, `Built-in Mic`, `USB-C Mic` (Rode/DJI/Lavalier), or `Bluetooth Mic` in `Settings → Capture` for Field Voice Memos.
- **Multi-Codec Pro Modes:** Default remains **`AAC-LC (.m4a @ 48 kbps / 32 kHz)`** for Whisper clarity; switch anytime in `Settings → Capture` to **`Opus (.ogg @ 24 kbps / 48 kHz)`** (API 29+) or pure-Kotlin lossless **`FLAC (.flac)`** (RFC 9639 bit-exact).

---

## 6. Zero-Trust Privacy Vault & Cryptographic Provenance (`v0.6.0`)

- **Biometric / Device-Credential App & Private Vault Lock:** Enable **Require Biometric / PIN to Open App** in `Settings → Vault` (powered by local Android `BiometricPrompt`, zero Play Services). Mark any recording **Vault** in the Feed tab to hide it behind biometric authentication and exclude it from automatic external sync broadcasts unless explicitly opted in.
- **Tamper-Evident Provenance Hash Chain (`prev_sha256`):** Each recording's audio `sha256`, UTC ISO timestamp, duration, and sequence number are cryptographically chained into `provenance: {chain_seq, prev_sha256, chain_hash}` inside `.props/<stem>.json`. Tap **Verify Provenance Chain** in `Settings → Vault` to audit every recording on disk and immediately flag any altered audio bytes or metadata.
- **Optional Standalone `SyncDestination` Export (WebDAV / S3 + `AES-256-GCM`):** For standalone users running `aim-recorder` without `aim-mobile-backup`, configure WebDAV (Nextcloud/Synology) or any S3-Compatible endpoint (Cloudflare R2, MinIO, Backblaze B2, AWS S3) in `Settings → Vault` with optional client-side `AES-256-GCM` (`AIMV1`, PBKDF2-HMAC-SHA256 120k iterations) `.aimenc` encryption before upload.

---

## 7. Wear OS Companion App (`com.aim.recorder.wear`, `v0.7.0`)

- **Standalone Offline Wrist Memo Recorder + Wear Tile:** Install `aim-recorder-wear-v0.7.0-debug.apk` on your **Samsung Galaxy Watch** or **Pixel Watch** (Wear OS 3+, `minSdk 30`). Add the **A.I.M. Wrist Memo** Tile for 1-swipe offline `AAC-LC (.m4a @ 48 kbps)` wrist capture with haptic start/bookmark/stop confirmation.
- **100% FOSS Bluetooth RFCOMM Sync (Zero Play Services):** Enable **Wear OS Companion Bridge** in `Settings → Capture` on your phone. When your watch is paired via Bluetooth, offline wrist memos transfer automatically with CRC-32 chunk verification and SHA-256 deduplication straight into `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/*.json` (preserving wrist bookmarks, sealing into the provenance chain, and triggering `aim-mobile-backup`).
- **Live Phone-Call Wrist Remote:** During an active phone call or memo, your watch mirrors live elapsed time and bookmark count with 1-tap **Pause / +Mark / Stop** wrist controls.

---

## 8. Reviewing Feed, Date Dividers, Manual Delete & Non-Destructive Studio Editor (`v1.1.0`)

- **Date Dividers (`Settings → Capture → Group Feed by Date`):** Groups your Feed chronologically by local day (`TODAY`, `YESTERDAY`, calendar date) so multi-day call and job-site histories are immediately scannable.
- **Explicit Manual Delete:** Expand any recording in Feed and tap **Delete** (confirmation-guarded) to remove the audio file, `.props/<stem>.json`, and attached `.props/media/*` photos. A.I.M. Recorder still never auto-deletes recordings silently.
- **Non-Destructive Clip Editor & Splicer (Studio Tab or `Edit` from Feed):** Trim start/end, cut out middle dead air, or splice 2+ recordings together with smooth crossfades and automatic bookmark timestamp remapping — powered natively by Android `MediaExtractor` + `MediaCodec` (zero FFmpeg bloat). Every edit writes a **new derived recording** (`derived_from_sha256`) with a fresh provenance seal, leaving your original sealed recordings untouched.
- **Reviewing in the Feed Tab:** Search by caller, filename, note text, or bookmark label; tap any recording to scrub playback, jump directly to bookmark markers, inspect geotags & evidence photo thumbnails, toggle Private Vault protection, nudge/rename/delete bookmarks inline, or save inline notes directly into `.props/<stem>.json`.

---

## 8. Open Storage & `aim-mobile-backup` Handshake

- **Folder:** `/storage/emulated/0/Documents/AIMRecorder/All/`
- **Sidecars:** `.props/<stem>.json` (Schema `v2.0` with `sha256`, `bookmarks[]`, `notes`, `dsp_agc_db`, plus TalkerACR-compatible aliases).
- **Instant Sync:** On atomic finalization (including post-hangup `CallLog` caller ID enrichment), A.I.M. Recorder broadcasts `com.aim.recorder.ACTION_RECORDING_FINALIZED` directly to `com.aim.mobilebackup` (`v0.5.4+`) to queue an immediate incremental backup.
- **Zero Silent Auto-Deletes:** A.I.M. Recorder never auto-deletes finalized user recordings.
