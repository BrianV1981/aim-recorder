## A.I.M. Recorder `{{TAG}}`

**Sovereign, Apache-2.0, zero-ad, zero-paywall, zero-Play-Services Android Call, VoIP, Field Voice Memo & Wear OS Recorder.**

{{CHANGELOG_SECTION}}### Quick Install
1. **Direct Sideload + Verify:** Download `{{PHONE_APK}}` (and optional `{{WEAR_APK}}`) plus `SHA256SUMS.txt` below:
   ```bash
   sha256sum -c SHA256SUMS.txt
   apksigner verify --print-certs {{PHONE_APK}}
   adb install -r {{PHONE_APK}}
   ```
2. **Automatic Updates via Obtainium:** Import [`distribution/obtainium-aim-recorder.json`](https://github.com/BrianV1981/aim-recorder/blob/main/distribution/obtainium-aim-recorder.json) (Phone) or [`distribution/obtainium-aim-recorder-wear.json`](https://github.com/BrianV1981/aim-recorder/blob/main/distribution/obtainium-aim-recorder-wear.json) (Wear OS).
3. **One-Time Append-Safe ADB Setup:** Run the cross-shell append-safe 1-liner below to enable call/VoIP audio capture while preserving existing accessibility services (full setup guide in [`docs/USER_GUIDE.md`](https://github.com/BrianV1981/aim-recorder/blob/main/docs/USER_GUIDE.md)):
   ```sh
   adb shell 's=com.aim.recorder/.capture.AimCallListenerService; f=com.aim.recorder/com.aim.recorder.capture.AimCallListenerService; c=$(settings get secure enabled_accessibility_services); case :$c: in *:$s:*|*:$f:*) ;; :null:|::) settings put secure enabled_accessibility_services $s ;; *) settings put secure enabled_accessibility_services $c:$s ;; esac; settings put secure accessibility_enabled 1'
   ```

### Release Artifacts & Verification
- **Phone APK (`com.aim.recorder`):** `{{PHONE_APK}}`
- **Wear OS Companion APK (`com.aim.recorder.wear`):** `{{WEAR_APK}}`
- **Checksums:** `SHA256SUMS.txt`
- **APK Signing Certificate SHA-256:** `{{CERT_SHA256}}`
