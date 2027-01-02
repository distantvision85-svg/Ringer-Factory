package com.distantvision.ringerfactory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RingVolume
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.ExportFormat
import com.distantvision.ringerfactory.audio.ToneTargetType

/**
 * Modal bottom sheet for naming, choosing export format (WAV/M4A), and applying a tone as
 * Ringtone, Notification, Alarm, or Per-Contact ringtone.
 *
 * Uses `verticalScroll`, `navigationBarsPadding`, and `imePadding` so action buttons remain
 * reachable on compact screens when the IME keyboard is open, and `rememberSaveable` so title
 * and format choices survive screen rotation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApplyToneSheet(
    initialTitle: String,
    isExistingTone: Boolean = false,
    canWriteSettings: Boolean,
    isBusy: Boolean,
    onRequestWriteSettings: () -> Unit,
    onApply: (title: String, targetType: ToneTargetType, format: ExportFormat) -> Unit,
    onDismiss: () -> Unit
) {
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var exportFormat by rememberSaveable { mutableStateOf(ExportFormat.WAV) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isExistingTone) "Apply Saved Tone" else "Save & Apply Tone",
                style = MaterialTheme.typography.titleLarge
            )

            if (isExistingTone) {
                Text(
                    text = initialTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Tone Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = exportFormat == fmt,
                            onClick = { exportFormat = fmt },
                            label = { Text(fmt.label) }
                        )
                    }
                }
            }

            if (!canWriteSettings) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Android requires \"Modify system settings\" permission to set default ringtones, notifications, and alarms.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        OutlinedButton(
                            onClick = onRequestWriteSettings,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Grant System Settings Access")
                        }
                    }
                }
            }

            ApplyOptionRow(
                icon = Icons.Filled.RingVolume,
                label = "Set as Default Ringtone",
                enabled = !isBusy,
                primary = true,
                onClick = { onApply(title, ToneTargetType.RINGTONE, exportFormat) }
            )
            ApplyOptionRow(
                icon = Icons.Filled.Notifications,
                label = "Set as Notification Sound",
                enabled = !isBusy,
                primary = false,
                onClick = { onApply(title, ToneTargetType.NOTIFICATION, exportFormat) }
            )
            ApplyOptionRow(
                icon = Icons.Filled.Alarm,
                label = "Set as Alarm Sound",
                enabled = !isBusy,
                primary = false,
                onClick = { onApply(title, ToneTargetType.ALARM, exportFormat) }
            )
            ApplyOptionRow(
                icon = Icons.Filled.Person,
                label = "Assign to a Specific Contact",
                enabled = !isBusy,
                primary = false,
                onClick = { onApply(title, ToneTargetType.CONTACT, exportFormat) }
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ApplyOptionRow(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit
) {
    if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, contentDescription = null)
                Text(label)
            }
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, contentDescription = null)
                Text(label)
            }
        }
    }
}
