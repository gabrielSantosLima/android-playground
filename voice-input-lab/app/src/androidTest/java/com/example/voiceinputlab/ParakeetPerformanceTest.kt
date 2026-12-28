package com.example.voiceinputlab

import android.content.Context
import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.benchmark.CorpusClip
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.audio.AudioPreprocessor
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.core.text.Wer
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.OfflineSpeechEngine
import com.example.voiceinputlab.speech.StreamingSimulator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * Performance test for the best-scoring setup only: Zipformer streaming EN + Parakeet TDT
 * 0.6B v2 int8. Opt-in so the regular connected suite stays short:
 *
 *   adb logcat -c
 *   adb shell am instrument -w -e class \
 *     com.example.voiceinputlab.ParakeetPerformanceTest#parakeetLongFormPerformance \
 *     -e runPerf true \
 *     com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
 *   adb logcat -d -s VoiceInputLabPerf:I | grep 'PERF|'
 *
 * Measurements (all logs prefixed PERF|):
 *  - offline whole-clip on the 28 s continuous fixture: cold (model load + inference) and 3 warm runs
 *  - hybrid on the 38 s four-utterance fixture: 1 warm-up + 3 measured sessions (models stay loaded)
 *  - per-segment finalization latency, endpoint-to-final total wall time, RTF, WER, PSS/native heap
 */
