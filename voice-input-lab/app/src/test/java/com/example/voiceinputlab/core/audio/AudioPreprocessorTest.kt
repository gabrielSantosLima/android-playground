package com.example.voiceinputlab.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.math.abs

class AudioPreprocessorTest {

    @Test
    fun normalizePeak_boostsQuietSignalToTargetPeak() {
        val quiet = floatArrayOf(0.001f, -0.005f, 0.0025f)

        val normalized = AudioPreprocessor.normalizePeak(quiet, targetPeak = 0.9f)

        val peak = normalized.maxOf { abs(it) }
        assertEquals(0.9f, peak, 1e-6f)
        assertEquals(0.18f, normalized[0], 1e-6f)
        assertEquals(-0.9f, normalized[1], 1e-6f)
    }

    @Test
    fun normalizePeak_leavesLoudSignalOrSilenceUnchanged() {
        val loud = floatArrayOf(0.2f, -0.95f, 0.1f)
        assertSame(loud, AudioPreprocessor.normalizePeak(loud))

        val alreadyAtTarget = floatArrayOf(0f, 0.9f, -0.3f)
        assertSame(alreadyAtTarget, AudioPreprocessor.normalizePeak(alreadyAtTarget))

        val silence = FloatArray(160)
        assertSame(silence, AudioPreprocessor.normalizePeak(silence))

        val empty = FloatArray(0)
        assertArrayEquals(FloatArray(0), AudioPreprocessor.normalizePeak(empty), 0f)
    }
}
