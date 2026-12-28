# aim-recorder — Memory Wiki Log

## [2026-12-28] ingest | Project Genesis, Architecture Blueprint & Locked Codec Decision (`.m4a @ 48 kbps`)
- Scaffolded `C:\Users\kingb\aim-recorder` with a clean non-contributor J.O.S.H.U.A. OS install (`v1.8.0` shared MCP engine), MIT `LICENSE`, Android `.gitignore`, and personalized `AGENTS.md` (`Operator: Brian`, `com.aim.recorder` operational invariants).
- Locked Operator Brian's default audio codec decision: **`AAC-LC (.m4a, 48 kbps)`** (universal playback + crisp Whisper/diarization accuracy), with optional `Opus (.ogg, 24 kbps)` and legacy `.amr` compatibility modes.
- Authored `pages/architecture_and_build_plan.md` detailing how `aim-recorder` beats Talker ACR (single APK with native `AimCallListenerService`, zero ads/trackers/paywalls, pure-Kotlin real-time DSP pipeline, live in-call timestamped bookmarks, 30s Audio Calibration Wizard, 1-tap Field Voice Memos, `/sdcard/Documents/AIMRecorder/All/` + `.props/*.json` v2 sidecar contract, and Phases 1–5 build plan).
- Authored `pages/apple_ios_and_ecosystem_strategy.md` capturing the honest Apple/iPhone OS sandbox analysis (`aim-ios-bridge` zero-jailbreak Wi-Fi Sync extractor + `aim-recorder-ios` companion) and the `aim-mobile-backup` Android `v1.0` roadmap.
- Created initial gold-standard `HANDOFF.md` ready for immediate Phase 1 (`v0.1.0`) execution in a fresh session.
