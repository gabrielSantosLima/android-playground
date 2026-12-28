package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.voiceinputlab.benchmark.CorpusClip
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.audio.AudioPreprocessor
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.core.text.Wer
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.StreamingSimulator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * Long-form segment tests using only the best-scoring setup: Zipformer streaming EN for
 * partials + NVIDIA Parakeet TDT 0.6B v2 int8 for final text.
 *
 * Fixtures come from the "long" suite in testdata/manifest.json (derived from core clips by
 * scripts/build_testdata.py):
 *  - long-session-1: 4 utterances separated by 1.8 s silence (38 s) -> expect 4+ segments
 *  - long-session-2: 6 utterances separated by 1.6 s silence (42 s) -> expect 6+ segments
 *  - long-continuous-1: ~28 s of continuous speech without pauses > 1.4 s -> the 20 s max
 *    segment rule must force an endpoint and split it into 2+ segments
 */
@RunWith(AndroidJUnit4::class)
class LongFormTranscriptionTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
        ensureInstalled(ModelCatalog.zipformerEnStreaming)
        ensureInstalled(ModelCatalog.parakeetV2Int8)
    }

    @Test
    fun multiUtteranceSessions_areSplitIntoExpectedSegmentsWithParakeet() {
        runBlocking {
            val clips = CorpusLoader.load(context.assets, CorpusLoader.SUITE_LONG).associateBy { it.name }
            val expectations = listOf("long-session-1" to 4, "long-session-2" to 6)
            val engine = HybridSpeechEngine(
                context,
                ModelCatalog.zipformerEnStreaming,
                ModelCatalog.parakeetV2Int8,
                modelManager,
            )
            try {
                for ((name, expectedSegments) in expectations) {
                    val clip = clips.getValue(name)
                    val samples = decode(clip)
                    val events = runSession(engine, samples)
                    val segments = StreamingSimulator.hybridSegments(events)
                    val fullText = segments.joinToString(" ") { it.text }
                    val wer = Wer.wordErrorRate(clip.reference, fullText)
                    val firstPartial = StreamingSimulator.firstHybridPartial(events)
                    val audioMs = samples.size * 1000L / SAMPLE_RATE

                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "PERF|long-session|clip=%s|audioMs=%d|segments=%d|expectedSegments=%d|firstPartialAudioMs=%s|totalWallMs=%d|rtf=%.3f|wer=%.4f|segAudioMs=%s|segFinalizeMs=%s|text=%s",
                            name,
                            audioMs,
                            segments.size,
                            expectedSegments,
                            firstPartial?.audioMs?.toString() ?: "-",
                            events.last().wallMs,
                            events.last().wallMs.toFloat() / audioMs,
                            wer,
                            segments.map { it.audioDurationMs },
                            segments.map { it.finalizeLatencyMs },
                            fullText,
                        ),
                    )

                    assertNotNull("$name: no streaming partial before the first endpoint", firstPartial)
                    assertTrue(
                        "$name: expected at least $expectedSegments finalized segments, got ${segments.size}: ${segments.map { it.text }}",
                        segments.size >= expectedSegments,
                    )
                    assertTrue(
                        "$name: every segment must come from Parakeet",
                        segments.all { it.engineId == ModelCatalog.parakeetV2Int8.id },
                    )
                    assertTrue("$name: empty segment text", segments.none { it.text.isBlank() })
                    assertTrue("$name: WER too high: $wer ($fullText)", wer <= 0.08f)
                    // Partial text must be visible before the first endpoint arrives.
                    assertTrue(
                        "$name: partial text was not shown before the first finalization",
                        events.takeWhile { !it.isEndpoint }.any { it.partialText.isNotBlank() },
                    )
                }
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun continuousSpeech_triggersMaxLengthEndpointAtTwentySeconds() {
        runBlocking {
            val clip = CorpusLoader.load(context.assets, CorpusLoader.SUITE_LONG).first { it.name == "long-continuous-1" }
            val samples = decode(clip)
            val audioMs = samples.size * 1000L / SAMPLE_RATE
            val engine = HybridSpeechEngine(
                context,
                ModelCatalog.zipformerEnStreaming,
                ModelCatalog.parakeetV2Int8,
                modelManager,
            )
            try {
                val events = runSession(engine, samples)
                val segments = StreamingSimulator.hybridSegments(events)
                val fullText = segments.joinToString(" ") { it.text }
                val wer = Wer.wordErrorRate(clip.reference, fullText)
                val firstPartial = StreamingSimulator.firstHybridPartial(events)
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "PERF|long-continuous|clip=%s|audioMs=%d|segments=%d|segAudioMs=%s|segFinalizeMs=%s|firstPartialAudioMs=%s|totalWallMs=%d|rtf=%.3f|wer=%.4f|text=%s",
                        clip.name,
                        audioMs,
                        segments.size,
                        segments.map { it.audioDurationMs },
                        segments.map { it.finalizeLatencyMs },
                        firstPartial?.audioMs?.toString() ?: "-",
                        events.last().wallMs,
                        events.last().wallMs.toFloat() / audioMs,
                        wer,
                        fullText,
                    ),
                )

                assertTrue(
                    "Continuous speech should be forced into at least 2 segments by the 20 s rule, got ${segments.size}",
                    segments.size >= 2,
                )
                val firstSegmentMs = segments.first().audioDurationMs
                assertTrue(
                    "First segment should be capped near 20 s, was $firstSegmentMs ms (segments=${segments.map { it.audioDurationMs }})",
                    firstSegmentMs in 19_000..21_500,
                )
                assertTrue("Every segment must come from Parakeet", segments.all { it.engineId == ModelCatalog.parakeetV2Int8.id })
                assertTrue("Continuous speech WER too high: $wer ($fullText)", wer <= 0.10f)
            } finally {
                engine.close()
            }
        }
    }

    private suspend fun runSession(engine: HybridSpeechEngine, samples: FloatArray): List<StreamingSimulator.HybridEvent> {
        val session = engine.startSession()
        return try {
            StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, samples)
        } finally {
            session.close()
        }
    }

    private fun decode(clip: CorpusClip): FloatArray =
        context.assets.open(clip.assetPath).use { input ->
            AudioPreprocessor.normalizePeak(WavCodec.decodeWav(input.readBytes(), targetSampleRate = SAMPLE_RATE).samples)
        }

    private fun ensureInstalled(spec: ModelSpec) {
        if (modelManager.isInstalled(spec)) return
        Log.i(TAG, "Downloading ${spec.id} (${spec.totalBytes / (1024 * 1024)} MB)")
        val result = runBlocking { modelManager.download(spec) }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
    }

    companion object {
        private const val TAG = "VoiceInputLabPerf"
        private const val SAMPLE_RATE = 16_000
    }
}
