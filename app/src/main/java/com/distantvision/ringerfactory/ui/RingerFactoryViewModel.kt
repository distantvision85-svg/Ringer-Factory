package com.distantvision.ringerfactory.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.distantvision.ringerfactory.audio.AudioDecoder
import com.distantvision.ringerfactory.audio.AudioEffectsConfig
import com.distantvision.ringerfactory.audio.AudioEffectsProcessor
import com.distantvision.ringerfactory.audio.AudioPreviewPlayer
import com.distantvision.ringerfactory.audio.MicRecorder
import com.distantvision.ringerfactory.audio.PcmAudioClip
import com.distantvision.ringerfactory.audio.SynthPreset
import com.distantvision.ringerfactory.audio.SynthScale
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.audio.ToneSynthesizer
import com.distantvision.ringerfactory.audio.ToneTargetType
import com.distantvision.ringerfactory.audio.TrimRange
import com.distantvision.ringerfactory.system.RingtoneRepository
import com.distantvision.ringerfactory.system.SavedToneItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

enum class StudioTab(val label: String) {
    TRIM("Editor"),
    SYNTH("Synth"),
    RECORD("Record"),
    LIBRARY("Library")
}

data class RingerFactoryUiState(
    val activeTab: StudioTab = StudioTab.TRIM,
    val sourceClip: PcmAudioClip? = null,
    val waveformPeaks: List<Float> = emptyList(),
    val trimRange: TrimRange = TrimRange(),
    val effects: AudioEffectsConfig = AudioEffectsConfig(),
    val loopPreview: Boolean = true,
    // Synth state
    val synthName: String = SynthScale.presets.first().name,
    val synthWaveform: SynthWaveform = SynthScale.presets.first().waveform,
    val synthBpm: Int = SynthScale.presets.first().bpm,
    val synthSteps: Set<Pair<Int, Int>> = SynthScale.presets.first().activeSteps,
    // Library & dialogs
    val savedTones: List<SavedToneItem> = emptyList(),
    val playingLibraryUri: Uri? = null,
    val applySheetToneItem: SavedToneItem? = null,
    val showApplySheet: Boolean = false,
    val pendingContactToneUri: Uri? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null
)

class RingerFactoryViewModel(application: Application) : AndroidViewModel(application) {

    private val previewPlayer = AudioPreviewPlayer()
    private val micRecorder = MicRecorder()

    private val _uiState = MutableStateFlow(RingerFactoryUiState())
    val uiState: StateFlow<RingerFactoryUiState> = _uiState.asStateFlow()

    val isPlaying: StateFlow<Boolean> = previewPlayer.isPlaying
    val playProgress: StateFlow<Float> = previewPlayer.progress
    val isRecording: StateFlow<Boolean> = micRecorder.isRecording
    val micLevel: StateFlow<Float> = micRecorder.level
    val recordElapsedMs: StateFlow<Long> = micRecorder.elapsedMs

    init {
        loadSynthToEditor(switchTab = false)
        refreshLibrary()
        // Clear active library URI whenever playback finishes naturally
        viewModelScope.launch {
            previewPlayer.isPlaying.collect { playing ->
                if (!playing && _uiState.value.playingLibraryUri != null) {
                    _uiState.update { it.copy(playingLibraryUri = null) }
                }
            }
        }
    }

