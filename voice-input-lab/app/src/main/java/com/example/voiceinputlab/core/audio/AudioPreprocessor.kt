package com.example.voiceinputlab.core.audio

import kotlin.math.abs

/** Lightweight audio conditioning helpers applied before feeding speech models. */
object AudioPreprocessor {
    const val DEFAULT_TARGET_PEAK = 0.9f
    private const val SILENCE_PEAK_THRESHOLD = 1e-4f

    /**
     * Boosts quiet clips so their peak reaches [targetPeak] (default 0.9, about -0.9 dBFS).
     *
     * Some corpora store speech at very low gain (the FLEURS en_us float WAVs peak around
     * 0.005, roughly -46 dBFS) and streaming models may then emit no tokens at all. Audio
     * that already peaks at or above [targetPeak], as well as silence, is returned unchanged.
     */
    fun normalizePeak(samples: FloatArray, targetPeak: Float = DEFAULT_TARGET_PEAK): FloatArray {
        if (samples.isEmpty()) return samples
        var peak = 0f
        for (sample in samples) {
            val magnitude = abs(sample)
            if (magnitude > peak) peak = magnitude
        }
        if (peak <= SILENCE_PEAK_THRESHOLD || peak >= targetPeak) return samples
        val gain = targetPeak / peak
        return FloatArray(samples.size) { index -> (samples[index] * gain).coerceIn(-1f, 1f) }
    }
}
