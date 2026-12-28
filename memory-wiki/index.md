# aim-recorder — Memory Wiki Index

Welcome to the persistent memory wiki for **A.I.M. Recorder** (`com.aim.recorder`), the sovereign open-source Android 14/15 Call, VoIP, and Field Voice Memo recorder built to integrate seamlessly with [`aim-mobile-backup`](https://github.com/BrianV1981/aim-mobile-backup) and [`aim-calendar`](https://github.com/BrianV1981/aim-calendar).

## Core Architecture & Strategy
- [Architecture, DSP Pipeline & Phased Build Plan](pages/architecture_and_build_plan.md) — How `aim-recorder` outperforms Talker ACR (single APK, zero ads/paywalls, 80 Hz HPF + Adaptive AGC + Soft Limiter DSP, locked **`AAC-LC .m4a @ 48 kbps`** default codec, live in-call bookmarks, Audio Calibration Wizard, `.props/*.json` v2 sidecars, and Phases 1–5 roadmap).
- [Apple / iOS Feasibility & Multi-Platform Sovereign Strategy](pages/apple_ios_and_ecosystem_strategy.md) — Honest iOS sandbox analysis for both `aim-recorder` (Field Memos + iOS 18.1 Call Recording export + self-hosted 3-way VoIP merge) and `aim-mobile-backup` (`aim-ios-bridge` zero-jailbreak Wi-Fi Sync incremental backup extractor speaking Delta ZIP v1), plus the Android `v1.0` industry-standard roadmap.
