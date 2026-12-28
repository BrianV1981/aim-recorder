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

## 4. Live Bookmarks, Inline Notes & Quick Settings Tile

- **During a Call or Memo:** Tap **+Mark** in the notification shade or tap quick presets (`Quote`, `Address`, `Action Item`, `Follow-up`) in the **Studio** tab to drop timestamped bookmarks into the recording's `.props/<stem>.json` sidecar.
- **Reviewing in the Feed Tab:** Search by caller, filename, note text, or bookmark label; tap any recording to scrub playback, jump directly to bookmark markers, drop new marks at the playhead, or save inline notes.
- **1-Tap Lock Screen / Shade Memos:** Swipe down Android Quick Settings → **Edit** → add the **A.I.M. Memo** tile to start/stop field memos from any screen.

---

## 5. Open Storage & `aim-mobile-backup` Handshake

- **Folder:** `/storage/emulated/0/Documents/AIMRecorder/All/`
- **Sidecars:** `.props/<stem>.json` (Schema `v2.0` with `sha256`, `bookmarks[]`, `notes`, `dsp_agc_db`, plus TalkerACR-compatible aliases).
- **Instant Sync:** On atomic finalization (including post-hangup `CallLog` caller ID enrichment), A.I.M. Recorder broadcasts `com.aim.recorder.ACTION_RECORDING_FINALIZED` directly to `com.aim.mobilebackup` (`v0.5.4+`) to queue an immediate incremental backup.
- **Zero Silent Auto-Deletes:** A.I.M. Recorder never auto-deletes finalized user recordings.
