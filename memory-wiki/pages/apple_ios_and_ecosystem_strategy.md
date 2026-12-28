# Apple / iOS Feasibility & Multi-Platform Sovereign Ecosystem Strategy

> **Updated:** 2026-12-28
> **Scope:** Honest iOS technical boundaries for both `aim-recorder` and `aim-mobile-backup`, plus the cross-platform architecture that keeps Android and Apple devices feeding the **exact same Delta ZIP v1 contract** (`X-AIM-Device-ID` isolated).

---

## 1. Honest Apple / iPhone Technical Reality

### A. `aim-recorder` on iPhone (iOS Sandbox Boundary)
- **Hard OS Constraint:** Apple strictly blocks third-party iOS apps from recording live cellular or FaceTime calls in the background. The moment Telecom starts a call, iOS interrupts `AVAudioSession` and revokes microphone input from every third-party app. No `AccessibilityService` equivalent exists on iOS.
- **Four Real Sovereign Paths for iPhone Audio:**
  1. **Native Field Voice Memos & Meetings (`aim-recorder-ios`, SwiftUI):** 100% natively supported (`AVAudioEngine`, background recording, Action Button / Lock Screen Live Activity, real-time DSP AGC, `.m4a @ 48 kbps` + `.props/*.json` + bookmarks, direct upload to `SyncDestination`).
  2. **iOS 18.1+ Built-In Call Recording Export:** Apple's native Phone dialer "Record" button saves `.m4a` + transcript in Apple Notes (`Call Recordings`). Users can 1-tap Share Sheet into `aim-recorder-ios`, OR `aim-ios-bridge` can pull those recordings automatically via Wi-Fi Sync.
  3. **Self-Hosted 3-Way VoIP Merge (True Stereo + Bluetooth Support):** Optional module dialing your own self-hosted Twilio / Asterisk / FreePBX / LiveKit SIP conference line (`~0.8¢/min`, zero \$60/yr TapeACall paywall) — tap "Merge Calls" on iPhone → records dual-channel stereo (caller Left, user Right) and posts straight to `POST /api/v1/delta`!
  4. **MagSafe Hardware Acoustic Companion:** External piezo/acoustic MagSafe recorders (e.g., Plaud-class hardware) bypass iOS audio restrictions physically and sync over BLE/USB.

### B. `aim-mobile-backup` on iPhone (`aim-ios-bridge`)
- **Hard OS Constraint:** No App Store or sideloaded iPhone app can read Apple's private `sms.db` (SMS/MMS/iMessage/RCS) or `CallHistory.storedata` (Call Logs).
- **The Zero-Jailbreak Sovereign Solution (`aim-ios-bridge`, Windows/Linux/macOS daemon):**
  - Uses Apple's native **`lockdownd` / `MobileBackup2` Wi-Fi Sync** protocol via `pymobiledevice3` (zero jailbreak, zero iCloud!).
  - Runs fast **incremental local encrypted backups** over Home Wi-Fi (or USB), decrypts locally using the Operator's backup password, and extracts:
    - `sms.db` → **ALL SMS, MMS, raw binary media attachments, iMessage, AND iOS 18 RCS!**
    - `CallHistory.storedata` → **ALL cellular + FaceTime call logs!**
    - `voicemail.db` + `.amr`/`.m4a` → **Visual Voicemails!**
    - iOS 18.1 `Call Recordings` attachments from Notes!
  - Packages the **exact same `delta_<device_id>_<ts>.zip` wire format** (`manifest.json`, `sms/sms_delta.xml`, `calls/calls_delta.xml`, `media/`, `audio/`) with **two-phase SHA-256 ACK** and per-device `X-AIM-Device-ID` isolation (`iphone-1`, `ipad-office`, etc.) into `aim-calendar`, WebDAV, S3/R2, or Cloud PKCE!
- **macOS Zero-Cable Bonus:** On any Mac signed into the same Apple ID, a lightweight `launchd` agent can tail `~/Library/Messages/chat.db` + `CallHistory.storedata` directly in near real-time.

---

## 2. Industry-Standard Roadmap for Sibling Repo `aim-mobile-backup` (Currently `v0.5.3`)

To cement `aim-mobile-backup` as the undisputed open-source Android backup standard:
1. **`v0.6.0` — Sovereign Restore Engine & Multi-Folder Harvester:**
   - 1-tap Restore onto a new phone (from local `.zip`/`.zip.aimenc`, WebDAV, S3/R2, Cloud PKCE, or `aim-calendar`) with temporary `ROLE_SMS`, on-device `AIMENC1` decryption, and strict deduplication.
   - Auto-discover `Documents/AIMRecorder/All` alongside `Documents/TalkerACR/All` & `TalkerACR/All`, plus arbitrary custom watched folders (job-site photos, PDFs, Obsidian vaults).
2. **`v0.7.0` — Stream 5 (Contacts `.vcf` Delta) & Obtainium / F-Droid Auto-Update Releases:**
   - Signed GitHub Release APKs with Obtainium / F-Droid metadata so users update cleanly without Google Play.

See also: [architecture_and_build_plan.md](architecture_and_build_plan.md).
