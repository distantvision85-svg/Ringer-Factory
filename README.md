# Ringer-Factory

Native Android (Kotlin + Jetpack Compose) ringtone studio for creating, editing, and applying custom ringtones, notification sounds, alarms, and per-contact tones — 100% offline with zero trackers or ads.

## Features (v1.1.0)
- **Audio Trimmer, Zoom & Studio FX:**
  - Import local `.mp3`, `.m4a`, `.aac`, `.ogg`, or `.wav` files via SAF or Android's **Share menu (`ACTION_SEND`/`ACTION_VIEW`)**, with a **full-track pre-decode seek window** (`-30s` / `+30s` & scrubber) for tracks longer than 90 seconds.
  - Interactive 256-bar waveform canvas with **`1x` / `2x` / `4x` / `8x` zoom**, horizontal panning, fade-in/out ramp overlays, `-0.1s` / `+0.1s` fine nudge buttons, and one-tap **Auto-Trim Silence**.
  - Non-destructive **Studio FX Rack** (Auto-Normalize `-1 dB`, Fade In/Out, Volume Boost with soft-clipping limiter, Tape Speed & Pitch Tune varispeed) with bounded **Undo / Redo** history.
- **Step-Sequencer Synthesizer:**
  - 8-note × 16-step polyphonic melody grid with 5 waveforms (`Sine`, `Triangle`, `Saw`, `Square`, `FM Bell`), 3 scales (`Pentatonic`, `Major`, `Minor`), 3 octaves (`Oct 3`–`Oct 5`), BPM control, live playhead, 4 built-in presets, and **custom saved presets**.
- **Live Mic Recorder:**
  - Record voice clips or live audio via `AudioRecord` (with in-app permission rationale) and a real-time VU meter, opening directly into the Editor with Auto-Normalize enabled.
- **System & Per-Contact Applier:**
  - Exports lossless **WAV** or compact **M4A (AAC-LC via Android `MediaCodec`/`MediaMuxer`)** directly to Android `MediaStore` (`Ringtones/`, `Notifications/`, `Alarms/`).
  - Handles `ACTION_MANAGE_WRITE_SETTINGS` and assigns default Ringtone, Notification, Alarm, or Per-Contact ringtones.
- **Saved Library:**
  - Search and filter (`All`, `Ringtone`, `Notification`, `Alarm`) saved Ringer-Factory tones, preview, re-edit, re-apply, share, or delete directly from `MediaStore`.
- **Modern Android Polish:**
  - Edge-to-edge dark studio UI, Android 13+ Material You monochrome adaptive icon, predictive back support, and `targetSdk = 36`.

## Build & Verify
```bash
gradle testGithubDebugUnitTest --no-daemon
gradle lintGithubDebug --no-daemon
gradle assembleGithubRelease --no-daemon
gradle bundlePlayRelease --no-daemon
```
Live Android Emulator QA runs automatically on every push to `main` via `.github/workflows/emulator-qa.yml` (KVM Pixel 6 API 34: Compose UI end-to-end navigation + real `MediaCodec`/`MediaMuxer` M4A & WAV round-trip).

## Signing Secrets (Optional for CI Releases)
Set `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` in GitHub Actions secrets for signed release builds (falls back to debug signing when unset).
