package com.example.voiceinputlab.speech

import android.content.Context
import com.example.voiceinputlab.core.models.ModelKind
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable

/** Result of feeding audio into a [StreamingSession]. */
data class StreamingUpdate(
    /** Text recognized for the current segment (empty at the very beginning of a segment). */
    val text: String,
    /** True when an endpoint was detected; the session is reset for the next segment. */
    val isEndpoint: Boolean,
)

/** A live, incremental recognition stream. Not thread-safe: feed it from a single thread. */
interface StreamingSession : Closeable {
    fun accept(samples: FloatArray, sampleRate: Int = 16000): StreamingUpdate

    /** Flushes the remaining audio and returns the final text of the trailing segment. */
    fun finish(): StreamingUpdate

    override fun close() {}
}

/** Produces [StreamingSession]s for a streaming model (used for live partials). */
interface StreamingRecognizer : Closeable {
    val id: String

    fun startSession(): StreamingSession

    override fun close() {}
}

/**
 * sherpa-onnx online transducer recognizer (Zipformer streaming) used to show partial
 * transcripts while the user speaks. Endpointing resets the stream so each update belongs
 * to a single utterance segment.
 */
class StreamingSpeechEngine(
    @Suppress("unused") private val context: Context,
    private val spec: ModelSpec,
    private val modelManager: ModelManager,
    private val numThreads: Int = DEFAULT_THREADS,
    private val endpointConfig: EndpointConfig = DEFAULT_ENDPOINT,
) : StreamingRecognizer {

    private val lock = Any()
    private var recognizer: OnlineRecognizer? = null

    override val id: String
        get() = spec.id

    override fun startSession(): StreamingSession {
        require(spec.kind == ModelKind.STREAMING_ZIPFORMER) {
            "Model '${spec.id}' is not a streaming Zipformer model"
        }
        val active = synchronized(lock) { recognizer ?: createRecognizer().also { recognizer = it } }
        return SherpaStreamingSession(active)
    }

    override fun close() {
        synchronized(lock) {
            recognizer?.release()
            recognizer = null
        }
    }

    private fun createRecognizer(): OnlineRecognizer {
        check(modelManager.isInstalled(spec)) {
            "Model '${spec.displayName}' is not installed. Download it in Settings first."
        }
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = OfflineSpeechEngine.FEATURE_DIM),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = modelManager.pathFor(spec, "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
                    decoder = modelManager.pathFor(spec, "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
                    joiner = modelManager.pathFor(spec, "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx"),
                ),
                tokens = modelManager.pathFor(spec, "tokens.txt"),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            ),
            endpointConfig = endpointConfig,
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        )
        return OnlineRecognizer(config = config)
    }

    private inner class SherpaStreamingSession(private val active: OnlineRecognizer) : StreamingSession {
        private val stream: OnlineStream = active.createStream()

        @Volatile
        private var closed = false

        override fun accept(samples: FloatArray, sampleRate: Int): StreamingUpdate {
            require(sampleRate == SAMPLE_RATE) { "StreamingSpeechEngine expects 16 kHz audio, got $sampleRate Hz" }
            check(!closed) { "Streaming session is closed" }
            if (samples.isNotEmpty()) {
                stream.acceptWaveform(samples, sampleRate)
            }
            while (active.isReady(stream)) {
                active.decode(stream)
            }
            val text = active.getResult(stream).text.trim()
            val isEndpoint = active.isEndpoint(stream)
            if (isEndpoint) {
                active.reset(stream)
            }
            return StreamingUpdate(text = text, isEndpoint = isEndpoint)
        }

        override fun finish(): StreamingUpdate {
            check(!closed) { "Streaming session is closed" }
            // Pad with silence so the encoder can flush its right context before the last result.
            stream.acceptWaveform(FloatArray(FLUSH_SILENCE_SAMPLES), SAMPLE_RATE)
            while (active.isReady(stream)) {
                active.decode(stream)
            }
            val text = active.getResult(stream).text.trim()
            active.reset(stream)
            return StreamingUpdate(text = text, isEndpoint = true)
        }

        override fun close() {
            if (closed) return
            closed = true
            stream.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val DEFAULT_THREADS = 2
        private const val FLUSH_SILENCE_SAMPLES = 8_000 // 500 ms at 16 kHz

        /**
         * Matches the sherpa-onnx defaults: endpoint after 1.4 s of trailing silence (2.4 s when
         * nothing was recognized), or after 20 s of continuous speech. Shorter thresholds split
         * natural mid-sentence pauses (e.g. the ~1 s pauses in the JFK sample) and hurt the
         * accuracy of the offline pass on each fragment.
         */
        val DEFAULT_ENDPOINT = EndpointConfig(
            rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.4f, minUtteranceLength = 0.0f),
            rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = 1.4f, minUtteranceLength = 0.0f),
            rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = 20.0f),
        )
    }
}
