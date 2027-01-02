package com.distantvision.ringerfactory.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.distantvision.ringerfactory.audio.AudioDecoder
import com.distantvision.ringerfactory.audio.AudioEffectsConfig
import com.distantvision.ringerfactory.audio.AudioEffectsProcessor
import com.distantvision.ringerfactory.audio.AudioPreviewPlayer
import com.distantvision.ringerfactory.audio.EditorHistory
import com.distantvision.ringerfactory.audio.EditorSnapshot
import com.distantvision.ringerfactory.audio.ExportFormat
import com.distantvision.ringerfactory.audio.MicRecorder
import com.distantvision.ringerfactory.audio.PcmAudioClip
import com.distantvision.ringerfactory.audio.SynthPreset
import com.distantvision.ringerfactory.audio.SynthScale
import com.distantvision.ringerfactory.audio.SynthScaleType
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.audio.ToneSynthesizer
import com.distantvision.ringerfactory.audio.ToneTargetType
import com.distantvision.ringerfactory.audio.TrimRange
import com.distantvision.ringerfactory.audio.WaveformViewport
import com.distantvision.ringerfactory.system.CustomPresetStore
import com.distantvision.ringerfactory.system.RingtoneRepository
import com.distantvision.ringerfactory.system.SavedToneItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Top-level navigation destinations in the bottom navigation bar. */
enum class StudioTab(val label: String) {
    TRIM("Editor"),
    SYNTH("Synth"),
    RECORD("Record"),
    LIBRARY("Library")
}

/**
 * Immutable UI state for all four studio tabs (Editor, Synth, Record, Library) and modal sheets.
 * High-frequency streams (`playProgress`, `micLevel`, `recordElapsedMs`) are exposed as separate
 * [StateFlow]s on [RingerFactoryViewModel] so canvas animations do not trigger full-screen recompositions.
 */
