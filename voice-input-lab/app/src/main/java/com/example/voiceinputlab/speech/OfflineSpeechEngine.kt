package com.example.voiceinputlab.speech

import android.content.Context
import com.example.voiceinputlab.core.models.ModelKind
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * On-device, non-streaming transcription backed by sherpa-onnx.
 *
 * Supports the offline model kinds in [ModelKind]: Parakeet TDT (NeMo transducer),
 * Moonshine and Whisper. The native recognizer is created lazily on first use and
 * kept loaded until [close] is called.
 */
class OfflineSpeechEngine(
    @Suppress("unused") private val context: Context,
    private val spec: ModelSpec,
    private val modelManager: ModelManager,
    private val numThreads: Int = defaultThreadCount(),
) : TranscriptionEngine {

    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null

    override val id: String
        get() = spec.id

    override suspend fun transcribe(samples: FloatArray, sampleRate: Int): TranscriptionResult =
        withContext(Dispatchers.Default) {
            require(sampleRate == SAMPLE_RATE) { "OfflineSpeechEngine expects 16 kHz audio, got $sampleRate Hz" }
            val audioDurationMs = samples.size * 1000L / sampleRate
            val startNanos = System.nanoTime()
            val text = synchronized(lock) {
                val active = recognizer ?: createRecognizer().also { recognizer = it }
                val stream = active.createStream()
                try {
                    stream.acceptWaveform(samples, sampleRate)
                    active.decode(stream)
                    active.getResult(stream).text.trim()
                } finally {
                    stream.release()
                }
            }
            val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000
            TranscriptionResult(
                text = text,
                engineId = spec.id,
                audioDurationMs = audioDurationMs,
                elapsedMs = elapsedMs,
            )
        }

    override fun close() {
        synchronized(lock) {
            recognizer?.release()
            recognizer = null
        }
    }

    private fun createRecognizer(): OfflineRecognizer {
        check(modelManager.isInstalled(spec)) {
            "Model '${spec.displayName}' is not installed. Download it in Settings first."
        }
        return OfflineRecognizer(config = buildConfig())
    }

    private fun buildConfig(): OfflineRecognizerConfig {
        fun path(name: String): String = modelManager.pathFor(spec, name)

        val tokens = when (spec.kind) {
            ModelKind.OFFLINE_PARAKEET -> "tokens.txt"
            ModelKind.OFFLINE_MOONSHINE -> "tokens.txt"
            ModelKind.OFFLINE_WHISPER -> "base.en-tokens.txt"
            else -> error("Model '${spec.id}' is not an offline speech model")
        }

        val modelConfig = when (spec.kind) {
            ModelKind.OFFLINE_PARAKEET -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = path("encoder.int8.onnx"),
                    decoder = path("decoder.int8.onnx"),
                    joiner = path("joiner.int8.onnx"),
                ),
                tokens = path(tokens),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = "nemo_transducer",
            )

            ModelKind.OFFLINE_MOONSHINE -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    preprocessor = path("preprocess.onnx"),
                    encoder = path("encode.int8.onnx"),
                    uncachedDecoder = path("uncached_decode.int8.onnx"),
                    cachedDecoder = path("cached_decode.int8.onnx"),
                ),
                tokens = path(tokens),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = "moonshine",
            )

            ModelKind.OFFLINE_WHISPER -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = path("base.en-encoder.int8.onnx"),
                    decoder = path("base.en-decoder.int8.onnx"),
                    language = "en",
                    task = "transcribe",
                ),
                tokens = path(tokens),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = "whisper",
            )

            else -> error("Model '${spec.id}' is not an offline speech model")
        }

        return OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search",
        )
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FEATURE_DIM = 80

        fun defaultThreadCount(): Int =
            Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}

/** Convenience factory so callers do not need to know the concrete engine class. */
object OfflineEngineFactory {
    fun create(context: Context, modelManager: ModelManager, spec: ModelSpec): TranscriptionEngine =
        OfflineSpeechEngine(context, spec, modelManager)
}
