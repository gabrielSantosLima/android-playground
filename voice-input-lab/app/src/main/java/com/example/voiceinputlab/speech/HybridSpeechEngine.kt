package com.example.voiceinputlab.speech

import android.content.Context
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import java.io.Closeable

/** A segment finalized by the offline model (higher accuracy, punctuation and casing). */
data class HybridSegment(
    val text: String,
    val engineId: String,
    val audioDurationMs: Long,
    /** Time spent running the offline model for this segment. */
    val finalizeLatencyMs: Long,
)

/**
 * State produced by [HybridSession] for one chunk (or for the final flush).
 *
 * - [partialText] is the streaming (Zipformer) text for the segment currently being spoken.
 *   When [isEndpoint] is true it is the last partial of the segment that just closed.
 * - [finalizedSegments] is non-empty when the offline model (Parakeet/Moonshine/Whisper)
 *   replaced the partial with a higher-accuracy transcript.
 */
data class HybridUpdate(
    val partialText: String,
    val finalizedSegments: List<HybridSegment>,
    val isEndpoint: Boolean,
)

/**
 * Two-pass ("hybrid") transcription: a streaming Zipformer model provides live partials and
 * detects segment endpoints; whenever a segment closes (endpoint or [HybridSession.finish]),
 * the buffered audio of that segment is transcribed by the offline model.
 *
 * Errors from the offline model (for example a missing model file) are propagated to the
 * caller as exceptions; there is no automatic fallback.
 */
class HybridSpeechEngine(
    private val streaming: StreamingRecognizer,
    private val offline: TranscriptionEngine,
) : Closeable {

    constructor(
        context: Context,
        streamingSpec: ModelSpec,
        offlineSpec: ModelSpec,
        modelManager: ModelManager,
        offlineNumThreads: Int = OfflineSpeechEngine.defaultThreadCount(),
    ) : this(
        streaming = StreamingSpeechEngine(context, streamingSpec, modelManager),
        offline = OfflineSpeechEngine(context, offlineSpec, modelManager, offlineNumThreads),
    )

    /** Model id used to produce final segment transcripts. */
    val offlineModelId: String
        get() = offline.id

    /** Model id used for live partials. */
    val streamingModelId: String
        get() = streaming.id

    fun startSession(): HybridSession = HybridSession(streaming.startSession(), offline)

    override fun close() {
        streaming.close()
        offline.close()
    }
}

/**
 * One live hybrid transcription session. Feed 16 kHz mono audio with [accept] and call
 * [finish] when the input ends. Calls must not overlap (single producer).
 */
class HybridSession internal constructor(
    private val streamingSession: StreamingSession,
    private val offline: TranscriptionEngine,
) : Closeable {
    private val lock = Any()
    private val pending = ArrayList<FloatArray>()
    private var closed = false
    private var finished = false

    suspend fun accept(samples: FloatArray, sampleRate: Int = StreamingSpeechEngine.SAMPLE_RATE): HybridUpdate {
        require(sampleRate == StreamingSpeechEngine.SAMPLE_RATE) {
            "HybridSession expects 16 kHz audio, got $sampleRate Hz"
        }
        synchronized(lock) {
            check(!closed) { "Hybrid session is closed" }
            check(!finished) { "Hybrid session is already finished" }
            if (samples.isNotEmpty()) pending.add(samples.copyOf())
        }
        val update = streamingSession.accept(samples, sampleRate)
        return process(update)
    }

    suspend fun finish(): HybridUpdate {
        synchronized(lock) {
            check(!closed) { "Hybrid session is closed" }
            if (finished) return HybridUpdate("", emptyList(), isEndpoint = true)
            finished = true
        }
        val update = streamingSession.finish()
        return process(update)
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            pending.clear()
        }
        streamingSession.close()
    }

    private suspend fun process(update: StreamingUpdate): HybridUpdate {
        if (!update.isEndpoint) {
            return HybridUpdate(partialText = update.text, finalizedSegments = emptyList(), isEndpoint = false)
        }

        val segmentSamples = drainPending()
        if (update.text.isBlank() || segmentSamples.isEmpty()) {
            // Nothing recognized in this segment (silence or noise): no offline pass needed.
            return HybridUpdate(partialText = update.text, finalizedSegments = emptyList(), isEndpoint = true)
        }

        // May throw (e.g. offline model missing). Pending audio was already drained so the next
        // segment starts clean even if the caller decides to keep the session running.
        val result = offline.transcribe(segmentSamples, StreamingSpeechEngine.SAMPLE_RATE)
        val finalized = if (result.text.isBlank()) {
            emptyList()
        } else {
            listOf(
                HybridSegment(
                    text = result.text,
                    engineId = result.engineId,
                    audioDurationMs = result.audioDurationMs,
                    finalizeLatencyMs = result.elapsedMs,
                ),
            )
        }
        return HybridUpdate(partialText = update.text, finalizedSegments = finalized, isEndpoint = true)
    }

    private fun drainPending(): FloatArray {
        synchronized(lock) {
            if (pending.isEmpty()) return FloatArray(0)
            val total = pending.sumOf { it.size }
            val out = FloatArray(total)
            var offset = 0
            for (part in pending) {
                part.copyInto(out, offset)
                offset += part.size
            }
            pending.clear()
            return out
        }
    }
}
