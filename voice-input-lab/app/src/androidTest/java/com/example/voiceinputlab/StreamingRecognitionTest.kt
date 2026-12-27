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
import com.example.voiceinputlab.speech.StreamingSimulator
import com.example.voiceinputlab.speech.StreamingSpeechEngine
import com.example.voiceinputlab.speech.VadSegmenter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class StreamingRecognitionTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager
    private lateinit var jfkSamples: FloatArray
    private var streamingEngine: StreamingSpeechEngine? = null
    private var vad: VadSegmenter? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        jfkSamples = testAssets.open(JFK_ASSET).use {
            WavCodec.decodeWav(it.readBytes(), targetSampleRate = 16_000).samples
        }
        ensureInstalled(ModelCatalog.zipformerEnStreaming)
        ensureInstalled(ModelCatalog.sileroVad)
    }

    @After
    fun tearDown() {
        streamingEngine?.close()
        vad?.close()
    }

    @Test
    fun zipformerStreaming_emitsGrowingPartialsAndAccurateFinalSegments() {
        val engine = StreamingSpeechEngine(context, ModelCatalog.zipformerEnStreaming, modelManager).also {
            streamingEngine = it
        }
        val session = engine.startSession()
        val events = try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = false).run(session, jfkSamples)
        } finally {
            session.close()
        }

        val distinctNonEmptyPartials = events.filter { !it.isFinal }.map { it.text }.filter { it.isNotBlank() }.distinct()
        val segments = StreamingSimulator.finalizedSegments(events)
        val fullText = segments.joinToString(" ")
        val wer = Wer.wordErrorRate(JFK_REFERENCE, fullText)
        val firstPartial = StreamingSimulator.firstPartial(events)
        assertNotNull("No partial text was produced", firstPartial)

        Log.i(
            TAG,
            String.format(
                Locale.US,
                "streaming: partials=%d segments=%s firstPartialAudioMs=%d firstPartialWallMs=%d wer=%.3f",
                distinctNonEmptyPartials.size,
                segments,
                firstPartial!!.audioMs,
                firstPartial.wallMs,
                wer,
            ),
        )

        assertTrue("Expected many distinct partials, got ${distinctNonEmptyPartials.size}", distinctNonEmptyPartials.size >= 5)
        assertTrue("Expected growing partial text", distinctNonEmptyPartials.last().length > distinctNonEmptyPartials.first().length)
        assertTrue("No finalized segment text", segments.isNotEmpty())
        assertTrue("Streaming WER too high: $wer (text=\"$fullText\")", wer <= 0.25f)
    }

    @Test
    fun zipformerStreaming_firstPartialArrivesQuicklyInRealTime() {
        val engine = StreamingSpeechEngine(context, ModelCatalog.zipformerEnStreaming, modelManager).also {
            streamingEngine = it
        }
        val session = engine.startSession()
        // Warm up the native recognizer so model loading is not counted as streaming latency.
        session.accept(FloatArray(1_600), 16_000)
        session.close()

        val liveSession = engine.startSession()
        val events = try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = true).run(liveSession, jfkSamples)
        } finally {
            liveSession.close()
        }
        val firstPartial = StreamingSimulator.firstPartial(events)
        assertNotNull("No partial text was produced", firstPartial)
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "streaming realtime: firstPartialAudioMs=%d firstPartialWallMs=%d totalWallMs=%d",
                firstPartial!!.audioMs,
                firstPartial.wallMs,
                events.last().wallMs,
            ),
        )
        assertTrue(
            "First partial took too long: wall=${firstPartial.wallMs} ms, audio=${firstPartial.audioMs} ms",
            firstPartial.wallMs <= 1_500,
        )
    }

    @Test
    fun sileroVad_segmentsJfkSpeechAndIgnoresSilence() {
        val segmenter = VadSegmenter(context, ModelCatalog.sileroVad, modelManager).also { vad = it }
        val chunk = 1_600
        val segments = ArrayList<VadSegmenter.Segment>()
        var speechSeen = false
        var offset = 0
        while (offset < jfkSamples.size) {
            val end = minOf(offset + chunk, jfkSamples.size)
            segments += segmenter.accept(jfkSamples.copyOfRange(offset, end), 16_000)
            speechSeen = speechSeen || segmenter.isSpeechDetected
            offset = end
        }
        segments += segmenter.flush()
        val totalMs = segments.sumOf { it.durationMs }
        Log.i(TAG, "vad: segments=${segments.size} totalMs=$totalMs speechSeen=$speechSeen")
        assertTrue("VAD never detected speech", speechSeen)
        assertTrue("VAD produced no segment", segments.isNotEmpty())
        assertTrue("VAD speech duration too short: $totalMs ms", totalMs in 8_000..11_500)

        // Pure silence must never produce speech segments.
        val silentVad = VadSegmenter(context, ModelCatalog.sileroVad, modelManager).also { vad = it }
        val silence = FloatArray(16_000 * 3)
        val silenceSegments = ArrayList<VadSegmenter.Segment>()
        for (start in silence.indices step chunk) {
            val end = minOf(start + chunk, silence.size)
            silenceSegments += silentVad.accept(silence.copyOfRange(start, end), 16_000)
        }
        silenceSegments += silentVad.flush()
        assertTrue("Silence should not produce segments", silenceSegments.isEmpty())
        assertFalse(silentVad.isSpeechDetected)
    }

    private fun ensureInstalled(spec: ModelSpec) {
        if (modelManager.isInstalled(spec)) return
        Log.i(TAG, "Downloading ${spec.id} (${spec.totalBytes / (1024 * 1024)} MB)")
        val result = runBlocking { modelManager.download(spec) }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(spec.totalBytes, modelManager.installedBytes(spec))
    }

    companion object {
        private const val TAG = "VoiceInputLabTest"
        private const val JFK_ASSET = "jfk.wav"
        private const val JFK_REFERENCE =
            "And so my fellow Americans ask not what your country can do for you ask what you can do for your country."
    }
}