    fun selectTab(tab: StudioTab) {
        previewPlayer.stop()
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

    fun importAudioUri(uri: Uri) {
        previewPlayer.stop()
        _uiState.update { it.copy(isBusy = true, playingLibraryUri = null, statusMessage = null) }
        viewModelScope.launch {
            val result = AudioDecoder.decodeUri(getApplication(), uri)
            result.fold(
                onSuccess = { clip ->
                    val peaks = withContext(Dispatchers.Default) {
                        AudioEffectsProcessor.extractPeaks(clip.samples)
                    }
                    _uiState.update {
                        it.copy(
                            activeTab = StudioTab.TRIM,
                            sourceClip = clip,
                            waveformPeaks = peaks,
                            trimRange = TrimRange(),
                            effects = AudioEffectsConfig(),
                            isBusy = false,
                            statusMessage = "Loaded \"${clip.title}\""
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

    fun updateTrimRange(range: TrimRange) {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { it.copy(trimRange = range.clamped()) }
    }

    fun nudgeTrimStart(deltaMs: Long) {
        val totalMs = _uiState.value.sourceClip?.durationMs ?: return
        if (totalMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / totalMs.toFloat()
        val current = _uiState.value.trimRange
        updateTrimRange(current.copy(startFraction = current.startFraction + deltaFrac))
    }

    fun nudgeTrimEnd(deltaMs: Long) {
        val totalMs = _uiState.value.sourceClip?.durationMs ?: return
        if (totalMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / totalMs.toFloat()
        val current = _uiState.value.trimRange
        updateTrimRange(current.copy(endFraction = current.endFraction + deltaFrac))
    }

    fun updateEffects(transform: (AudioEffectsConfig) -> AudioEffectsConfig) {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { state ->
            val clipDur = state.sourceClip?.durationMs ?: 30_000L
            state.copy(effects = transform(state.effects).clamped(clipDur))
        }
    }

    fun resetEffects() {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { it.copy(effects = AudioEffectsConfig()) }
    }

    fun toggleLoopPreview() {
        _uiState.update { it.copy(loopPreview = !it.loopPreview) }
    }

    fun toggleEditorPreview() {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
            return
        }
        val state = _uiState.value
        val clip = state.sourceClip ?: return
        viewModelScope.launch {
            val processed = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.process(clip, state.trimRange, state.effects)
            }
            previewPlayer.play(processed, viewModelScope, loop = state.loopPreview)
        }
    }

    // --- Synth controls ---

    fun toggleSynthStep(row: Int, col: Int) {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { state ->
            val pair = row to col
            val next = if (pair in state.synthSteps) state.synthSteps - pair else state.synthSteps + pair
            state.copy(synthSteps = next)
        }
    }

    fun setSynthWaveform(waveform: SynthWaveform) {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { it.copy(synthWaveform = waveform) }
    }

    fun setSynthBpm(bpm: Int) {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
        }
        _uiState.update { it.copy(synthBpm = bpm.coerceIn(60, 200)) }
    }

    fun applySynthPreset(preset: SynthPreset) {
        previewPlayer.stop()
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
        previewPlayer.stop()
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

    fun clearSynthGrid() {
        previewPlayer.stop()
        _uiState.update { it.copy(synthSteps = emptySet()) }
    }

    fun previewSynth() {
        if (previewPlayer.isPlaying.value) {
            previewPlayer.stop()
            return
        }
        val s = _uiState.value
        viewModelScope.launch {
            val clip = withContext(Dispatchers.Default) {
                ToneSynthesizer.renderPattern(s.synthName, s.synthSteps, s.synthWaveform, s.synthBpm)
            }
            previewPlayer.play(clip, viewModelScope, loop = true)
        }
    }

    fun loadSynthToEditor(switchTab: Boolean = true) {
        previewPlayer.stop()
        val s = _uiState.value
        viewModelScope.launch {
            val clip = withContext(Dispatchers.Default) {
                ToneSynthesizer.renderPattern(s.synthName, s.synthSteps, s.synthWaveform, s.synthBpm)
            }
            val peaks = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.extractPeaks(clip.samples)
            }
            _uiState.update {
                it.copy(
                    activeTab = if (switchTab) StudioTab.TRIM else it.activeTab,
                    sourceClip = clip,
                    waveformPeaks = peaks,
                    trimRange = TrimRange(),
                    effects = AudioEffectsConfig(fadeInMs = 20, fadeOutMs = 120)
                )
            }
        }
    }

    // --- Mic recorder controls ---

    fun startRecording(): Boolean {
        previewPlayer.stop()
        val started = micRecorder.start(getApplication(), viewModelScope)
        if (!started) {
            _uiState.update { it.copy(statusMessage = "Could not start microphone recorder.") }
        }
        return started
    }

    fun stopRecordingAndOpenEditor() {
        val clip = micRecorder.stop("Voice Tone") ?: return
        viewModelScope.launch {
            val peaks = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.extractPeaks(clip.samples)
            }
            _uiState.update {
                it.copy(
                    activeTab = StudioTab.TRIM,
                    sourceClip = clip,
                    waveformPeaks = peaks,
                    trimRange = TrimRange(),
                    effects = AudioEffectsConfig(normalize = true),
                    statusMessage = "Recorded %.1fs clip (Auto-Normalize enabled)".format(clip.durationMs / 1000.0)
                )
            }
        }
    }

    // --- Save & Apply ---

    fun openApplySheet() {
        previewPlayer.stop()
        _uiState.update { it.copy(showApplySheet = true, applySheetToneItem = null) }
    }

    fun openApplySheetForSavedTone(item: SavedToneItem) {
        previewPlayer.stop()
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
            val processed = withContext(Dispatchers.Default) {
                AudioEffectsProcessor.process(source, state.trimRange, state.effects)
            }
            val saveResult = RingtoneRepository.saveClipToMediaStore(
                context = getApplication(),
                clip = processed,
                displayTitle = title,
                targetType = targetType
            )

            saveResult.fold(
                onSuccess = { savedUri ->
                    refreshLibrary()
                    if (targetType == ToneTargetType.CONTACT) {
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                pendingContactToneUri = savedUri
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
                                    onSuccess = { "Applied \"$title\" as ${targetType.label}" },
                                    onFailure = { "Saved \"$title\", but grant Modify System Settings to apply it automatically." }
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
        val result = RingtoneRepository.assignContactRingtone(getApplication(), contactUri, toneUri)
        _uiState.update {
            it.copy(
                pendingContactToneUri = null,
                statusMessage = result.fold(
                    onSuccess = { "Assigned custom ringtone to contact." },
                    onFailure = { err -> err.localizedMessage ?: "Failed to assign contact ringtone." }
                )
            )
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
        if (_uiState.value.playingLibraryUri == item.uri && previewPlayer.isPlaying.value) {
            previewPlayer.stop()
            _uiState.update { it.copy(playingLibraryUri = null) }
            return
        }
        previewPlayer.stop()
        _uiState.update { it.copy(playingLibraryUri = item.uri) }
        viewModelScope.launch {
            val decoded = AudioDecoder.decodeUri(getApplication(), item.uri)
            decoded.fold(
                onSuccess = { clip ->
                    previewPlayer.play(clip, viewModelScope, loop = false)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            playingLibraryUri = null,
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

    fun deleteSavedTone(item: SavedToneItem) {
        if (_uiState.value.playingLibraryUri == item.uri) {
            previewPlayer.stop()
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
        previewPlayer.stop()
        micRecorder.stop()
        super.onCleared()
    }
}
