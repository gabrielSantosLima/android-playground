package com.example.voiceinputlab.benchmark

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import com.example.voiceinputlab.core.audio.AudioPreprocessor
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.core.text.Wer
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.OfflineSpeechEngine
import com.example.voiceinputlab.speech.StreamingSimulator
import com.example.voiceinputlab.speech.StreamingSpeechEngine
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** One WAV fixture with its reference transcript, described in testdata/manifest.json. */
data class CorpusClip(
    val name: String,
    val assetPath: String,
    val reference: String,
    val durationSeconds: Float?,
    /** "core" for real single utterances, "long" for derived multi-utterance/continuous fixtures. */
    val suite: String = CorpusLoader.SUITE_CORE,
)

enum class BenchmarkMode(val label: String) {
    OFFLINE("Offline"),
    STREAMING("Streaming"),
    HYBRID("Hybrid"),
}

data class BenchmarkResult(
    val clipName: String,
    val mode: BenchmarkMode,
    val engineId: String,
    val engineLabel: String,
    val text: String,
    val wer: Float,
    val audioDurationMs: Long,
    /** Wall-clock time of the run: offline inference, streaming feed, or hybrid pipeline. */
    val totalLatencyMs: Long,
    val rtf: Float,
    /** Audio position (ms) where the first non-empty partial appeared (streaming/hybrid). */
    val firstPartialMs: Long?,
    /** Worst per-segment offline finalization latency (hybrid). */
    val finalizeLatencyMs: Long?,
    val segments: Int,
    val error: String? = null,
)

/** Reads [CorpusClip]s from `manifest.json` packaged into the debug/benchmark assets. */
object CorpusLoader {
    const val SUITE_CORE = "core"
    const val SUITE_LONG = "long"

    private const val TAG = "VoiceInputLabBench"
    private const val MANIFEST = "manifest.json"

