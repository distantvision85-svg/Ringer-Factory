# Ringer-Factory

Native Android (Kotlin + Jetpack Compose) ringtone studio for creating, editing, and applying custom ringtones, notification sounds, alarms, and per-contact tones.

## Features
- **Audio Trimmer & FX:** Import local `.mp3`, `.m4a`, `.aac`, `.ogg`, or `.wav` files, drag start/end handles on an interactive waveform canvas, and apply fade-in/out, volume boost (with soft-clipping limiter), and speed/pitch resampling.
- **Step-Sequencer Synthesizer:** 8-note x 16-step melody grid with 5 waveforms (`Sine`, `Triangle`, `Saw`, `Square`, `FM Bell`), BPM control, and 4 built-in presets.
- **Live Mic Recorder:** Record voice clips or live audio via `AudioRecord` with a real-time VU meter and send straight to the trimmer/FX editor.
- **System & Per-Contact Applier:** Exports directly to Android `MediaStore` (`Ringtones/`, `Notifications/`, `Alarms/`), handles `ACTION_MANAGE_WRITE_SETTINGS`, and assigns default Ringtone, Notification, Alarm, or Per-Contact ringtones.
- **Saved Library:** Browse, preview, re-apply, or delete Ringer-Factory tones directly from `MediaStore`.

## Build & Verify
```bash
gradle testGithubDebugUnitTest --no-daemon
gradle lintGithubDebug --no-daemon
gradle assembleGithubRelease --no-daemon
gradle bundlePlayRelease --no-daemon
```

## Signing Secrets (Optional for CI Releases)
Set `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` in GitHub Actions secrets for signed release builds (falls back to debug signing when unset).
