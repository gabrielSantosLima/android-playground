package com.example.voiceinputlab.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class WavCodecTest {

    @Test
    fun encodeDecodePcm16_roundTripsWithinQuantizationError() {
        val sampleRate = 16_000
        val samples = FloatArray(sampleRate) { i -> (0.8 * sin(2.0 * PI * 440.0 * i / sampleRate)).toFloat() }

        val bytes = WavCodec.encodePcm16(samples, sampleRate)
        val decoded = WavCodec.decodeWav(bytes, targetSampleRate = sampleRate)

        assertEquals(sampleRate, decoded.sampleRate)
        assertEquals(samples.size, decoded.samples.size)
        // Quantization to 16-bit PCM introduces at most ~half a step of error plus rounding.
        for (i in samples.indices) {
            assertEquals(samples[i], decoded.samples[i], 1f / 16384f)
        }
    }

    @Test
    fun decodeWav_resamplesToTargetRate() {
        val sourceRate = 8_000
        val samples = FloatArray(sourceRate) { 0.5f }
        val bytes = WavCodec.encodePcm16(samples, sourceRate)

        val decoded = WavCodec.decodeWav(bytes, targetSampleRate = 16_000)

        assertEquals(16_000, decoded.sampleRate)
        assertEquals(16_000, decoded.samples.size)
        assertEquals(1.0f, decoded.durationSeconds, 1e-4f)
        for (sample in decoded.samples) {
            assertEquals(0.5f, sample, 0.001f)
        }
    }

    @Test
    fun decodeWav_downmixesStereoToMono() {
        // Two frames: (left=0.5, right=1.0) -> 0.75 and (left=-0.5, right=0.0) -> -0.25.
        val bytes = buildPcm16Wav(
            sampleRate = 16_000,
            channels = 2,
            interleavedShorts = shortArrayOf(16384, 32767, -16384, 0),
        )

        val decoded = WavCodec.decodeWav(bytes, targetSampleRate = 16_000)

        assertEquals(2, decoded.samples.size)
        assertEquals(0.75f, decoded.samples[0], 0.001f)
        assertEquals(-0.25f, decoded.samples[1], 0.001f)
    }

    @Test
    fun decodeWav_rejectsNonWavInput() {
        assertThrows(IllegalArgumentException::class.java) {
            WavCodec.decodeWav(ByteArray(64))
        }
    }

    @Test
    fun resampleLinear_keepsConstantSignal() {
        val input = FloatArray(441) { 0.25f }
        val output = WavCodec.resampleLinear(input, 44_100, 16_000)
        assertEquals(160, output.size)
        for (sample in output) {
            assertTrue(abs(sample - 0.25f) < 1e-4f)
        }
    }

    private fun buildPcm16Wav(sampleRate: Int, channels: Int, interleavedShorts: ShortArray): ByteArray {
        val dataSize = interleavedShorts.size * 2
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(StandardCharsets.US_ASCII))
        buffer.put("fmt ".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * channels * 2)
        buffer.putShort((channels * 2).toShort())
        buffer.putShort(16)
        buffer.put("data".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(dataSize)
        for (value in interleavedShorts) buffer.putShort(value)
        return buffer.array()
    }
}
