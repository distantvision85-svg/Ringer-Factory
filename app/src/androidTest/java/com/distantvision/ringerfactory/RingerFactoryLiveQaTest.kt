package com.distantvision.ringerfactory

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.distantvision.ringerfactory.audio.AudioEncoder
import com.distantvision.ringerfactory.audio.DEFAULT_SAMPLE_RATE
import com.distantvision.ringerfactory.audio.PcmAudioClip
import com.distantvision.ringerfactory.audio.WavCodec
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Instrumented QA suite executed on a live KVM Pixel 6 (API 34) Android Emulator in GitHub Actions.
 * Verifies 4-tab Compose navigation, Synth scales, Editor zoom/Undo/Redo, Apply sheet format chips,
 * Library filters, and native `MediaCodec`/`MediaMuxer` M4A + WAV encoding round-trips.
 */
@RunWith(AndroidJUnit4::class)
class RingerFactoryLiveQaTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun captureScreenshot(name: String) {
        composeRule.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "qa_screenshots")
        dir.mkdirs()
        val outFile = File(dir, "$name.png")
        FileOutputStream(outFile).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        bitmap.recycle()
    }

    @Test
    fun fullNavigationSynthEditorApplySheetAndScreenshots() {
        // 1. Launch & bottom navigation verification
        composeRule.onNodeWithText("Ringer-Factory").assertIsDisplayed()
        composeRule.onNodeWithText("Editor").assertIsDisplayed()
        composeRule.onNodeWithText("Synth").assertIsDisplayed()
        composeRule.onNodeWithText("Record").assertIsDisplayed()
        composeRule.onNodeWithText("Library").assertIsDisplayed()
        captureScreenshot("01_editor_initial")

        // 2. Synth tab -> verify scale & octave selectors -> Send melody to Editor
        composeRule.onNodeWithText("Synth").performClick()
        composeRule.onNodeWithText("Edit").assertIsDisplayed()
        composeRule.onNodeWithText("Pentatonic").assertIsDisplayed()
        composeRule.onNodeWithText("Major").assertIsDisplayed()
        composeRule.onNodeWithText("Minor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save preset").assertIsDisplayed()
        composeRule.onNodeWithText("Major").performClick()
        composeRule.onNodeWithText("Pentatonic").performClick()
        captureScreenshot("02_synth_tab")

        composeRule.onNodeWithText("Edit").performClick()
        composeRule.onNodeWithText("Save & Apply").assertIsDisplayed()
        composeRule.onNodeWithText("Reset FX").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Undo").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Redo").assertIsDisplayed()
        composeRule.onNodeWithText("Auto-Trim").assertIsDisplayed()
        composeRule.onNodeWithText("2x").assertIsDisplayed()
        composeRule.onNodeWithText("2x").performClick()
        composeRule.onNodeWithText("4x").performClick()
        composeRule.onNodeWithText("1x").performClick()
        captureScreenshot("03_editor_loaded")

        // 3. Apply Tone Sheet -> verify WAV/M4A chips and Apply buttons render
        composeRule.onNodeWithText("Save & Apply").performClick()
        composeRule.onNodeWithText("Save & Apply Tone").assertIsDisplayed()
        composeRule.onNodeWithText("WAV (Lossless)").assertIsDisplayed()
        composeRule.onNodeWithText("M4A (Compact)").assertIsDisplayed()
        composeRule.onNodeWithText("M4A (Compact)").performClick()
        composeRule.onNodeWithText("Set as Default Ringtone").assertIsDisplayed()
        captureScreenshot("04_apply_sheet")

        // Dismiss Apply sheet via Back
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()

        // 4. Record tab
        composeRule.onNodeWithText("Record").performClick()
        captureScreenshot("05_record_tab")

        // 5. Library tab -> verify search & category filter chips
        composeRule.onNodeWithText("Library").performClick()
        composeRule.onNodeWithText("Saved Tones").assertIsDisplayed()
        composeRule.onNodeWithText("All").assertIsDisplayed()
        composeRule.onNodeWithText("Ringtone").assertIsDisplayed()
        composeRule.onNodeWithText("Notification").assertIsDisplayed()
        composeRule.onNodeWithText("Alarm").assertIsDisplayed()
        composeRule.onNodeWithText("Alarm").performClick()
        composeRule.onNodeWithText("All").performClick()
        captureScreenshot("06_library_tab")
    }

    @Test
    fun realMediaCodecM4aAndWavRoundTrip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sampleCount = DEFAULT_SAMPLE_RATE // 1.0 second
        val samples = ShortArray(sampleCount) { i ->
            val angle = 2.0 * PI * 440.0 * i / DEFAULT_SAMPLE_RATE
            (sin(angle) * 20000.0).roundToInt().toShort()
        }
        val clip = PcmAudioClip(
            title = "QA Test Tone",
            samples = samples,
            sampleRate = DEFAULT_SAMPLE_RATE
        )

        // Verify native MediaCodec + MediaMuxer M4A encoding on real Android OS
        val m4aResult = AudioEncoder.encodeM4aBytes(context, clip)
        assertTrue("M4A encoding failed: ${m4aResult.exceptionOrNull()}", m4aResult.isSuccess)
        val m4aBytes = m4aResult.getOrThrow()
        assertTrue("M4A output too small (${m4aBytes.size} bytes)", m4aBytes.size > 1000)
        val headerStr = String(m4aBytes.copyOfRange(0, minOf(32, m4aBytes.size)), Charsets.ISO_8859_1)
        assertTrue("M4A header missing ftyp box", headerStr.contains("ftyp"))

        // Verify WAV round-trip
        val wavBytes = WavCodec.encode(clip.samples, clip.sampleRate)
        val decoded = WavCodec.decode(wavBytes, clip.title)
        assertTrue("WAV decode failed", decoded != null && decoded.samples.size == clip.samples.size)
    }
}