    /** Loads the clips of [suite] ("core" by default, or "long") from the packaged manifest. */
    fun load(assets: AssetManager, suite: String = SUITE_CORE): List<CorpusClip> {
        val manifest = try {
            assets.open(MANIFEST).use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Exception) {
            Log.w(TAG, "No $MANIFEST in assets; run scripts/fetch-testdata.sh before building")
            return emptyList()
        }
        return try {
            val files = JSONObject(manifest).optJSONArray("files") ?: return emptyList()
            buildList {
                for (i in 0 until files.length()) {
                    val json = files.optJSONObject(i) ?: continue
                    val name = json.optString("name")
                    val reference = json.optString("reference")
                    val asset = json.optString("asset").ifBlank { name }
                    val clipSuite = json.optString("suite").ifBlank { SUITE_CORE }
                    if (name.isNotBlank() && reference.isNotBlank() && clipSuite == suite) {
                        add(
                            CorpusClip(
                                name = name,
                                assetPath = asset,
                                reference = reference,
                                durationSeconds = if (json.has("durationSeconds")) json.optDouble("durationSeconds").toFloat() else null,
                                suite = clipSuite,
                            ),
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Invalid $MANIFEST: ${t.message}")
            emptyList()
        }
    }
}

/**
 * Runs the corpus through offline, streaming and hybrid pipelines and reports WER and latency
 * metrics. Audio is fed in 100 ms chunks as fast as possible (no real-time pacing), so
 * latency figures are compute-only and reproducible on the emulator.
 */
class BenchmarkRunner(
    private val context: Context,
    private val modelManager: ModelManager,
    private val streamingSpec: ModelSpec = ModelCatalog.zipformerEnStreaming,
) {
    private val tag = "VoiceInputLabBench"

    /**
     * Runs [clip] with [offlineSpec] plus the streaming model. Results are emitted one by one
     * in the order Streaming, Offline, Hybrid. A failing mode yields a result with [BenchmarkResult.error].
     */
    suspend fun runClip(
        clip: CorpusClip,
        offlineSpec: ModelSpec,
        onResult: (BenchmarkResult) -> Unit,
    ) {
        val decoded = context.assets.open(clip.assetPath).use {
            WavCodec.decodeWav(it.readBytes(), targetSampleRate = StreamingSpeechEngine.SAMPLE_RATE)
        }
        // Quiet fixtures (e.g. FLEURS en_us float WAVs at ~-46 dBFS) must be gain-normalized,
        // otherwise the streaming model emits no tokens at all.
        val samples = AudioPreprocessor.normalizePeak(decoded.samples)
        val audioMs = samples.size * 1000L / decoded.sampleRate

        measureMode(BenchmarkMode.STREAMING, clip, streamingSpec, audioMs, onResult) {
            runStreaming(clip, samples, audioMs)
        }
        measureMode(BenchmarkMode.OFFLINE, clip, offlineSpec, audioMs, onResult) {
            runOffline(clip, samples, audioMs, offlineSpec)
        }
        measureMode(BenchmarkMode.HYBRID, clip, offlineSpec, audioMs, onResult) {
            runHybrid(clip, samples, audioMs, offlineSpec)
        }
    }

    private suspend fun measureMode(
        mode: BenchmarkMode,
        clip: CorpusClip,
        engine: ModelSpec,
        audioMs: Long,
        onResult: (BenchmarkResult) -> Unit,
        block: suspend () -> BenchmarkResult,
    ) {
        val result = try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(tag, "${mode.label} failed for ${clip.name} with ${engine.id}: ${t.message}")
            BenchmarkResult(
                clipName = clip.name,
                mode = mode,
                engineId = engine.id,
                engineLabel = if (mode == BenchmarkMode.HYBRID) {
                    "${streamingSpec.displayName} + ${engine.displayName}"
                } else {
                    engine.displayName
                },
                text = "",
                wer = Float.NaN,
                audioDurationMs = audioMs,
                totalLatencyMs = 0,
                rtf = 0f,
                firstPartialMs = null,
                finalizeLatencyMs = null,
                segments = 0,
                error = t.message ?: t.javaClass.simpleName,
            )
        }
        Log.i(
            tag,
            "${clip.name} ${mode.label} ${engine.id}: elapsed=${result.totalLatencyMs}ms " +
                "rtf=${"%.3f".format(result.rtf)} wer=${"%.3f".format(result.wer)} " +
                "firstPartial=${result.firstPartialMs} finalize=${result.finalizeLatencyMs} " +
                "segments=${result.segments} error=${result.error}",
        )
        onResult(result)
    }

    private suspend fun runOffline(
        clip: CorpusClip,
        samples: FloatArray,
        audioMs: Long,
        spec: ModelSpec,
    ): BenchmarkResult {
        val result = OfflineSpeechEngine(context, spec, modelManager).use {
            it.transcribe(samples, StreamingSpeechEngine.SAMPLE_RATE)
        }
        return BenchmarkResult(
            clipName = clip.name,
            mode = BenchmarkMode.OFFLINE,
            engineId = spec.id,
            engineLabel = spec.displayName,
            text = result.text,
            wer = Wer.wordErrorRate(clip.reference, result.text),
            audioDurationMs = audioMs,
            totalLatencyMs = result.elapsedMs,
            rtf = result.realTimeFactor,
            firstPartialMs = null,
            finalizeLatencyMs = null,
            segments = 1,
        )
    }

    private suspend fun runStreaming(clip: CorpusClip, samples: FloatArray, audioMs: Long): BenchmarkResult {
        val engine = StreamingSpeechEngine(context, streamingSpec, modelManager)
        try {
            val session = engine.startSession()
            val events = try {
                StreamingSimulator(chunkMillis = 100, paceRealtime = false).run(session, samples)
            } finally {
                session.close()
            }
            val segments = StreamingSimulator.finalizedSegments(events)
            val text = segments.joinToString(" ")
            val firstPartial = StreamingSimulator.firstPartial(events)
            val elapsed = events.last().wallMs
            return BenchmarkResult(
                clipName = clip.name,
                mode = BenchmarkMode.STREAMING,
                engineId = streamingSpec.id,
                engineLabel = streamingSpec.displayName,
                text = text,
                wer = Wer.wordErrorRate(clip.reference, text),
                audioDurationMs = audioMs,
                totalLatencyMs = elapsed,
                rtf = if (audioMs > 0) elapsed.toFloat() / audioMs else 0f,
                firstPartialMs = firstPartial?.audioMs,
                finalizeLatencyMs = null,
                segments = segments.size,
            )
        } finally {
            engine.close()
        }
    }

    private suspend fun runHybrid(
        clip: CorpusClip,
        samples: FloatArray,
        audioMs: Long,
        offlineSpec: ModelSpec,
    ): BenchmarkResult {
        val engine = HybridSpeechEngine(context, streamingSpec, offlineSpec, modelManager)
        try {
            val session = engine.startSession()
            val events = try {
                StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, samples)
            } finally {
                session.close()
            }
            val segments = StreamingSimulator.hybridSegments(events)
            val text = segments.joinToString(" ") { it.text }
            val firstPartial = StreamingSimulator.firstHybridPartial(events)
            val elapsed = events.last().wallMs
            return BenchmarkResult(
                clipName = clip.name,
                mode = BenchmarkMode.HYBRID,
                engineId = "${streamingSpec.id}+${offlineSpec.id}",
                engineLabel = "${streamingSpec.displayName} + ${offlineSpec.displayName}",
                text = text,
                wer = Wer.wordErrorRate(clip.reference, text),
                audioDurationMs = audioMs,
                totalLatencyMs = elapsed,
                rtf = if (audioMs > 0) elapsed.toFloat() / audioMs else 0f,
                firstPartialMs = firstPartial?.audioMs,
                finalizeLatencyMs = segments.maxOfOrNull { it.finalizeLatencyMs },
                segments = segments.size,
            )
        } finally {
            engine.close()
        }
    }
}
