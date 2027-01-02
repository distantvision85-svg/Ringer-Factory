# Changelog

All notable changes to **Ringer-Factory** (`com.distantvision.ringerfactory`) are documented in this file.

## [1.1.0] - 2027-01-02
### Added
- **Android Share-Sheet Import (`ACTION_SEND` & `ACTION_VIEW`):** Share any `audio/*` file directly from Files, WhatsApp, or voice recorders straight into the Ringer-Factory Editor.
- **One-Tap Auto-Trim Silence:** Added `AudioEffectsProcessor.detectTrimBounds` and an **Auto-Trim** button in the Editor to strip leading/trailing silence (with 80 ms margin and Undo/Redo support).
- **Save & Delete Custom Synth Presets:** Added `CustomPresetStore` (`SharedPreferences` persistence) and Save/Delete preset controls in the Synth tab.
- **Google Play Store Launch Pack:** Added standalone GitHub Pages privacy policy (`docs/privacy-policy.html`) and ready-to-paste Play Console listing & Data Safety guide (`docs/PLAY_STORE_LISTING.md`).
- **Tests:** Added `AutoTrimAndPresetStoreTest` and extended live Android Emulator QA assertions.

## [1.0.1] - 2027-01-02
### Documentation
- Added comprehensive KDoc across all audio, system, UI, and test modules documenting DSP invariants, MediaStore API-level fallbacks, audio focus management, and Compose recomposition boundaries.
- Documented `compileSdk 37.1` / Compose BOM `2026.12.00` build constraints in `app/build.gradle.kts` and permission boundaries in `AndroidManifest.xml`.
- Added `CHANGELOG.md` summarizing the full release history from `v0.1.0` to `v1.0.1`.

## [1.0.0] - 2027-01-02
### Added
- **Editor Undo / Redo:** Bounded 30-step `EditorHistory` stack with 650 ms slider-drag coalescing and Undo/Redo buttons in the Studio FX Rack.
- **Synth Scale & Octave Selectors:** `Pentatonic`, `Major`, and `Minor` scales plus `Oct 3`, `Oct 4`, and `Oct 5` transposition with dynamic step-grid note labels.
- **Library Search & Category Filters:** Persisted title search bar and `All` / `Ringtone` / `Notification` / `Alarm` filter chips.
- **Adaptive + Monochrome Launcher Icon:** Layered dark-studio adaptive icon with Android 13+ Material You monochrome drawable.
- **Permission Rationale Dialogs & Target SDK 36:** In-app Material 3 rationale dialogs before Microphone and Contacts prompts, predictive back enabled (`android:enableOnBackInvokedCallback="true"`), and `targetSdk = 36`.
- **Tests:** Added `SynthScaleAndHistoryTest` and extended live Pixel 6 API 34 Emulator QA assertions.

## [0.6.0] - 2027-01-02
### Added
- **Full-Track Pre-Decode Seek Window:** `AudioDecoder.decodeUriWindow` plus Track Window scrubber and `-30s` / `+30s` jump controls for imported tracks longer than 90 seconds.
- **Waveform Zoom & Pan:** `1x` / `2x` / `4x` / `8x` waveform zoom with horizontal pan slider, 256-bar peak resolution, and `WaveformViewportTest`.

## [0.5.1] - 2027-01-02
### Fixed & Added
- Fixed `ApplyToneSheet` small-screen and keyboard clipping with `verticalScroll`, `navigationBarsPadding`, `imePadding`, and `rememberSaveable` state retention.
- Added automated live Android Emulator QA workflow (`.github/workflows/emulator-qa.yml`, KVM Pixel 6 API 34) with end-to-end Compose UI and native `MediaCodec`/`MediaMuxer` M4A + WAV round-trip tests.

## [0.5.0] - 2026-12-31
### Changed
- Upgraded toolchain to Gradle `9.6.0`, AGP `9.5.3` (built-in Kotlin), Kotlin `2.5.0`, Compose BOM `2026.12.00`, `kotlinx-coroutines-android` `1.11.0`, and `compileSdk 37.1`.

## [0.3.1 - 0.4.3] - 2026-12-31
### Added & Fixed
- Wired CI release signing (`CN=RetroAmp` APK Signature Scheme v2) with guaranteed temporary keystore cleanup.
- Added 2-row Library card layout, `AudioFocusRequest` auto-stop on focus loss, monotonic PTS clamping in `AudioEncoder` with automatic WAV fallback notice, and Android 8-9 `READ_EXTERNAL_STORAGE` prompt.
- Upgraded GitHub Actions workflows (`checkout@v7`, `setup-java@v6`, `setup-gradle@v6`, `upload-artifact@v7`).

## [0.1.0 - 0.3.0] - 2026-12-31
### Added
- Initial native Android (Kotlin + Jetpack Compose) ringtone studio: SAF audio import & trimmer, 8x16 polyphonic step synthesizer, 44.1 kHz live mic recorder, Studio FX rack (Auto-Normalize, cosine fades, C1 soft-clipping gain boost, anti-aliased varispeed), MediaStore WAV/M4A export, default system tone & per-contact applier, and Saved Library.
