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
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.OfflineSpeechEngine
import com.example.voiceinputlab.speech.StreamingSimulator
import com.example.voiceinputlab.speech.StreamingSpeechEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class HybridTranscriptionTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager
    private lateinit var jfkSamples: FloatArray
    private val engines = ArrayList<HybridSpeechEngine>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        jfkSamples = testAssets.open(JFK_ASSET).use {
            WavCodec.decodeWav(it.readBytes(), targetSampleRate = 16_000).samples
        }
        ensureInstalled(ModelCatalog.zipformerEnStreaming)
        ensureInstalled(ModelCatalog.moonshineBaseEnInt8)
        ensureInstalled(ModelCatalog.parakeetV2Int8)
    }

    @After
    fun tearDown() {
        engines.forEach { it.close() }
        engines.clear()
    }

    @Test
    fun hybridWithMoonshine_replacesPartialsWithOfflineTextPerSegment() = runBlocking {
        val offlineSpec = ModelCatalog.moonshineBaseEnInt8
        val offlineBaseline = OfflineSpeechEngine(context, offlineSpec, modelManager).use { engine ->
            engine.transcribe(jfkSamples, 16_000)
        }
        val hybrid = newHybrid(offlineSpec)
        val session = hybrid.startSession()
        val events = try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, jfkSamples)
        } finally {
            session.close()
        }

        val segments = StreamingSimulator.hybridSegments(events)
        val fullText = segments.joinToString(" ") { it.text }
        val firstPartial = StreamingSimulator.firstHybridPartial(events)
        val firstPartialBeforeEndpoint = events
            .takeWhile { !it.isEndpoint }
            .any { it.partialText.isNotBlank() }
        val werVsReference = Wer.wordErrorRate(JFK_REFERENCE, fullText)
        val werVsOffline = Wer.wordErrorRate(offlineBaseline.text, fullText)

        Log.i(
            TAG,
            String.format(
                Locale.US,
                "hybrid/moonshine: segments=%d texts=%s durationsMs=%s finalizeMs=%s firstPartialAudioMs=%d werRef=%.3f werOffline=%.3f",
                segments.size,
                segments.map { it.text },
                segments.map { it.audioDurationMs },
                segments.map { it.finalizeLatencyMs },
                firstPartial!!.audioMs,
                werVsReference,
                werVsOffline,
            ),
        )

        assertNotNull("No streaming partial before the first endpoint", firstPartial)
        assertTrue("Partial text was not shown before finalization", firstPartialBeforeEndpoint)
        assertTrue("Expected at least one finalized segment", segments.isNotEmpty())
        assertTrue("Every segment must come from the offline model", segments.all { it.engineId == offlineSpec.id })
        assertTrue("Every segment must carry audio duration", segments.all { it.audioDurationMs > 0 })
        assertTrue("Every segment must report finalize latency", segments.all { it.finalizeLatencyMs >= 0 })
        assertTrue("Hybrid text differs from offline baseline: $werVsOffline ($fullText)", werVsOffline <= 0.05f)
        assertTrue("Hybrid WER too high: $werVsReference ($fullText)", werVsReference <= 0.10f)
    }

    @Test
    fun hybridWithParakeet_reachesReferenceAccuracy() = runBlocking {
        val hybrid = newHybrid(ModelCatalog.parakeetV2Int8)
        val session = hybrid.startSession()
        val events = try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, jfkSamples)
        } finally {
            session.close()
        }

        val segments = StreamingSimulator.hybridSegments(events)
        val fullText = segments.joinToString(" ") { it.text }
        val wer = Wer.wordErrorRate(JFK_REFERENCE, fullText)
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "hybrid/parakeet: segments=%d texts=%s finalizeMs=%s wer=%.3f",
                segments.size,
                segments.map { it.text },
                segments.map { it.finalizeLatencyMs },
                wer,
            ),
        )
        assertTrue("Expected at least one finalized segment", segments.isNotEmpty())
        assertTrue("Every segment must come from Parakeet", segments.all { it.engineId == ModelCatalog.parakeetV2Int8.id })
        assertTrue("Parakeet hybrid WER too high: $wer ($fullText)", wer <= 0.05f)
    }

    @Test
    fun hybrid_finalizesMultipleSegmentsInOneSession() = runBlocking {
        val pause = FloatArray(16_000 * 2) // 2.0 s of silence (> 1.4 s endpoint threshold)
        val twoUtterances = FloatArray(jfkSamples.size * 2 + pause.size)
        jfkSamples.copyInto(twoUtterances, 0)
        pause.copyInto(twoUtterances, jfkSamples.size)
        jfkSamples.copyInto(twoUtterances, jfkSamples.size + pause.size)

        val hybrid = newHybrid(ModelCatalog.moonshineBaseEnInt8)
        val session = hybrid.startSession()
        val events = try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, twoUtterances)
        } finally {
            session.close()
        }

        val segments = StreamingSimulator.hybridSegments(events)
        Log.i(
            TAG,
            "hybrid/multi-segment: segments=${segments.size} texts=${segments.map { it.text }}",
        )
        assertTrue("Expected at least 2 finalized segments, got ${segments.size}", segments.size >= 2)
        for (segment in segments) {
            val normalized = Wer.normalize(segment.text)
            assertTrue("Segment missing expected words: ${segment.text}", normalized.contains("americans"))
            assertTrue("Segment missing expected words: ${segment.text}", normalized.contains("country"))
            assertEquals(ModelCatalog.moonshineBaseEnInt8.id, segment.engineId)
        }
        val endpointEventsWithFinalText = events.count { it.isEndpoint && it.finalizedSegments.isNotEmpty() }
        assertTrue("Expected per-endpoint finalization events, got $endpointEventsWithFinalText", endpointEventsWithFinalText >= 2)
    }

    @Test
    fun hybrid_propagatesMissingOfflineModelError() {
        val missingRoot = File(context.cacheDir, "missing-models-${System.nanoTime()}")
        val missingManager = ModelManager(missingRoot)
        val streaming = StreamingSpeechEngine(context, ModelCatalog.zipformerEnStreaming, modelManager)
        val offline = OfflineSpeechEngine(context, ModelCatalog.moonshineBaseEnInt8, missingManager)
        val hybrid = HybridSpeechEngine(streaming, offline)
        val session = hybrid.startSession()
        var failure: Throwable? = null
        try {
            runBlocking { StreamingSimulator(chunkMillis = 100).runHybrid(session, jfkSamples) }
        } catch (t: Throwable) {
            failure = t
        } finally {
            session.close()
            hybrid.close()
            missingRoot.deleteRecursively()
        }
        assertNotNull("Expected an error when the offline model is missing", failure)
        Log.i(TAG, "hybrid/missing-model error: ${failure!!.javaClass.simpleName}: ${failure.message}")
        assertTrue("Unexpected error type: ${failure.javaClass.name}", failure is IllegalStateException)
        assertTrue(
            "Error message should explain the missing model, was: ${failure.message}",
            failure.message.orEmpty().contains("not installed"),
        )
    }

    private fun newHybrid(offlineSpec: ModelSpec): HybridSpeechEngine =
        HybridSpeechEngine(context, ModelCatalog.zipformerEnStreaming, offlineSpec, modelManager).also {
            engines.add(it)
        }

    private fun ensureInstalled(spec: ModelSpec) {
        if (modelManager.isInstalled(spec)) return
        Log.i(TAG, "Downloading ${spec.id} (${spec.totalBytes / (1024 * 1024)} MB)")
        val result = runBlocking { modelManager.download(spec) }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
    }

    companion object {
        private const val TAG = "VoiceInputLabTest"
        private const val JFK_ASSET = "jfk.wav"
        private const val JFK_REFERENCE =
            "And so my fellow Americans ask not what your country can do for you ask what you can do for your country."
    }
}
