package com.distantvision.ringerfactory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RingVolume
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.ToneTargetType
import com.distantvision.ringerfactory.audio.formatTimeMs
import com.distantvision.ringerfactory.system.SavedToneItem

@Composable
fun LibraryScreen(
    tones: List<SavedToneItem>,
    onPreview: (SavedToneItem) -> Unit,
    onApplyDefault: (SavedToneItem, ToneTargetType) -> Unit,
    onDelete: (SavedToneItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Saved Tones", style = MaterialTheme.typography.titleLarge)

        if (tones.isEmpty()) {
            Text(
                text = "No saved Ringer-Factory clips yet. Create one in the Editor, Synth, or Record tab.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(tones, key = { it.uri.toString() }) { item ->
                    val badge = when {
                        item.isAlarm -> "Alarm"
                        item.isNotification -> "Notification"
                        else -> "Ringtone"
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "$badge • ${formatTimeMs(item.durationMs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row {
                                IconButton(onClick = { onPreview(item) }) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Preview")
                                }
                                IconButton(
                                    onClick = {
                                        val target = when {
                                            item.isAlarm -> ToneTargetType.ALARM
                                            item.isNotification -> ToneTargetType.NOTIFICATION
                                            else -> ToneTargetType.RINGTONE
                                        }
                                        onApplyDefault(item, target)
                                    }
                                ) {
                                    Icon(Icons.Filled.RingVolume, contentDescription = "Apply tone")
                                }
                                IconButton(onClick = { onDelete(item) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
