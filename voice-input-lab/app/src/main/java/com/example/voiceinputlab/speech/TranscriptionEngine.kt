package com.example.voiceinputlab.speech

import java.io.Closeable

/** Result of transcribing one piece of audio. */
data class TranscriptionResult(
    val text: String,
    val engineId: String,
    val audioDurationMs: Long,
    val elapsedMs: Long,
) {
    /** Processing time divided by audio duration. Values below 1.0 are faster than real time. */
    val realTimeFactor: Float
        get() = if (audioDurationMs > 0) elapsedMs.toFloat() / audioDurationMs else 0f
}

/**
 * Common contract for every transcription backend (on-device models now, remote providers later).
 * Implementations must be safe to call from a background dispatcher.
 */
interface TranscriptionEngine : Closeable {
    val id: String

    suspend fun transcribe(samples: FloatArray, sampleRate: Int = 16000): TranscriptionResult

    override fun close() {}
}
