package com.example.voiceinputlab.speech

import android.content.Context
import com.example.voiceinputlab.core.models.ModelKind
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable

/**
 * Wraps the Silero VAD from sherpa-onnx. Audio is pushed with [accept]; completed speech
 * segments are returned as soon as enough trailing silence (or the max segment length) is
 * observed. Call [flush] when the input ends to collect the trailing segment.
 */
class VadSegmenter(
    @Suppress("unused") private val context: Context,
    private val spec: ModelSpec,
    private val modelManager: ModelManager,
    private val threshold: Float = 0.5f,
    private val minSilenceSeconds: Float = 0.5f,
    private val minSpeechSeconds: Float = 0.25f,
    private val maxSpeechSeconds: Float = 20f,
) : Closeable {
    data class Segment(
        /** Offset of the first sample, relative to everything accepted by this segmenter. */
        val startSample: Long,
        val samples: FloatArray,
    ) {
        val durationMs: Long
            get() = samples.size * 1000L / StreamingSpeechEngine.SAMPLE_RATE
    }

    private val lock = Any()
    private var vad: Vad? = null

    @Volatile
    var isSpeechDetected: Boolean = false
        private set

    /** Accepts 16 kHz mono audio and returns any segment completed by this call. */
    fun accept(samples: FloatArray, sampleRate: Int = StreamingSpeechEngine.SAMPLE_RATE): List<Segment> {
        require(sampleRate == StreamingSpeechEngine.SAMPLE_RATE) {
            "VadSegmenter expects 16 kHz audio, got $sampleRate Hz"
        }
        synchronized(lock) {
            val active = vad ?: createVad().also { vad = it }
            if (samples.isNotEmpty()) active.acceptWaveform(samples)
            isSpeechDetected = active.isSpeechDetected()
            return drain(active)
        }
    }

    /** Flushes internal buffers and returns the trailing speech segment, if any. */
    fun flush(): List<Segment> {
        synchronized(lock) {
            val active = vad ?: return emptyList()
            active.flush()
            isSpeechDetected = active.isSpeechDetected()
            return drain(active)
        }
    }

    fun reset() {
        synchronized(lock) {
            vad?.reset()
            isSpeechDetected = false
        }
    }

    override fun close() {
        synchronized(lock) {
            vad?.release()
            vad = null
            isSpeechDetected = false
        }
    }

    private fun drain(active: Vad): List<Segment> {
        val segments = ArrayList<Segment>()
        while (!active.empty()) {
            val segment = active.front()
            active.pop()
            if (segment.samples.isNotEmpty()) {
                segments.add(Segment(startSample = segment.start, samples = segment.samples))
            }
        }
        return segments
    }

    private fun createVad(): Vad {
        require(spec.kind == ModelKind.VAD_SILERO) { "Model '${spec.id}' is not a Silero VAD model" }
        check(modelManager.isInstalled(spec)) {
            "Model '${spec.displayName}' is not installed. Download it in Settings first."
        }
        val config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelManager.pathFor(spec, "silero_vad.onnx"),
                threshold = threshold,
                minSilenceDuration = minSilenceSeconds,
                minSpeechDuration = minSpeechSeconds,
                windowSize = WINDOW_SIZE,
                maxSpeechDuration = maxSpeechSeconds,
            ),
            sampleRate = StreamingSpeechEngine.SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
        return Vad(config = config)
    }

    companion object {
        private const val WINDOW_SIZE = 512
    }
}
