package com.distantvision.ringerfactory.ui.screens

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RingVolume
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.formatTimeMs
import com.distantvision.ringerfactory.system.SavedToneItem
import com.distantvision.ringerfactory.ui.theme.ForgedAmber

private enum class LibraryFilter(val label: String) {
    ALL("All"),
    RINGTONE("Ringtone"),
    NOTIFICATION("Notification"),
    ALARM("Alarm")
}

/**
 * Saved Tones library tab backed by `MediaStore`, providing persisted title search, category
 * filter chips (`All`, `Ringtone`, `Notification`, `Alarm`), and 2-row action cards (Play/Stop,
 * Edit, Re-apply, Share, and confirmation-guarded Delete).
 */
@Composable
fun LibraryScreen(
    tones: List<SavedToneItem>,
    playingUri: Uri?,
    onTogglePreview: (SavedToneItem) -> Unit,
    onEdit: (SavedToneItem) -> Unit,
    onOpenApply: (SavedToneItem) -> Unit,
    onShare: (SavedToneItem) -> Unit,
    onDelete: (SavedToneItem) -> Unit
) {
    var pendingDelete by remember { mutableStateOf<SavedToneItem?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }

    val filteredTones = remember(tones, searchQuery, selectedFilter) {
        val q = searchQuery.trim().lowercase()
        tones.filter { item ->
            val matchesCategory = when (selectedFilter) {
                LibraryFilter.ALL -> true
                LibraryFilter.ALARM -> item.isAlarm
                LibraryFilter.NOTIFICATION -> item.isNotification && !item.isAlarm
                LibraryFilter.RINGTONE -> !item.isAlarm && !item.isNotification
            }
            val matchesQuery = q.isEmpty() || item.title.lowercase().contains(q)
            matchesCategory && matchesQuery
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Saved Tones", style = MaterialTheme.typography.titleLarge)

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search saved tones...") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibraryFilter.entries.forEach { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = { Text(filter.label) }
                )
            }
        }

        if (tones.isEmpty()) {
            Text(
                text = "No saved Ringer-Factory clips yet. Create one in the Editor, Synth, or Record tab.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (filteredTones.isEmpty()) {
            Text(
                text = "No saved tones match your current search or filter.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filteredTones, key = { it.uri.toString() }) { item ->
                    val isThisPlaying = playingUri == item.uri
                    val badge = when {
                        item.isAlarm -> "Alarm"
                        item.isNotification -> "Notification"
                        else -> "Ringtone"
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$badge • ${formatTimeMs(item.durationMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isThisPlaying) ForgedAmber else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { onTogglePreview(item) }) {
                                    Icon(
                                        imageVector = if (isThisPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                        contentDescription = if (isThisPlaying) "Stop" else "Preview",
                                        tint = if (isThisPlaying) ForgedAmber else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(onClick = { onEdit(item) }) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Open in Editor")
                                }
                                IconButton(onClick = { onOpenApply(item) }) {
                                    Icon(Icons.Filled.RingVolume, contentDescription = "Apply tone")
                                }
                                IconButton(onClick = { onShare(item) }) {
                                    Icon(Icons.Filled.Share, contentDescription = "Share tone")
                                }
                                IconButton(onClick = { pendingDelete = item }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete \"${target.title}\"?") },
            text = {
                Text("If this tone is currently set as your ringtone, notification, or alarm, Android may revert to the system default.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDelete(target)
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
