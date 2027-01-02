package com.distantvision.ringerfactory.system

import android.content.Context
import com.distantvision.ringerfactory.audio.SynthPreset
import com.distantvision.ringerfactory.audio.SynthWaveform

/**
 * Lightweight local persistence for user-created [SynthPreset] melodies backed by `SharedPreferences`.
 * Uses a self-contained line-delimited format so serialization requires zero external JSON dependencies
 * and can be unit-tested on the JVM without Android framework mocks.
 */
object CustomPresetStore {

    private const val PREFS_NAME = "ringer_factory_custom_presets"
    private const val KEY_PRESETS = "presets_v1"
    private const val MAX_CUSTOM_PRESETS = 20

    /** Loads all saved custom synth presets from local preferences. */
    fun load(context: Context): List<SynthPreset> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PRESETS, null)
            .orEmpty()
        return deserialize(raw)
    }

    /**
     * Saves or replaces a custom preset by [SynthPreset.name] (case-insensitive) and returns the updated list.
     * Caps stored presets at [MAX_CUSTOM_PRESETS] to keep preference payloads small.
     */
    fun save(context: Context, preset: SynthPreset): List<SynthPreset> {
        val cleanName = sanitizeName(preset.name)
        val normalized = preset.copy(name = cleanName)
        val existing = load(context).filterNot { it.name.equals(cleanName, ignoreCase = true) }
        val updated = (listOf(normalized) + existing).take(MAX_CUSTOM_PRESETS)
        persist(context, updated)
        return updated
    }

    /** Removes any custom preset matching [name] (case-insensitive) and returns the updated list. */
    fun delete(context: Context, name: String): List<SynthPreset> {
        val updated = load(context).filterNot { it.name.equals(name, ignoreCase = true) }
        persist(context, updated)
        return updated
    }

    private fun persist(context: Context, presets: List<SynthPreset>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESETS, serialize(presets))
            .apply()
    }

    /** Sanitizes preset names by stripping delimiter characters and enforcing a non-blank fallback. */
    fun sanitizeName(raw: String): String {
        return raw.replace("|", "")
            .replace("\n", " ")
            .replace("\r", " ")
            .trim()
            .take(32)
            .ifBlank { "My Riff" }
    }

    /** Serializes [presets] into a newline-delimited string (`name|waveform|bpm|r:c,r:c`). */
    fun serialize(presets: List<SynthPreset>): String {
        return presets.joinToString("\n") { p ->
            val steps = p.activeSteps
                .sortedWith(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
                .joinToString(",") { "${it.first}:${it.second}" }
            "${sanitizeName(p.name)}|${p.waveform.name}|${p.bpm.coerceIn(60, 200)}|$steps"
        }
    }

    /** Parses a serialized preset string, silently skipping malformed entries. */
    fun deserialize(raw: String): List<SynthPreset> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size < 4) return@mapNotNull null
                val name = parts[0].trim().ifBlank { return@mapNotNull null }
                val waveform = runCatching { SynthWaveform.valueOf(parts[1]) }.getOrNull()
                    ?: return@mapNotNull null
                val bpm = parts[2].toIntOrNull()?.coerceIn(60, 200) ?: return@mapNotNull null
                val steps = parts[3]
                    .split(",")
                    .filter { it.isNotBlank() }
                    .mapNotNull { token ->
                        val rc = token.split(":")
                        if (rc.size != 2) return@mapNotNull null
                        val r = rc[0].toIntOrNull() ?: return@mapNotNull null
                        val c = rc[1].toIntOrNull() ?: return@mapNotNull null
                        r to c
                    }
                    .toSet()
                SynthPreset(name = name, waveform = waveform, bpm = bpm, activeSteps = steps)
            }
            .toList()
    }
}
