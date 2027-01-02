package com.distantvision.ringerfactory.system

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import com.distantvision.ringerfactory.audio.AudioEncoder
import com.distantvision.ringerfactory.audio.ExportFormat
import com.distantvision.ringerfactory.audio.PcmAudioClip
import com.distantvision.ringerfactory.audio.ToneTargetType
import com.distantvision.ringerfactory.audio.WavCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Metadata for a Ringer-Factory audio file discovered in Android `MediaStore`. */
data class SavedToneItem(
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val isRingtone: Boolean,
    val isNotification: Boolean,
    val isAlarm: Boolean
)

/** Outcome of exporting a clip to `MediaStore`, including whether M4A encoding fell back to WAV. */
data class SavedToneResult(
    val uri: Uri,
    val actualFormat: ExportFormat,
    val usedWavFallback: Boolean
)

/**
 * Handles MediaStore export (WAV or M4A), WRITE_SETTINGS checks, default system tone assignment,
 * per-contact ringtone assignment, sharing, and listing saved Ringer-Factory audio entries.
 */
object RingtoneRepository {

    private const val FOLDER_TAG = "Ringer-Factory"

    /** Returns `true` on Android 8-9 (API 26-28) where external storage permissions are required for MediaStore writes. */
    fun needsLegacyStoragePermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun canWriteSystemSettings(context: Context): Boolean = Settings.System.canWrite(context)