@RunWith(AndroidJUnit4::class)
class ParakeetPerformanceTest {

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
    fun parakeetLongFormPerformance() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Opt-in test: pass -e runPerf true to run the Parakeet performance test",
            arguments.getString("runPerf") == "true",
        )
        runBlocking {
            val longClips = CorpusLoader.load(context.assets, CorpusLoader.SUITE_LONG).associateBy { it.name }
            val sessionClip = longClips.getValue("long-session-1")
            val continuousClip = longClips.getValue("long-continuous-1")
            val sessionSamples = decode(sessionClip)
            val continuousSamples = decode(continuousClip)
            val sessionAudioMs = sessionSamples.size * 1000L / SAMPLE_RATE

            val pssStart = pssMb()
            val nativeStart = nativeMb()
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "PERF|meta|device=%s|abi=%s|sdk=%d|cores=%d|sessionAudioMs=%d|continuousAudioMs=%d|pssStartMb=%.1f|nativeStartMb=%.1f",
                    Build.MODEL,
                    Build.SUPPORTED_ABIS.joinToString(","),
                    Build.VERSION.SDK_INT,
                    Runtime.getRuntime().availableProcessors(),
                    sessionAudioMs,
                    continuousSamples.size * 1000L / SAMPLE_RATE,
                    pssStart,
                    nativeStart,
                ),
            )

            // -------- Offline whole-clip: cold (loads the model) + 3 warm runs on the 28 s clip.
            val offline = OfflineSpeechEngine(context, ModelCatalog.parakeetV2Int8, modelManager)
            try {
                val cold = offline.transcribe(continuousSamples, SAMPLE_RATE)
                val warm = (1..3).map { offline.transcribe(continuousSamples, SAMPLE_RATE) }
                val warmSorted = warm.map { it.elapsedMs }.sorted()
                val medianMs = warmSorted[warmSorted.size / 2]
                val warmRtf = medianMs.toFloat() / cold.audioDurationMs
                val text = warm.last().text
                val wer = Wer.wordErrorRate(continuousClip.reference, text)
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "PERF|offline|clip=long-continuous-1|audioMs=%d|coldMs=%d|coldRtf=%.3f|warmMs=%s|warmMedianMs=%d|warmMedianRtf=%.3f|wer=%.4f|pssMb=%.1f|nativeMb=%.1f|text=%s",
                        cold.audioDurationMs,
                        cold.elapsedMs,
                        cold.realTimeFactor,
                        warm.map { it.elapsedMs },
                        medianMs,
                        warmRtf,
                        wer,
                        pssMb(),
                        nativeMb(),
                        text,
                    ),
                )
                assertTrue("Offline transcript is blank", text.isNotBlank())
                assertTrue("Warm offline RTF too high: $warmRtf", warmRtf <= 1.0f)
                assertTrue("Offline WER too high on continuous speech: $wer", wer <= 0.10f)
            } finally {
                offline.close()
            }

            // -------- Hybrid: 1 warm-up session + 3 measured sessions on the 38 s session clip.
            val hybrid = HybridSpeechEngine(
                context,
                ModelCatalog.zipformerEnStreaming,
                ModelCatalog.parakeetV2Int8,
                modelManager,
            )
            try {
                val warmupEvents = runSession(hybrid, sessionSamples)
                val warmupSegments = StreamingSimulator.hybridSegments(warmupEvents)
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "PERF|hybrid-warmup|clip=long-session-1|wallMs=%d|segments=%d|segAudioMs=%s|segFinalizeMs=%s",
                        warmupEvents.last().wallMs,
                        warmupSegments.size,
                        warmupSegments.map { it.audioDurationMs },
                        warmupSegments.map { it.finalizeLatencyMs },
                    ),
                )

                val runs = (1..3).map { runSession(hybrid, sessionSamples) }
                val walls = runs.map { it.last().wallMs }.sorted()
                val allSegments = runs.flatMap { StreamingSimulator.hybridSegments(it) }
                val finalizes = allSegments.map { it.finalizeLatencyMs }.sorted()
                val medianFinalize = finalizes[finalizes.size / 2]
                val segmentAudioPerRun = sessionAudioMs / allSegments.size.coerceAtLeast(1) * runs.size

                for ((index, events) in runs.withIndex()) {
                    val segments = StreamingSimulator.hybridSegments(events)
                    val text = segments.joinToString(" ") { it.text }
                    val wer = Wer.wordErrorRate(sessionClip.reference, text)
                    val firstPartial = StreamingSimulator.firstHybridPartial(events)
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "PERF|hybrid|run=%d|clip=long-session-1|audioMs=%d|wallMs=%d|rtf=%.3f|segments=%d|segAudioMs=%s|segFinalizeMs=%s|firstPartialAudioMs=%s|wer=%.4f|pssMb=%.1f|nativeMb=%.1f",
                            index + 1,
                            sessionAudioMs,
                            events.last().wallMs,
                            events.last().wallMs.toFloat() / sessionAudioMs,
                            segments.size,
                            segments.map { it.audioDurationMs },
                            segments.map { it.finalizeLatencyMs },
                            firstPartial?.audioMs?.toString() ?: "-",
                            wer,
                            pssMb(),
                            nativeMb(),
                        ),
                    )
                    assertTrue("Hybrid WER too high on run ${index + 1}: $wer", wer <= 0.08f)
                }

                val wallMedian = walls[walls.size / 2]
                val rtfMedian = wallMedian.toFloat() / sessionAudioMs
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "PERF|hybrid-summary|clip=long-session-1|audioMs=%d|wallMs=%s|wallMedianMs=%d|wallMinMs=%d|wallMaxMs=%d|rtfMedian=%.3f|segmentsPerRun=%d|segFinalizeMedianMs=%d|segFinalizeMinMs=%d|segFinalizeMaxMs=%d|finalizeRtfMedian=%.3f|pssEndMb=%.1f|nativeEndMb=%.1f",
                        sessionAudioMs,
                        walls,
                        wallMedian,
                        walls.first(),
                        walls.last(),
                        rtfMedian,
                        allSegments.size / runs.size,
                        medianFinalize,
                        finalizes.first(),
                        finalizes.last(),
                        medianFinalize.toFloat() / segmentAudioPerRun.coerceAtLeast(1),
                        pssMb(),
                        nativeMb(),
                    ),
                )
                assertTrue("Hybrid wall time should be repeatable (segments per run)", runs.all { StreamingSimulator.hybridSegments(it).size == warmupSegments.size })
                assertTrue("Hybrid median RTF too high: $rtfMedian", rtfMedian <= 1.2f)
            } finally {
                hybrid.close()
            }
            Log.i(TAG, String.format(Locale.US, "PERF|memory|pssStartMb=%.1f|pssEndMb=%.1f|nativeStartMb=%.1f|nativeEndMb=%.1f", pssStart, pssMb(), nativeStart, nativeMb()))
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

    private fun pssMb(): Double = Debug.getPss() / 1024.0

    private fun nativeMb(): Double = Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)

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
