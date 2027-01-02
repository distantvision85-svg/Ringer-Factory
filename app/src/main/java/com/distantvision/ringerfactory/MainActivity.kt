package com.distantvision.ringerfactory

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.distantvision.ringerfactory.audio.ExportFormat
import com.distantvision.ringerfactory.audio.ToneTargetType
import com.distantvision.ringerfactory.system.RingtoneRepository
import com.distantvision.ringerfactory.ui.RingerFactoryViewModel
import com.distantvision.ringerfactory.ui.StudioTab
import com.distantvision.ringerfactory.ui.components.ApplyToneSheet
import com.distantvision.ringerfactory.ui.screens.LibraryScreen
import com.distantvision.ringerfactory.ui.screens.RecordScreen
import com.distantvision.ringerfactory.ui.screens.SynthScreen
import com.distantvision.ringerfactory.ui.screens.TrimScreen
import com.distantvision.ringerfactory.ui.theme.RingerFactoryTheme

/**
 * Single-activity Compose host configuring edge-to-edge dark system bars and mounting [RingerFactoryApp].
 */
class MainActivity : ComponentActivity() {

    private var incomingAudioUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingAudioUri = extractSharedAudioUri(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            RingerFactoryTheme {
                RingerFactoryApp(
                    incomingAudioUri = incomingAudioUri,
                    onConsumeIncomingUri = { incomingAudioUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedAudioUri(intent)?.let { incomingAudioUri = it }
    }

    /** Extracts a shared or viewed `audio/*` [Uri] from `ACTION_SEND` or `ACTION_VIEW` intents. */
    private fun extractSharedAudioUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
    }
}

private data class PendingLegacySave(
    val title: String,
    val target: ToneTargetType,
    val format: ExportFormat
)

private enum class PermissionRationale {
    MICROPHONE,
    CONTACTS
}

/**
 * Root Compose scaffold wiring lifecycle cleanup (`ON_RESUME` settings check, `ON_STOP` audio stop),
 * SAF/permission launchers with in-app rationale dialogs, bottom navigation, and [ApplyToneSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingerFactoryApp(
    viewModel: RingerFactoryViewModel = viewModel(),
    incomingAudioUri: Uri? = null,
    onConsumeIncomingUri: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val isRecording by viewModel.isRecording.collectAsState()

    var canWriteSettings by remember {
        mutableStateOf(RingtoneRepository.canWriteSystemSettings(context))
    }
    var pendingLegacySave by remember { mutableStateOf<PendingLegacySave?>(null) }
    var pendingRationale by remember { mutableStateOf<PermissionRationale?>(null) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    canWriteSettings = RingtoneRepository.canWriteSystemSettings(context)
                }
                Lifecycle.Event.ON_STOP -> {
                    viewModel.onAppBackgrounded()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(incomingAudioUri) {
        val uri = incomingAudioUri ?: return@LaunchedEffect
        viewModel.importAudioUri(uri)
        onConsumeIncomingUri()
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudioUri(uri)
        }
    }

    val recordPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startRecording()
        } else {
            viewModel.reportMessage("Microphone permission is required to record audio.")
        }
    }

    val contactPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact()
    ) { contactUri ->
        if (contactUri != null) {
            viewModel.completeContactAssignment(contactUri)
        } else {
            viewModel.cancelContactAssignment()
        }
    }

    val contactPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val ok = perms[Manifest.permission.WRITE_CONTACTS] == true
        if (ok) {
            contactPicker.launch(null)
        } else {
            viewModel.cancelContactAssignment()
            viewModel.reportMessage("Contacts permission is required to assign a per-contact ringtone.")
        }
    }

    val launchContactFlow: () -> Unit = {
        val hasWrite = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasWrite) {
            contactPicker.launch(null)
        } else {
            pendingRationale = PermissionRationale.CONTACTS
        }
    }

    val legacyStoragePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val readOk = perms[Manifest.permission.READ_EXTERNAL_STORAGE] == true
        val writeOk = perms[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true
        val pending = pendingLegacySave
        pendingLegacySave = null
        if (readOk || writeOk) {
            viewModel.refreshLibrary()
        }
        if (pending != null) {
            if (writeOk) {
                viewModel.saveAndApply(
                    title = pending.title,
                    targetType = pending.target,
                    format = pending.format,
                    onNeedContactPicker = { launchContactFlow() }
                )
            } else {
                viewModel.reportMessage("Storage permission is required on Android 8–9 to save ringtones.")
            }
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Ringer-Factory") }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                val tabs = listOf(
                    StudioTab.TRIM to Icons.Filled.GraphicEq,
                    StudioTab.SYNTH to Icons.Filled.Piano,
                    StudioTab.RECORD to Icons.Filled.Mic,
                    StudioTab.LIBRARY to Icons.Filled.LibraryMusic
                )
                tabs.forEach { (tab, icon) ->
                    NavigationBarItem(
                        selected = state.activeTab == tab,
                        onClick = {
                            viewModel.selectTab(tab)
                            if (tab == StudioTab.LIBRARY &&
                                RingtoneRepository.needsLegacyStoragePermission() &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.READ_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                legacyStoragePermLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_EXTERNAL_STORAGE,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                                    )
                                )
                            }
                        },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            if (state.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            when (state.activeTab) {
                StudioTab.TRIM -> TrimScreen(
                    state = state,
                    isPlaying = isPlaying,
                    playProgressFlow = viewModel.playProgress,
                    onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                    onTrimChange = viewModel::updateTrimRange,
                    onNudgeStart = viewModel::nudgeTrimStart,
                    onNudgeEnd = viewModel::nudgeTrimEnd,
                    onAutoTrimSilence = viewModel::autoTrimSilence,
                    onZoomChange = viewModel::setWaveformZoom,
                    onPanChange = viewModel::setWaveformPan,
                    onSeekTrackWindow = viewModel::seekImportedWindow,
                    onEffectsChange = viewModel::updateEffects,
                    onResetEffects = viewModel::resetEffects,
                    onUndo = viewModel::undoEditor,
                    onRedo = viewModel::redoEditor,
                    onTogglePreview = viewModel::toggleEditorPreview,
                    onToggleLoop = viewModel::toggleLoopPreview,
                    onSaveAndApply = viewModel::openApplySheet
                )
                StudioTab.SYNTH -> SynthScreen(
                    state = state,
                    isPlaying = isPlaying,
                    playProgressFlow = viewModel.playProgress,
                    onToggleStep = viewModel::toggleSynthStep,
                    onWaveformSelect = viewModel::setSynthWaveform,
                    onScaleSelect = viewModel::setSynthScaleType,
                    onOctaveSelect = viewModel::setSynthOctave,
                    onBpmChange = viewModel::setSynthBpm,
                    onPresetSelect = viewModel::applySynthPreset,
                    onSaveCustomPreset = viewModel::saveCustomSynthPreset,
                    onDeleteCustomPreset = viewModel::deleteCustomSynthPreset,
                    onRandomizeGrid = viewModel::randomizeSynthGrid,
                    onClearGrid = viewModel::clearSynthGrid,
                    onPreview = viewModel::previewSynth,
                    onSendToEditor = { viewModel.loadSynthToEditor(switchTab = true) }
                )
                StudioTab.RECORD -> RecordScreen(
                    isRecording = isRecording,
                    micLevelFlow = viewModel.micLevel,
                    elapsedMsFlow = viewModel.recordElapsedMs,
                    onStartRecord = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            viewModel.startRecording()
                        } else {
                            pendingRationale = PermissionRationale.MICROPHONE
                        }
                    },
                    onStopRecord = viewModel::stopRecordingAndOpenEditor
                )
                StudioTab.LIBRARY -> LibraryScreen(
                    tones = state.savedTones,
                    playingUri = state.playingLibraryUri,
                    onTogglePreview = viewModel::toggleSavedTonePreview,
                    onEdit = viewModel::editSavedTone,
                    onOpenApply = viewModel::openApplySheetForSavedTone,
                    onShare = { item ->
                        runCatching {
                            context.startActivity(RingtoneRepository.createShareToneIntent(item))
                        }.onFailure {
                            viewModel.reportMessage("No compatible app found to share audio.")
                        }
                    },
                    onDelete = viewModel::deleteSavedTone
                )
            }
        }
    }

    if (state.showApplySheet) {
        val isExisting = state.applySheetToneItem != null
        val sheetTitle = state.applySheetToneItem?.title
            ?: state.sourceClip?.title
            ?: "Custom Tone"
        ApplyToneSheet(
            initialTitle = sheetTitle,
            isExistingTone = isExisting,
            canWriteSettings = canWriteSettings,
            isBusy = state.isBusy,
            onRequestWriteSettings = {
                context.startActivity(RingtoneRepository.createWriteSettingsIntent(context))
            },
            onApply = { title, target, format ->
                val needsLegacyWrite = !isExisting &&
                    RingtoneRepository.needsLegacyStoragePermission() &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) != PackageManager.PERMISSION_GRANTED
                if (needsLegacyWrite) {
                    pendingLegacySave = PendingLegacySave(title, target, format)
                    legacyStoragePermLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                        )
                    )
                } else {
                    viewModel.saveAndApply(
                        title = title,
                        targetType = target,
                        format = format,
                        onNeedContactPicker = { launchContactFlow() }
                    )
                }
            },
            onDismiss = viewModel::dismissApplySheet
        )
    }

    when (pendingRationale) {
        PermissionRationale.MICROPHONE -> {
            AlertDialog(
                onDismissRequest = { pendingRationale = null },
                title = { Text("Microphone Access") },
                text = {
                    Text("Ringer-Factory uses your microphone only while recording a voice clip in the Record tab. Recorded audio stays strictly on your device.")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingRationale = null
                            recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    ) {
                        Text("Continue")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingRationale = null }) {
                        Text("Not Now")
                    }
                }
            )
        }
        PermissionRationale.CONTACTS -> {
            AlertDialog(
                onDismissRequest = {
                    pendingRationale = null
                    viewModel.cancelContactAssignment()
                },
                title = { Text("Contacts Access") },
                text = {
                    Text("Ringer-Factory needs Contacts permission so you can pick a person and assign a custom ringtone to them. No contact data ever leaves your device.")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingRationale = null
                            contactPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_CONTACTS,
                                    Manifest.permission.WRITE_CONTACTS
                                )
                            )
                        }
                    ) {
                        Text("Continue")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            pendingRationale = null
                            viewModel.cancelContactAssignment()
                        }
                    ) {
                        Text("Not Now")
                    }
                }
            )
        }
        null -> Unit
    }
}