    fun createWriteSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))

    fun createShareToneIntent(item: SavedToneItem): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, item.uri)
                putExtra(Intent.EXTRA_SUBJECT, item.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Share \"${item.title}\""
        )

    /**
     * Encodes [clip] as [format] (falling back to lossless WAV if M4A encoding fails) and publishes it
     * to `MediaStore` under `Ringtones/Ringer-Factory`, `Notifications/Ringer-Factory`, or `Alarms/Ringer-Factory`.
     * Uses scoped `IS_PENDING` atomic publication on Android 10+ and direct file write + registration on API 26-28.
     */
    suspend fun saveClipToMediaStore(
        context: Context,
        clip: PcmAudioClip,
        displayTitle: String,
        targetType: ToneTargetType,
        format: ExportFormat = ExportFormat.WAV
    ): Result<SavedToneResult> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = displayTitle.trim()
                .replace(Regex("[^A-Za-z0-9 _-]"), "")
                .ifBlank { "RingerFactory_${System.currentTimeMillis()}" }

            val (actualFormat, encodedBytes) = if (format == ExportFormat.M4A) {
                val m4a = AudioEncoder.encodeM4aBytes(context, clip).getOrNull()
                if (m4a != null) {
                    ExportFormat.M4A to m4a
                } else {
                    ExportFormat.WAV to WavCodec.encode(clip.samples, clip.sampleRate)
                }
            } else {
                ExportFormat.WAV to WavCodec.encode(clip.samples, clip.sampleRate)
            }

            val fileName = "$safeName.${actualFormat.extension}"

            val isRingtone = targetType == ToneTargetType.RINGTONE || targetType == ToneTargetType.CONTACT
            val isNotification = targetType == ToneTargetType.NOTIFICATION
            val isAlarm = targetType == ToneTargetType.ALARM

            val relativeDir = when (targetType) {
                ToneTargetType.NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS
                ToneTargetType.ALARM -> Environment.DIRECTORY_ALARMS
                else -> Environment.DIRECTORY_RINGTONES
            }

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.TITLE, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, actualFormat.mimeType)
                put(MediaStore.Audio.Media.ARTIST, FOLDER_TAG)
                put(MediaStore.Audio.Media.DURATION, clip.durationMs)
                put(MediaStore.Audio.Media.IS_RINGTONE, isRingtone)
                put(MediaStore.Audio.Media.IS_NOTIFICATION, isNotification)
                put(MediaStore.Audio.Media.IS_ALARM, isAlarm)
                put(MediaStore.Audio.Media.IS_MUSIC, false)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativeDir/$FOLDER_TAG")
                values.put(MediaStore.MediaColumns.IS_PENDING, 1)

                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Failed to create MediaStore entry.")

                try {
                    resolver.openOutputStream(uri)?.use { stream ->
                        stream.write(encodedBytes)
                        stream.flush()
                    } ?: error("Failed to open MediaStore output stream.")

                    val publishValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(uri, publishValues, null, null)
                    SavedToneResult(
                        uri = uri,
                        actualFormat = actualFormat,
                        usedWavFallback = format == ExportFormat.M4A && actualFormat == ExportFormat.WAV
                    )
                } catch (e: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
            } else {
                @Suppress("DEPRECATION")
                val baseDir = Environment.getExternalStoragePublicDirectory(relativeDir)
                val appDir = File(baseDir, FOLDER_TAG).apply { mkdirs() }
                val candidate = File(appDir, fileName)
                val outFile = if (candidate.exists()) {
                    File(appDir, "${safeName}_${System.currentTimeMillis()}.${actualFormat.extension}")
                } else {
                    candidate
                }
                FileOutputStream(outFile).use { it.write(encodedBytes) }

                @Suppress("DEPRECATION")
                values.put(MediaStore.MediaColumns.DATA, outFile.absolutePath)
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Failed to register tone in MediaStore.")
                SavedToneResult(
                    uri = uri,
                    actualFormat = actualFormat,
                    usedWavFallback = format == ExportFormat.M4A && actualFormat == ExportFormat.WAV
                )
            }
        }
    }

    /** Sets [uri] as the system default ringtone, notification, or alarm (requires `WRITE_SETTINGS`). */
    suspend fun applyDefaultSystemTone(
        context: Context,
        uri: Uri,
        targetType: ToneTargetType
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(canWriteSystemSettings(context)) {
                "System write settings permission is required to apply default tones."
            }
            val managerType = when (targetType) {
                ToneTargetType.RINGTONE -> RingtoneManager.TYPE_RINGTONE
                ToneTargetType.NOTIFICATION -> RingtoneManager.TYPE_NOTIFICATION
                ToneTargetType.ALARM -> RingtoneManager.TYPE_ALARM
                ToneTargetType.CONTACT -> RingtoneManager.TYPE_RINGTONE
            }
            RingtoneManager.setActualDefaultRingtoneUri(context, managerType, uri)
        }
    }

    /** Assigns [toneUri] to `ContactsContract.Contacts.CUSTOM_RINGTONE` for [contactUri] (requires `WRITE_CONTACTS`). */
    suspend fun assignContactRingtone(
        context: Context,
        contactUri: Uri,
        toneUri: Uri
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val values = ContentValues().apply {
                put(ContactsContract.Contacts.CUSTOM_RINGTONE, toneUri.toString())
            }
            val updated = context.contentResolver.update(contactUri, values, null, null)
            require(updated > 0) { "Could not update the selected contact's ringtone." }
            updated
        }
    }

    /**
     * Queries `MediaStore` for saved Ringer-Factory tones newest-first.
     * Matches on `RELATIVE_PATH` (API 29+) or `DATA` (API 26-28) because `MediaScanner` strips `ARTIST` on WAV files.
     */
    suspend fun listSavedTones(context: Context): List<SavedToneItem> = withContext(Dispatchers.IO) {
        runCatching {
            val items = mutableListOf<SavedToneItem>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.IS_RINGTONE,
                MediaStore.Audio.Media.IS_NOTIFICATION,
                MediaStore.Audio.Media.IS_ALARM
            )

            // Match by RELATIVE_PATH on API 29+ because MediaScanner resets ARTIST on WAV files
            val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            } else {
                @Suppress("DEPRECATION")
                "${MediaStore.MediaColumns.DATA} LIKE ?"
            }
            val selectionArgs = arrayOf("%$FOLDER_TAG%")
            val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val ringCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RINGTONE)
                val notifCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_NOTIFICATION)
                val alarmCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_ALARM)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    items.add(
                        SavedToneItem(
                            uri = contentUri,
                            title = cursor.getString(titleCol) ?: "Untitled Tone",
                            durationMs = cursor.getLong(durCol),
                            isRingtone = cursor.getInt(ringCol) != 0,
                            isNotification = cursor.getInt(notifCol) != 0,
                            isAlarm = cursor.getInt(alarmCol) != 0
                        )
                    )
                }
            }
            items
        }.getOrDefault(emptyList())
    }

    /** Deletes the `MediaStore` entry at [uri] and returns `true` if at least one row was removed. */
    suspend fun deleteSavedTone(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
    }
}
