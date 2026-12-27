package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.core.text.Wer
import com.example.voiceinputlab.speech.OfflineEngineFactory
import com.example.voiceinputlab.speech.TranscriptionEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * End-to-end checks of the offline models on the emulator/device.
 *
 * Models are downloaded on demand (and reused across runs while the app data stays installed).
 * Audio fixtures come from the androidTest assets, populated from voice-input-lab/testdata.
 */
@RunWith(AndroidJUnit4::class)
class OfflineRecognitionTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager
    private lateinit var jfkSamples: FloatArray
    private var engine: TranscriptionEngine? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val decoded = testAssets.open(JFK_ASSET).use { WavCodec.decodeWav(it.readBytes(), targetSampleRate = 16_000) }
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(11.0f, decoded.durationSeconds, 0.05f)
        jfkSamples = decoded.samples
    }

    @After
    fun tearDown() {
        engine?.close()
    }

    @Test
    fun modelManager_downloadsVerifiesAndDeletesSmallModel() = runBlocking {
        val spec = ModelCatalog.sileroVad
        modelManager.delete(spec)
        assertFalse(modelManager.isInstalled(spec))

        val result = modelManager.download(spec) { completed, total ->
            Log.d(TAG, "silero-vad progress: $completed/$total")
        }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
        assertTrue(modelManager.isInstalled(spec))
        assertEquals(spec.totalBytes, modelManager.installedBytes(spec))

        assertTrue(modelManager.delete(spec))
        assertFalse(modelManager.isInstalled(spec))
    }

    @Test
    fun moonshineBase_transcribesJfk() {
        val spec = ModelCatalog.moonshineBaseEnInt8
        val result = transcribe(spec)
        assertTranscript(spec, result, maxWer = 0.15f)
    }

    @Test
    fun whisperBaseEn_transcribesJfk() {
        val spec = ModelCatalog.whisperBaseEnInt8
        val result = transcribe(spec)
        assertTranscript(spec, result, maxWer = 0.15f)
    }

    @Test
    fun parakeetV2_transcribesJfk() {
        val spec = ModelCatalog.parakeetV2Int8
        val result = transcribe(spec)
        assertTranscript(spec, result, maxWer = 0.10f)
    }

    private fun transcribe(spec: ModelSpec): com.example.voiceinputlab.speech.TranscriptionResult {
        if (!modelManager.isInstalled(spec)) {
            Log.i(TAG, "Downloading ${spec.id} (${spec.totalBytes / (1024 * 1024)} MB)")
            val result = runBlocking { modelManager.download(spec) }
            assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
        }
        val active = OfflineEngineFactory.create(context, modelManager, spec)
        engine = active
        return runBlocking { active.transcribe(jfkSamples, 16_000) }
    }

    private fun assertTranscript(
        spec: ModelSpec,
        result: com.example.voiceinputlab.speech.TranscriptionResult,
        maxWer: Float,
    ) {
        val wer = Wer.wordErrorRate(JFK_REFERENCE, result.text)
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "%s: text=\"%s\" elapsed=%d ms rtf=%.3f wer=%.3f",
                spec.id,
                result.text,
                result.elapsedMs,
                result.realTimeFactor,
                wer,
            ),
        )
        assertTrue("Empty transcript from ${spec.id}", result.text.isNotBlank())
        assertTrue("WER too high for ${spec.id}: $wer (text=\"${result.text}\")", wer <= maxWer)
    }

    companion object {
        private const val TAG = "VoiceInputLabTest"
        private const val JFK_ASSET = "jfk.wav"
        private const val JFK_REFERENCE =
            "And so my fellow Americans ask not what your country can do for you ask what you can do for your country."
    }
}
