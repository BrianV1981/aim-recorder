# A.I.M. Recorder (`com.aim.recorder`) — Sovereign User Guide (`v1.1.1`)

A.I.M. Recorder is an Apache-2.0, zero-ad, zero-paywall, single-APK Android 14/15 **Call, VoIP, Field Voice Memo & Wear OS Recorder** engineered for Whisper speech transcription, speaker diarization, cryptographic provenance, and seamless automatic backup via [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup) into [`aim-calendar`](https://github.com/BrianV1981/aim-calendar).

---

## 1. 60-Second Setup (No Second Helper APK Needed)

1. Install the signed or debug `aim-recorder-v1.1.1-*.apk`.
2. Open the **Calibrate** tab → **Single-APK Call Capture Setup**:
   - **Grant Mic & Phone:** Allows audio recording, cellular call detection, caller ID lookup, and live recording notification controls.
   - **Grant All Files:** Allows atomic writes directly into `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/` so `aim-mobile-backup` auto-discovers recordings immediately.
   - **Enable Accessibility:** Turn on **A.I.M. Call Audio Listener** (uses strictly minimal `TYPE_WINDOW_STATE_CHANGED` with `canRetrieveWindowContent="false"` — never reads screen text or passwords).
   - **Exempt Battery:** Prevents Samsung One UI / Android Doze from sleeping the call monitor.
3. **Optional 1-Command Append-Safe ADB Accessibility Activation** (avoids Android 13+ Restricted Settings friction while preserving any existing enabled accessibility services on your phone; works in bash, zsh, and Windows PowerShell):
   ```sh
   adb shell 's=com.aim.recorder/.capture.AimCallListenerService; f=com.aim.recorder/com.aim.recorder.capture.AimCallListenerService; c=$(settings get secure enabled_accessibility_services); case :$c: in *:$s:*|*:$f:*) ;; :null:|::) settings put secure enabled_accessibility_services $s ;; *) settings put secure enabled_accessibility_services $c:$s ;; esac; settings put secure accessibility_enabled 1'
   ```

---

## 2. Split Call Mastering vs. Field Memo Studio DSP

Out of the box, A.I.M. Recorder runs two purpose-tuned pure-Kotlin DSP profiles:
- **Locked Default Codec:** **`AAC-LC (.m4a)` at `48 kbps` / `32 kHz` mono** (~21.6 MB/hour — crisp vocal harmonics for Whisper & diarization at compact file sizes).
- **Cellular & VoIP Calls — 4-Stage Post-Hangup Broadcast Mastering (`TwoPassCallMasterer` + `WienerSpectralDenoiser`):**
  1. **Clean Linear Live Spool:** Captures clean linear `32 kHz` PCM-16 (`80 Hz` Butterworth HPF + `0.98` safety limiter, zero live AGC gain pumping) to a crash-safe disk spool during the call.
  2. **Pass 1 K-Weighted Loudness & Spectral-Tilt Scan:** At hangup (concurrently with Android 12+ `CallLog` caller-ID enrichment), scans ITU-R BS.1770 K-weighted loudness, `2.2 kHz`/`210 Hz` spectral tilt, and `P10` noise floor in `O(1)` RAM.
  3. **Bilateral Turn Leveler & Dynamic Spectral-Tilt EQ:** Balances loud near-end/speakerphone turns (`-6 dB` tuck) and quiet far-end/distant turns (`+46 dB` default `v4` ceiling, `14..50 dB` slider, clamped by `noiseFloor + gain <= -34 dBFS` on loud job sites) toward `-19.5 LUFS` K-weighted, paired with a per-turn `1.65 kHz` dynamic high-shelf (`±4.0 dB`).
  4. **Pure-JVM `512`-pt STFT Wiener Spectral Denoiser:** Removes broadband thermal hiss (`-16 dB`) with a `6.8 kHz` ultrasonic taper and `0.89` `tanh` soft ceiling before encoding and sealing into `ProvenanceChainLedger`.
- **Field Voice Memos — Crisp Real-Time Studio DSP:** `80 Hz` Butterworth HPF + noise-gated real-time Adaptive AGC (`+14 dB` default, adjustable `+6..+20 dB`, `-48 dBFS` silence gate) + smooth `tanh` soft-clip limiter (`0.85` knee / `0.98` ceiling).

### Run the 10-Second Audio Calibration Wizard
Open the **Calibrate** tab → tap **Run 10-Second Calibration Sweep** → speak a few normal words with a brief pause. The engine scores `Voice Recognition`, `Voice Communication`, `Standard Microphone`, and `Unprocessed` on your exact handset for SNR and clipping, then lets you apply the optimal profile in 1 tap.

---

## 3. Non-Root Android Bluetooth Limitation (Honest Reality)

On non-root Android 10–15 handsets, Android's Bluetooth SCO audio router restricts third-party apps from capturing the remote party over Bluetooth headsets. For clear two-way call capture, use the **handset earpiece** or **speakerphone**.

---

## 4. Instant Capture Triggers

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

### Public Automation Intent API (Opt-In + Optional Shared Token)
For security against untrusted local apps, the Public Automation Intent API defaults to **`OFF` (explicit opt-in)**. Enable in `Settings → Capture → Public Automation Intent API` and optionally set a **Shared Token** (stored encrypted under `AndroidKeyStore` `aimks1:` and verified in constant time via `--es token "<secret>"`). Target package: `com.aim.recorder`, explicit receiver: `com.aim.recorder/.capture.AutomationIntentReceiver`.

| Action | Optional Extras | Effect |
|---|---|---|
| `com.aim.recorder.intent.START_MEMO` | `memo_slug` / `title` / `label`, `token` (String) | Starts background Field Voice Memo |
| `com.aim.recorder.intent.STOP` | `token` (String) | Stops active recording or disarms Pre-Roll |
| `com.aim.recorder.intent.ADD_BOOKMARK` | `label`, `token` (String) | Drops live bookmark + haptic pulse |
| `com.aim.recorder.intent.ARM_PREROLL` | `duration_sec` (`10..300`), `token` (String) | Arms Pre-Roll Audio Dashcam RAM buffer |
| `com.aim.recorder.intent.SAVE_PREROLL` | `memo_slug` / `title`, `label`, `token` (String) | Retroactively flushes Pre-Roll buffer to `.m4a` + continues live |

#### Copy-Paste Automation Recipes
- **ADB Quick Test (include `--es token "..."` if a Shared Token is configured):**
  ```bash
  adb shell "am broadcast -a com.aim.recorder.intent.START_MEMO -n com.aim.recorder/.capture.AutomationIntentReceiver --es memo_slug 'site_walk'"
  adb shell "am broadcast -a com.aim.recorder.intent.ADD_BOOKMARK -n com.aim.recorder/.capture.AutomationIntentReceiver --es label 'Key Quote'"
  adb shell "am broadcast -a com.aim.recorder.intent.STOP -n com.aim.recorder/.capture.AutomationIntentReceiver"
  ```
- **Tasker (`Send Intent` Action):** Action = `com.aim.recorder.intent.SAVE_PREROLL`, Package = `com.aim.recorder`, Class = `com.aim.recorder.capture.AutomationIntentReceiver`, Target = `Broadcast Receiver`, Extra 1 = `label:Car Idea`, Extra 2 (optional) = `token:<your_token>`.
- **MacroDroid (`Send Intent` Action):** Target = `Broadcast`, Action = `com.aim.recorder.intent.START_MEMO`, Package = `com.aim.recorder`, Class = `com.aim.recorder.capture.AutomationIntentReceiver`. Bind to **Bluetooth Media Button Double-Click**, **Flic Button**, or **Volume Key Long-Press** (via Key Mapper).
- **Android Auto / Google Assistant Voice Routine:** Create a Google Assistant Routine (`"Hey Google, start A.I.M. memo"` or `"Save last minute"`) that invokes a Tasker/MacroDroid shortcut firing `START_MEMO`, `ARM_PREROLL` (on Car Bluetooth connect), or `SAVE_PREROLL` hands-free.

---

## 5. Field Evidence & Studio Pro (`Schema v2.1`)

- **Opt-In One-Shot GPS Geotagging (`Schema v2.1`):** Enable in `Settings → Capture → Opt-In GPS Geotagging`. Captures a single one-shot `lat/lon`, accuracy, and street/city label via native Android `LocationManager` + `Geocoder` strictly when a recording begins (zero background GPS tracking when idle; zero Google Play Services).
- **Timestamped Bookmark Photo Evidence (`.props/media/`):**
  - **Mid-Memo:** Tap **Snap Timestamped Evidence Photo** in the **Studio** tab to capture a job-site photo (roof damage, meter reading, whiteboard) tied to the exact recording offset.
  - **In Feed:** Tap **+Photo** at the current playhead, or tap any bookmark's Edit icon to **Snap Photo** / **Pick Photo**. Photos are compressed to JPEG (`<= 1600px`, quality 85), stored atomically in `.props/media/<stem>_<offset_ms>.jpg`, linked in `bookmarks[].attachment`, and previewable inline.
- **Silence Skipping VAD (Field Memos):** Enable in `Settings → DSP → Skip Dead Air in Field Memos` (`-50 / -44 / -38 dBFS` threshold) to trim long dead-air stretches during lectures and site walkthroughs while keeping a `100 ms` pre-speech lead-in and `600 ms` hangover tail so words are never clipped.
- **External USB-C & Bluetooth Mic Routing:** Select `Auto (Best)`, `Built-in Mic`, `USB-C Mic` (Rode/DJI/Lavalier), or `Bluetooth Mic` in `Settings → Capture` for Field Voice Memos.
- **Multi-Codec Pro Modes:** Default remains **`AAC-LC (.m4a @ 48 kbps / 32 kHz)`** for Whisper clarity; switch anytime in `Settings → Capture` to **`Opus (.ogg @ 24 kbps / 48 kHz)`** (API 29+) or pure-Kotlin lossless **`FLAC (.flac)`** (RFC 9639 bit-exact).

---

## 6. Zero-Trust Privacy Vault, Provenance Tombstones & Standalone Cloud Sync

- **Biometric App & Private Vault Lock (`ON_STOP` Auto-Re-Lock):** Enable **Require Biometric / PIN to Open App** in `Settings → Vault` (local Android `BiometricPrompt`, zero Play Services). Mark any recording **Vault** in Feed to hide it from both Feed and Studio until unlocked, automatically re-lock whenever the app backgrounds (`Lifecycle.Event.ON_STOP`), inherit Vault protection across derived Studio edits, and suppress external sync unless explicitly opted in.
- **Tamper-Evident Provenance Hash Chain & Deletion Tombstones:** Each recording's audio `sha256`, UTC ISO timestamp, duration, and sequence number are cryptographically chained into `provenance: {chain_seq, prev_sha256, chain_hash}` inside `.props/<stem>.json`. Confirmation-guarded manual deletes record signed deletion tombstones in `.props/.chain_tombstones.json`, so **Verify Provenance Chain** (`Settings → Vault`) distinguishes authorized user deletions from covert file removal or tampering.
- **Fail-Closed Standalone Cloud Sync & `INTERNET` Permission Scope:** Configure WebDAV (Nextcloud/Synology with automatic RFC 4918 `MKCOL` folder creation) or S3-Compatible storage (Cloudflare R2, MinIO, Backblaze B2, AWS S3 via pure-JVM SigV4) in `Settings → Vault`, verify credentials anytime via **Test Cloud Sync Connection**, and seal exports with client-side `AES-256-GCM` (`AIMV1`, PBKDF2-HMAC-SHA256 120k iterations — **fails closed** if encryption is enabled with a blank passphrase). Sync credentials and passphrases are encrypted at rest under hardware-backed `AndroidKeyStore` (`aimks1:`). `android.permission.INTERNET` is strictly dormant unless standalone sync or one-shot `Geocoder` is opted into.

---

## 7. Wear OS Companion App (`com.aim.recorder.wear`)

- **Standalone Offline Wrist Memo Recorder + Wear Tile:** Install `aim-recorder-wear-v1.1.1-*.apk` on your **Samsung Galaxy Watch** or **Pixel Watch** (Wear OS 3+, `minSdk 30`). Add the **A.I.M. Wrist Memo** Tile for 1-swipe offline `AAC-LC (.m4a @ 48 kbps)` wrist capture with haptic start/bookmark/stop confirmation and atomic offline queue persistence.
- **100% FOSS Bluetooth RFCOMM Sync & Auto-Recovery (Zero Play Services):** Enable **Wear OS Companion Bridge** in `Settings → Capture` on your phone. The phone bridge starts idempotently whenever `AimCallListenerService` connects or the app opens, automatically recovers its RFCOMM listener across Bluetooth OFF/ON cycles, and merges offline wrist memos with CRC-32 chunk verification and SHA-256 deduplication straight into `/storage/emulated/0/Documents/AIMRecorder/All/` + `.props/<stem>.json` (`Schema v2.0 / v2.1`, provenance seal, `aim-mobile-backup` broadcast, and standalone cloud sync parity).
- **Live Phone-Call Wrist Remote:** During an active phone call or memo, your watch mirrors live elapsed time and bookmark count with 1-tap **Pause / +Mark / Stop** wrist controls.

---

## 8. Reviewing Feed, Date Dividers, Manual Delete & Non-Destructive Studio Editor

- **Date Dividers (`Settings → Capture → Group Feed by Date`):** Groups your Feed chronologically by local day (`TODAY`, `YESTERDAY`, calendar date) so multi-day call and job-site histories are immediately scannable.
- **Explicit Manual Delete:** Expand any recording in Feed and tap **Delete** (confirmation-guarded) to remove the audio file, `.props/<stem>.json`, and attached `.props/media/*` photos while recording a signed provenance tombstone. A.I.M. Recorder never auto-deletes recordings silently.
- **Non-Destructive Clip Editor & Splicer (Studio Tab or `Edit` from Feed):** Trim start/end, cut out middle dead air, or splice 2+ recordings together with `15 ms` linear crossfades and automatic bookmark timestamp remapping — powered natively by Android `MediaExtractor` + `MediaCodec` (zero FFmpeg bloat). Every edit writes a **new derived recording** (`derived_from_sha256`) with a fresh provenance seal and inherited Vault status, leaving your original sealed recordings untouched.
- **Reviewing in the Feed Tab:** Search by caller, filename, note text, or bookmark label; tap any recording to scrub playback, jump directly to bookmark markers, inspect geotags & evidence photo thumbnails, toggle Private Vault protection, nudge/rename/delete bookmarks inline, or save inline notes directly into `.props/<stem>.json`.

---

## 9. Open Storage, `Schema v2.1` & `aim-mobile-backup` Handshake

- **Folder:** `/storage/emulated/0/Documents/AIMRecorder/All/`
- **Sidecars & Media:** `.props/<stem>.json` (`Schema v2.0 / v2.1` with `sha256`, `provenance`, `derived_from_sha256`, `vault_locked`, `location`, `bookmarks[]`, `notes`, `dsp_agc_db`, plus TalkerACR-compatible aliases), `.props/media/<stem>_<offset_ms>.jpg` evidence attachments, and `.props/.chain_tombstones.json` deletion ledger.
- **Instant Sync:** On atomic finalization (including post-hangup 4-Stage Call Mastering and `CallLog` caller-ID enrichment), A.I.M. Recorder broadcasts `com.aim.recorder.ACTION_RECORDING_FINALIZED` directly to `com.aim.mobilebackup` (`v0.5.4+`) to queue an immediate incremental backup.
- **Zero Silent Auto-Deletes:** A.I.M. Recorder never auto-deletes finalized user recordings.
