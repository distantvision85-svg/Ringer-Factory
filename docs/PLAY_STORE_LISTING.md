# Ringer-Factory — Google Play Console Launch Pack

Ready-to-paste metadata for submitting `com.distantvision.ringerfactory` (`playRelease` `.aab`) to Google Play Console.

## Store Listing
- **App Name:** `Ringer-Factory`
- **Category:** `Music & Audio`
- **Tags:** `Ringtone Maker`, `Audio Editor`, `Synthesizer`, `Sound Recorder`, `Offline`
- **Privacy Policy URL (GitHub Pages):** `https://distantvision85-svg.github.io/Ringer-Factory/privacy-policy.html`
- **Short Description (78 / 80 chars):**
  `Offline ringtone studio: trim audio, synth melodies, record & set custom tones`

### Full Description
Ringer-Factory is a fast, 100% offline Android ringtone studio built for creating, editing, and applying custom ringtones, notification sounds, alarms, and per-contact tones — with zero ads, zero trackers, and zero internet permissions.

**Precision Audio Trimmer & Studio FX**
- Import `.mp3`, `.m4a`, `.aac`, `.ogg`, or `.wav` files directly from your device or via Android's Share menu.
- Scrub anywhere inside long tracks with the full-track pre-decode seek window (`-30s` / `+30s` jumps & slider).
- Zoom up to `8x` on a 256-bar interactive waveform with `-0.1s` / `+0.1s` fine nudges and one-tap **Auto-Trim Silence**.
- Shape your sound with non-destructive Studio FX: Auto-Normalize (`-1 dB`), smooth cosine Fade In / Fade Out, Volume Boost with musical soft-clipping, Tape Speed, Pitch Tune, and 30-step **Undo / Redo**.

**Polyphonic Step-Sequencer Synthesizer**
- Compose original alert melodies on an 8-note × 16-step grid with 5 waveforms (`Sine`, `Triangle`, `Saw`, `Square`, `FM Bell`), 3 scales (`Pentatonic`, `Major`, `Minor`), and 3 octaves (`Oct 3`–`Oct 5`).
- Save and recall your own custom synth presets locally alongside 4 built-in presets.

**Live Voice Recorder & Direct System Applier**
- Capture 44.1 kHz voice or ambient clips with a real-time VU meter and auto-normalized handoff to the Editor.
- Export lossless **WAV** or compact **M4A (AAC-LC)** straight into Android `MediaStore`.
- Set your default Ringtone, Notification, Alarm, or Per-Contact ringtone in one tap, and manage saved tones with search & category filters in the Library tab.

## Play Console Data Safety Form
- **Does your app collect or share any of the required user data types?** `No`
- **Is all of the user data collected by your app encrypted in transit?** `N/A (no data collected or transmitted; app declares no INTERNET permission)`
- **Permissions Rationale (if prompted by Play review):**
  - `RECORD_AUDIO`: Optional live microphone recording in the Record tab (in-app rationale shown before system prompt).
  - `READ_CONTACTS` / `WRITE_CONTACTS`: Optional per-contact ringtone assignment via `PickContact` + `CUSTOM_RINGTONE` (in-app rationale shown before system prompt).
  - `WRITE_SETTINGS`: Optional default Ringtone / Notification / Alarm assignment via Android's `ACTION_MANAGE_WRITE_SETTINGS`.

## Content Rating & App Access
- **Content Rating (IARC):** `Everyone` / `PEGI 3` (utility audio editor, no UGC/network/ads).
- **App Access:** All functionality is available without login or account creation.
- **Release Artifact:** Upload `app-play-release.aab` built by `.github/workflows/build-apk.yml` (`gradle bundlePlayRelease`).