data class RingerFactoryUiState(
    val activeTab: StudioTab = StudioTab.TRIM,
    val sourceClip: PcmAudioClip? = null,
    val waveformPeaks: List<Float> = emptyList(),
    val waveformViewport: WaveformViewport = WaveformViewport(),
    val importedSourceUri: Uri? = null,
    val fullTrackDurationMs: Long = 0L,
    val windowStartMs: Long = 0L,
    val trimRange: TrimRange = TrimRange(),
    val effects: AudioEffectsConfig = AudioEffectsConfig(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val loopPreview: Boolean = true,
    // Synth state
    val synthName: String = SynthScale.presets.first().name,
    val synthWaveform: SynthWaveform = SynthScale.presets.first().waveform,
    val synthBpm: Int = SynthScale.presets.first().bpm,
    val synthScaleType: SynthScaleType = SynthScaleType.PENTATONIC,
    val synthOctave: Int = 4,
    val synthSteps: Set<Pair<Int, Int>> = SynthScale.presets.first().activeSteps,
    val customPresets: List<SynthPreset> = emptyList(),
    // Library & dialogs
    val savedTones: List<SavedToneItem> = emptyList(),
    val playingLibraryUri: Uri? = null,
    val applySheetToneItem: SavedToneItem? = null,
    val showApplySheet: Boolean = false,
    val pendingContactToneUri: Uri? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null
)

/**
 * Central state holder orchestrating audio decoding, memoized DSP processing, 30-step coalesced
 * Undo/Redo history, polyphonic synthesis, live mic recording, and MediaStore export/apply flows.
 */
class RingerFactoryViewModel(application: Application) : AndroidViewModel(application) {

    private val previewPlayer = AudioPreviewPlayer()
    private val micRecorder = MicRecorder()
    private var previewLaunchJob: Job? = null

    private var editorHistory = EditorHistory()
    private var lastHistoryKey: String? = null
    private var lastHistoryTimeMs: Long = 0L

    private data class DspCacheKey(
        val clip: PcmAudioClip,
        val trimRange: TrimRange,
        val effects: AudioEffectsConfig
    )
    private var cachedDspKey: DspCacheKey? = null
    private var cachedDspClip: PcmAudioClip? = null

    private suspend fun getProcessedClip(
        clip: PcmAudioClip,
        trimRange: TrimRange,
        effects: AudioEffectsConfig
    ): PcmAudioClip {
        val key = DspCacheKey(clip, trimRange, effects)
        if (cachedDspKey == key && cachedDspClip != null) {
            return cachedDspClip!!
        }
        val processed = withContext(Dispatchers.Default) {
            AudioEffectsProcessor.process(clip, trimRange, effects)
        }
        cachedDspKey = key
        cachedDspClip = processed
        return processed
    }

    private fun clearEditorHistory() {
        editorHistory = editorHistory.clear()
        lastHistoryKey = null
        lastHistoryTimeMs = 0L
    }

    private fun recordEditorChange(
        previous: EditorSnapshot,
        next: EditorSnapshot,
        coalesceKey: String?
    ) {
        if (previous == next) return
        val now = System.currentTimeMillis()
        val shouldCoalesce = coalesceKey != null &&
            coalesceKey == lastHistoryKey &&
            (now - lastHistoryTimeMs) < 650L
        if (!shouldCoalesce) {
            editorHistory = editorHistory.record(previous, next)
        }
        lastHistoryKey = coalesceKey
        lastHistoryTimeMs = now
    }

    private val _uiState = MutableStateFlow(RingerFactoryUiState())
    val uiState: StateFlow<RingerFactoryUiState> = _uiState.asStateFlow()

    val isPlaying: StateFlow<Boolean> = previewPlayer.isPlaying
    val playProgress: StateFlow<Float> = previewPlayer.progress
    val isRecording: StateFlow<Boolean> = micRecorder.isRecording
    val micLevel: StateFlow<Float> = micRecorder.level
    val recordElapsedMs: StateFlow<Long> = micRecorder.elapsedMs

    init {
        val storedPresets = CustomPresetStore.load(getApplication())
        if (storedPresets.isNotEmpty()) {
            _uiState.update { it.copy(customPresets = storedPresets) }
        }
        loadSynthToEditor(switchTab = false)
        refreshLibrary()
    }

    private fun stopPlayback(clearLibraryUri: Boolean = true) {
        previewLaunchJob?.cancel()
        previewLaunchJob = null
        previewPlayer.stop()
        if (clearLibraryUri && _uiState.value.playingLibraryUri != null) {
            _uiState.update { it.copy(playingLibraryUri = null) }
        }
    }

    fun onAppBackgrounded() {
        stopPlayback()
        if (micRecorder.isRecording.value) {
            val clip = micRecorder.stop("Voice Tone")
            if (clip != null) {
                openRecordedClipInEditor(clip, "Recording paused & opened in Editor.")
            }
        }
    }

    fun selectTab(tab: StudioTab) {
        stopPlayback()
        if (micRecorder.isRecording.value && tab != StudioTab.RECORD) {
            micRecorder.stop()
            _uiState.update {
                it.copy(
                    activeTab = tab,
                    playingLibraryUri = null,
                    statusMessage = "Recording stopped when leaving Record tab."
                )
            }
        } else {
            _uiState.update { it.copy(activeTab = tab, playingLibraryUri = null) }
        }
        if (tab == StudioTab.LIBRARY) {
            refreshLibrary()
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun reportMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun importAudioUri(uri: Uri, startOffsetMs: Long = 0L) {
        stopPlayback()
        _uiState.update { it.copy(isBusy = true, playingLibraryUri = null, statusMessage = null) }
        viewModelScope.launch {
            val result = AudioDecoder.decodeUriWindow(getApplication(), uri, startOffsetMs)
            result.fold(
                onSuccess = { decoded ->
                    val clip = decoded.clip
                    val peaks = withContext(Dispatchers.Default) {
                        AudioEffectsProcessor.extractPeaks(clip.samples, bucketCount = 256)
                    }
                    val loadedMsg = if (decoded.windowStartMs > 0L) {
                        "Loaded window from ${com.distantvision.ringerfactory.audio.formatTimeMs(decoded.windowStartMs)}"
                    } else {
                        "Loaded \"${clip.title}\""
                    }
                    clearEditorHistory()
                    _uiState.update {
                        it.copy(
                            activeTab = StudioTab.TRIM,
                            sourceClip = clip,
                            waveformPeaks = peaks,
                            waveformViewport = WaveformViewport(),
                            importedSourceUri = uri,
                            fullTrackDurationMs = decoded.fullTrackDurationMs,
                            windowStartMs = decoded.windowStartMs,
                            trimRange = TrimRange(),
                            effects = AudioEffectsConfig(),
                            canUndo = false,
                            canRedo = false,
                            isBusy = false,
                            statusMessage = loadedMsg
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Could not decode audio: ${err.localizedMessage ?: "Unsupported format"}"
                        )
                    }
                }
            )
        }
    }

    fun seekImportedWindow(newStartMs: Long) {
        val uri = _uiState.value.importedSourceUri ?: return
        importAudioUri(uri, newStartMs.coerceAtLeast(0L))
    }

    fun setWaveformZoom(newZoom: Float) {
        _uiState.update { state ->
            val focus = (state.trimRange.startFraction + state.trimRange.endFraction) / 2f
            state.copy(waveformViewport = state.waveformViewport.zoomCentered(newZoom, focus))
        }
    }

    fun setWaveformPan(newPan: Float) {
        _uiState.update { state ->
            state.copy(waveformViewport = state.waveformViewport.withPan(newPan))
        }
    }

    fun updateTrimRange(range: TrimRange) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val nextTrim = range.clamped()
            recordEditorChange(
                previous = EditorSnapshot(state.trimRange, state.effects),
                next = EditorSnapshot(nextTrim, state.effects),
                coalesceKey = "trim"
            )
            state.copy(
                trimRange = nextTrim,
                canUndo = editorHistory.canUndo,
                canRedo = editorHistory.canRedo
            )
        }
    }

    fun nudgeTrimStart(deltaMs: Long) {
        val totalMs = _uiState.value.sourceClip?.durationMs ?: return
        if (totalMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / totalMs.toFloat()
        val current = _uiState.value.trimRange
        updateTrimRange(current.withStart(current.startFraction + deltaFrac))
    }

    fun nudgeTrimEnd(deltaMs: Long) {
        val totalMs = _uiState.value.sourceClip?.durationMs ?: return
        if (totalMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / totalMs.toFloat()
        val current = _uiState.value.trimRange
        updateTrimRange(current.withEnd(current.endFraction + deltaFrac))
    }

    fun updateEffects(transform: (AudioEffectsConfig) -> AudioEffectsConfig) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val totalDur = state.sourceClip?.durationMs ?: 30_000L
            val trimSpan = (state.trimRange.endFraction - state.trimRange.startFraction).coerceIn(0.02f, 1f)
            val trimmedDur = (totalDur * trimSpan).toLong().coerceAtLeast(100L)
            val nextEffects = transform(state.effects).clamped(trimmedDur)
            recordEditorChange(
                previous = EditorSnapshot(state.trimRange, state.effects),
                next = EditorSnapshot(state.trimRange, nextEffects),
                coalesceKey = "fx"
            )
            state.copy(
                effects = nextEffects,
                canUndo = editorHistory.canUndo,
                canRedo = editorHistory.canRedo
            )
        }
    }

    /** Automatically trims leading and trailing silence on the loaded clip (recorded in Undo/Redo history). */
    fun autoTrimSilence() {
        val clip = _uiState.value.sourceClip ?: return
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        val detected = AudioEffectsProcessor.detectTrimBounds(clip.samples, clip.sampleRate)
        _uiState.update { state ->
            if (detected == state.trimRange) {
                state.copy(statusMessage = "No leading or trailing silence detected.")
            } else {
                recordEditorChange(
                    previous = EditorSnapshot(state.trimRange, state.effects),
                    next = EditorSnapshot(detected, state.effects),
                    coalesceKey = null
                )
                state.copy(
                    trimRange = detected,
                    canUndo = editorHistory.canUndo,
                    canRedo = editorHistory.canRedo,
                    statusMessage = "Trimmed leading & trailing silence."
                )
            }
        }
    }

    fun resetEffects() {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val nextEffects = AudioEffectsConfig()
            recordEditorChange(
                previous = EditorSnapshot(state.trimRange, state.effects),
                next = EditorSnapshot(state.trimRange, nextEffects),
                coalesceKey = null
            )
            state.copy(
                effects = nextEffects,
                canUndo = editorHistory.canUndo,
                canRedo = editorHistory.canRedo
            )
        }
    }

    fun undoEditor() {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val current = EditorSnapshot(state.trimRange, state.effects)
            val undone = editorHistory.undo(current) ?: return@update state
            editorHistory = undone.second
            lastHistoryKey = null
            lastHistoryTimeMs = 0L
            state.copy(
                trimRange = undone.first.trimRange,
                effects = undone.first.effects,
                canUndo = editorHistory.canUndo,
                canRedo = editorHistory.canRedo
            )
        }
    }

    fun redoEditor() {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val current = EditorSnapshot(state.trimRange, state.effects)
            val redone = editorHistory.redo(current) ?: return@update state
            editorHistory = redone.second
            lastHistoryKey = null
            lastHistoryTimeMs = 0L
            state.copy(
                trimRange = redone.first.trimRange,
                effects = redone.first.effects,
                canUndo = editorHistory.canUndo,
                canRedo = editorHistory.canRedo
            )
        }
    }

    fun toggleLoopPreview() {
        _uiState.update { it.copy(loopPreview = !it.loopPreview) }
    }

    fun toggleEditorPreview() {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
            return
        }
        val state = _uiState.value
        val clip = state.sourceClip ?: return
        previewLaunchJob = viewModelScope.launch {
            val processed = getProcessedClip(clip, state.trimRange, state.effects)
            if (!isActive) return@launch
            previewPlayer.play(getApplication(), processed, viewModelScope, loop = state.loopPreview)
        }
    }

    // --- Synth controls ---

    fun toggleSynthStep(row: Int, col: Int) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { state ->
            val pair = row to col
            val next = if (pair in state.synthSteps) state.synthSteps - pair else state.synthSteps + pair
            state.copy(synthSteps = next)
        }
    }

    fun setSynthWaveform(waveform: SynthWaveform) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { it.copy(synthWaveform = waveform) }
    }

    fun setSynthBpm(bpm: Int) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { it.copy(synthBpm = bpm.coerceIn(60, 200)) }
    }

    fun setSynthScaleType(scaleType: SynthScaleType) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { it.copy(synthScaleType = scaleType) }
    }

    fun setSynthOctave(octave: Int) {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
        }
        _uiState.update { it.copy(synthOctave = octave.coerceIn(3, 5)) }
    }

    fun applySynthPreset(preset: SynthPreset) {
        stopPlayback()
        _uiState.update {
            it.copy(
                synthName = preset.name,
                synthWaveform = preset.waveform,
                synthBpm = preset.bpm,
                synthSteps = preset.activeSteps
            )
        }
    }

    fun randomizeSynthGrid() {
        stopPlayback()
        val steps = mutableSetOf<Pair<Int, Int>>()
        for (col in 0 until ToneSynthesizer.NUM_STEPS) {
            if (col % 2 == 0 || Random.nextFloat() < 0.45f) {
                val row = Random.nextInt(ToneSynthesizer.NUM_ROWS)
                steps.add(row to col)
            }
        }
        _uiState.update {
            it.copy(
                synthName = "Custom Riff",
                synthSteps = steps
            )
        }
    }

    /** Persists the current step-sequencer melody as a named local custom preset. */
    fun saveCustomSynthPreset(name: String) {
        val s = _uiState.value
        if (s.synthSteps.isEmpty()) {
            reportMessage("Tap at least one note on the grid before saving a preset.")
            return
        }
        val cleanName = CustomPresetStore.sanitizeName(name)
        val preset = SynthPreset(
            name = cleanName,
            waveform = s.synthWaveform,
            bpm = s.synthBpm,
            activeSteps = s.synthSteps
        )
        val updated = CustomPresetStore.save(getApplication(), preset)
        _uiState.update {
            it.copy(
                synthName = cleanName,
                customPresets = updated,
                statusMessage = "Saved preset \"$cleanName\"."
            )
        }
    }

    /** Deletes a locally saved custom synth preset by name. */
    fun deleteCustomSynthPreset(name: String) {
        val updated = CustomPresetStore.delete(getApplication(), name)
        _uiState.update {
            it.copy(
                customPresets = updated,
                statusMessage = "Deleted preset \"$name\"."
            )
        }
    }

    fun clearSynthGrid() {
        stopPlayback()
        _uiState.update { it.copy(synthSteps = emptySet()) }
    }

    fun previewSynth() {
        if (previewPlayer.isPlaying.value || previewLaunchJob?.isActive == true) {
            stopPlayback()
            return
        }
        val s = _uiState.value
        if (s.synthSteps.isEmpty()) {
            reportMessage("Tap at least one note on the grid first.")
            return
        }
        previewLaunchJob = viewModelScope.launch {
            val clip = withContext(Dispatchers.Default) {
                ToneSynthesizer.renderPattern(
                    title = s.synthName,
                    activeSteps = s.synthSteps,
                    waveform = s.synthWaveform,
                    bpm = s.synthBpm,
                    scaleType = s.synthScaleType,
                    octave = s.synthOctave
                )
            }
            if (!isActive) return@launch
            previewPlayer.play(getApplication(), clip, viewModelScope, loop = true)
        }
    }

    fun loadSynthToEditor(switchTab: Boolean = true) {
        stopPlayback()
        val s = _uiState.value
        if (switchTab && s.synthSteps.isEmpty()) {
            reportMessage("Tap at least one note on the grid before editing.")
            return
        }
        viewModelScope.launch {
            val clip = withContext(Dispatchers.Default) {
                ToneSynthesizer.renderPattern(
                    title = s.synthName,
                    activeSteps = s.synthSteps,
                    waveform = s.synthWaveform,
                    bpm = s.synthBpm,
                    scaleType = s.synthScaleType,
                    octave = s.synthOctave
                )
            }
            val peaks = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.extractPeaks(clip.samples, bucketCount = 256)
            }
            clearEditorHistory()
            _uiState.update {
                it.copy(
                    activeTab = if (switchTab) StudioTab.TRIM else it.activeTab,
                    sourceClip = clip,
                    waveformPeaks = peaks,
                    waveformViewport = WaveformViewport(),
                    importedSourceUri = null,
                    fullTrackDurationMs = 0L,
                    windowStartMs = 0L,
                    trimRange = TrimRange(),
                    effects = AudioEffectsConfig(fadeInMs = 20, fadeOutMs = 120),
                    canUndo = false,
                    canRedo = false
                )
            }
        }
    }

    // --- Mic recorder controls ---

    fun startRecording(): Boolean {
        stopPlayback()
        val started = micRecorder.start(
            context = getApplication(),
            scope = viewModelScope,
            onAutoStopped = { clip ->
                openRecordedClipInEditor(
                    clip = clip,
                    message = "Reached ${MicRecorder.MAX_RECORD_SECONDS}s limit — opened in Editor (Auto-Normalize enabled)."
                )
            }
        )
        if (!started) {
            _uiState.update { it.copy(statusMessage = "Could not start microphone recorder.") }
        }
        return started
    }

    fun stopRecordingAndOpenEditor() {
        val clip = micRecorder.stop("Voice Tone") ?: return
        openRecordedClipInEditor(
            clip = clip,
            message = "Recorded %.1fs clip (Auto-Normalize enabled)".format(clip.durationMs / 1000.0)
        )
    }

    private fun openRecordedClipInEditor(clip: PcmAudioClip, message: String) {
        viewModelScope.launch {
            val peaks = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.extractPeaks(clip.samples, bucketCount = 256)
            }
            clearEditorHistory()
            _uiState.update {
                it.copy(
                    activeTab = StudioTab.TRIM,
                    sourceClip = clip,
                    waveformPeaks = peaks,
                    waveformViewport = WaveformViewport(),
                    importedSourceUri = null,
                    fullTrackDurationMs = 0L,
                    windowStartMs = 0L,
                    trimRange = TrimRange(),
                    effects = AudioEffectsConfig(normalize = true),
                    canUndo = false,
                    canRedo = false,
                    statusMessage = message
                )
            }
        }
    }

    // --- Save & Apply ---

    fun openApplySheet() {
        stopPlayback()
        _uiState.update { it.copy(showApplySheet = true, applySheetToneItem = null) }
    }

    fun openApplySheetForSavedTone(item: SavedToneItem) {
        stopPlayback()
        _uiState.update {
            it.copy(
                showApplySheet = true,
                applySheetToneItem = item,
                playingLibraryUri = null
            )
        }
    }

    fun dismissApplySheet() {
        _uiState.update { it.copy(showApplySheet = false, applySheetToneItem = null) }
    }

    fun saveAndApply(
        title: String,
        targetType: ToneTargetType,
        format: ExportFormat = ExportFormat.WAV,
        onNeedContactPicker: (Uri) -> Unit
    ) {
        val state = _uiState.value
        val existingSaved = state.applySheetToneItem

        if (existingSaved != null) {
            _uiState.update { it.copy(showApplySheet = false, applySheetToneItem = null) }
            if (targetType == ToneTargetType.CONTACT) {
                _uiState.update { it.copy(pendingContactToneUri = existingSaved.uri) }
                onNeedContactPicker(existingSaved.uri)
            } else {
                applySavedTone(existingSaved, targetType)
            }
            return
        }

        val source = state.sourceClip ?: return
        _uiState.update { it.copy(isBusy = true, showApplySheet = false, applySheetToneItem = null) }

        viewModelScope.launch {
            val processed = getProcessedClip(source, state.trimRange, state.effects)
            val saveResult = RingtoneRepository.saveClipToMediaStore(
                context = getApplication(),
                clip = processed,
                displayTitle = title,
                targetType = targetType,
                format = format
            )

            saveResult.fold(
                onSuccess = { saved ->
                    val savedUri = saved.uri
                    val fallbackNote = if (saved.usedWavFallback) " (saved as WAV)" else ""
                    refreshLibrary()
                    if (targetType == ToneTargetType.CONTACT) {
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                pendingContactToneUri = savedUri,
                                statusMessage = if (saved.usedWavFallback) "Saved \"$title\" as WAV; pick a contact to assign." else null
                            )
                        }
                        onNeedContactPicker(savedUri)
                    } else {
                        val applyResult = RingtoneRepository.applyDefaultSystemTone(
                            context = getApplication(),
                            uri = savedUri,
                            targetType = targetType
                        )
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = applyResult.fold(
                                    onSuccess = { "Applied \"$title\" as ${targetType.label}$fallbackNote" },
                                    onFailure = { "Saved \"$title\"$fallbackNote, but grant Modify System Settings to apply it automatically." }
                                )
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = "Save failed: ${err.localizedMessage ?: "Storage error"}"
                        )
                    }
                }
            )
        }
    }

    fun completeContactAssignment(contactUri: Uri) {
        val toneUri = _uiState.value.pendingContactToneUri ?: return
        _uiState.update { it.copy(pendingContactToneUri = null) }
        viewModelScope.launch {
            val result = RingtoneRepository.assignContactRingtone(getApplication(), contactUri, toneUri)
            _uiState.update {
                it.copy(
                    statusMessage = result.fold(
                        onSuccess = { "Assigned custom ringtone to contact." },
                        onFailure = { err -> err.localizedMessage ?: "Failed to assign contact ringtone." }
                    )
                )
            }
        }
    }

    fun cancelContactAssignment() {
        if (_uiState.value.pendingContactToneUri != null) {
            _uiState.update {
                it.copy(
                    pendingContactToneUri = null,
                    statusMessage = "Contact selection cancelled."
                )
            }
        }
    }

    // --- Library ---

    fun refreshLibrary() {
        viewModelScope.launch {
            val tones = RingtoneRepository.listSavedTones(getApplication())
            _uiState.update { it.copy(savedTones = tones) }
        }
    }

    fun toggleSavedTonePreview(item: SavedToneItem) {
        if (_uiState.value.playingLibraryUri == item.uri) {
            stopPlayback()
            return
        }
        stopPlayback(clearLibraryUri = false)
        _uiState.update { it.copy(playingLibraryUri = item.uri) }
        previewLaunchJob = viewModelScope.launch {
            val decoded = AudioDecoder.decodeUri(getApplication(), item.uri)
            if (!isActive) return@launch
            decoded.fold(
                onSuccess = { clip ->
                    if (!isActive || _uiState.value.playingLibraryUri != item.uri) return@launch
                    val clearThisUri: () -> Unit = {
                        _uiState.update { state ->
                            if (state.playingLibraryUri == item.uri) {
                                state.copy(playingLibraryUri = null)
                            } else {
                                state
                            }
                        }
                    }
                    previewPlayer.play(
                        context = getApplication(),
                        clip = clip,
                        scope = viewModelScope,
                        loop = false,
                        onNaturalComplete = clearThisUri,
                        onFocusLost = clearThisUri
                    )
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            playingLibraryUri = if (it.playingLibraryUri == item.uri) null else it.playingLibraryUri,
                            statusMessage = "Could not play \"${item.title}\": ${err.localizedMessage ?: "Read error"}"
                        )
                    }
                }
            )
        }
    }

    fun editSavedTone(item: SavedToneItem) {
        importAudioUri(item.uri)
    }

    fun applySavedTone(item: SavedToneItem, targetType: ToneTargetType) {
        viewModelScope.launch {
            val result = RingtoneRepository.applyDefaultSystemTone(getApplication(), item.uri, targetType)
            _uiState.update {
                it.copy(
                    statusMessage = result.fold(
                        onSuccess = { "Applied \"${item.title}\" as ${targetType.label}" },
                        onFailure = { err -> err.localizedMessage ?: "Permission required to apply tone." }
                    )
                )
            }
        }
    }

    fun deleteSavedTone(item: SavedToneItem) {
        if (_uiState.value.playingLibraryUri == item.uri) {
            stopPlayback()
        }
        viewModelScope.launch {
            val deleted = RingtoneRepository.deleteSavedTone(getApplication(), item.uri)
            if (deleted) {
                refreshLibrary()
                _uiState.update {
                    it.copy(
                        playingLibraryUri = if (it.playingLibraryUri == item.uri) null else it.playingLibraryUri,
                        statusMessage = "Deleted \"${item.title}\""
                    )
                }
            }
        }
    }

    override fun onCleared() {
        stopPlayback(clearLibraryUri = false)
        micRecorder.stop()
        super.onCleared()
    }
}
