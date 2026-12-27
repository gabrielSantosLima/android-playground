package com.example.voiceinputlab.speech

/**
 * Feeds pre-recorded audio into a [StreamingSession] in fixed-size chunks, either as fast as
 * possible or paced to real time. Used by instrumented tests and the benchmark screen so the
 * live pipeline can be exercised without relying on the emulator microphone.
 */
class StreamingSimulator(
    private val chunkMillis: Int = 100,
    private val paceRealtime: Boolean = false,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    data class StreamingEvent(
        val chunkIndex: Int,
        /** End position of this chunk in the audio, in milliseconds. */
        val audioMs: Long,
        /** Milliseconds elapsed since the simulation started. */
        val wallMs: Long,
        val text: String,
        val isEndpoint: Boolean,
        val isFinal: Boolean,
    )

    fun run(
        session: StreamingSession,
        samples: FloatArray,
        sampleRate: Int = 16_000,
    ): List<StreamingEvent> {
        require(sampleRate > 0) { "Invalid sample rate: $sampleRate" }
        val chunkSamples = (sampleRate * chunkMillis / 1000).coerceAtLeast(1)
        val events = ArrayList<StreamingEvent>()
        val start = clockMs()
        var offset = 0
        var index = 0
        while (offset < samples.size) {
            val end = minOf(offset + chunkSamples, samples.size)
            val chunk = samples.copyOfRange(offset, end)
            val update = session.accept(chunk, sampleRate)
            events.add(
                StreamingEvent(
                    chunkIndex = index,
                    audioMs = end * 1000L / sampleRate,
                    wallMs = clockMs() - start,
                    text = update.text,
                    isEndpoint = update.isEndpoint,
                    isFinal = false,
                ),
            )
            offset = end
            index++
            if (paceRealtime) sleeper(chunkMillis.toLong())
        }
        val finalUpdate = session.finish()
        events.add(
            StreamingEvent(
                chunkIndex = index,
                audioMs = samples.size * 1000L / sampleRate,
                wallMs = clockMs() - start,
                text = finalUpdate.text,
                isEndpoint = true,
                isFinal = true,
            ),
        )
        return events
    }

    /** Timestamped result of feeding one chunk through a [HybridSession]. */
    data class HybridEvent(
        val chunkIndex: Int,
        val audioMs: Long,
        val wallMs: Long,
        val partialText: String,
        val finalizedSegments: List<HybridSegment>,
        val isEndpoint: Boolean,
        val isFinal: Boolean,
    )

    /**
     * Feeds [samples] into a [HybridSession] in fixed-size chunks and records every update,
     * including per-segment offline finalization events. Unlike [run] this is a suspend
     * function because the hybrid pipeline runs the offline model at segment endpoints.
     */
    suspend fun runHybrid(
        session: HybridSession,
        samples: FloatArray,
        sampleRate: Int = 16_000,
        paceRealtime: Boolean = false,
    ): List<HybridEvent> {
        require(sampleRate > 0) { "Invalid sample rate: $sampleRate" }
        val chunkSamples = (sampleRate * chunkMillis / 1000).coerceAtLeast(1)
        val events = ArrayList<HybridEvent>()
        val start = clockMs()
        var offset = 0
        var index = 0
        while (offset < samples.size) {
            val end = minOf(offset + chunkSamples, samples.size)
            val chunk = samples.copyOfRange(offset, end)
            val update = session.accept(chunk, sampleRate)
            events.add(
                HybridEvent(
                    chunkIndex = index,
                    audioMs = end * 1000L / sampleRate,
                    wallMs = clockMs() - start,
                    partialText = update.partialText,
                    finalizedSegments = update.finalizedSegments,
                    isEndpoint = update.isEndpoint,
                    isFinal = false,
                ),
            )
            offset = end
            index++
            if (paceRealtime) sleeper(chunkMillis.toLong())
        }
        val finalUpdate = session.finish()
        events.add(
            HybridEvent(
                chunkIndex = index,
                audioMs = samples.size * 1000L / sampleRate,
                wallMs = clockMs() - start,
                partialText = finalUpdate.partialText,
                finalizedSegments = finalUpdate.finalizedSegments,
                isEndpoint = true,
                isFinal = true,
            ),
        )
        return events
    }

    companion object {
        /** All segments finalized by the offline model across hybrid [events], in order. */
        fun hybridSegments(events: List<HybridEvent>): List<HybridSegment> =
            events.flatMap { it.finalizedSegments }

        /** First hybrid event with non-empty streaming partial text. */
        fun firstHybridPartial(events: List<HybridEvent>): HybridEvent? =
            events.firstOrNull { it.partialText.isNotBlank() }

        /**
         * Collapses a raw event list into finalized segment transcripts: every event carrying
         * `isEndpoint` closes the current segment (including the trailing [StreamingSession.finish]).
         */
        fun finalizedSegments(events: List<StreamingEvent>): List<String> =
            events.filter { it.isEndpoint && it.text.isNotBlank() }.map { it.text }

        /** First non-empty partial text, if any (includes the final flush). */
        fun firstPartial(events: List<StreamingEvent>): StreamingEvent? =
            events.firstOrNull { it.text.isNotBlank() }
    }
}
