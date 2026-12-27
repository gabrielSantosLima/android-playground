package com.example.voiceinputlab.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Minimal WAV encoder/decoder used across the app.
 *
 * Decoding supports uncompressed PCM (8/16/24/32-bit) and IEEE float (32/64-bit),
 * any channel count (downmixed to mono) and any sample rate (linearly resampled
 * to the requested target rate). Encoding always produces 16-bit mono PCM.
 */
object WavCodec {
    const val TARGET_SAMPLE_RATE = 16000

    data class DecodedAudio(
        val samples: FloatArray,
        val sampleRate: Int,
    ) {
        val durationSeconds: Float
            get() = if (sampleRate > 0) samples.size.toFloat() / sampleRate else 0f
    }

    fun encodePcm16(samples: FloatArray, sampleRate: Int = TARGET_SAMPLE_RATE): ByteArray {
        val dataSize = samples.size * 2
        val buffer = ByteBuffer.allocate(HEADER_SIZE + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(StandardCharsets.US_ASCII))
        buffer.put("fmt ".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1) // PCM
        buffer.putShort(1) // mono
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 2)
        buffer.putShort(2)
        buffer.putShort(16)
        buffer.put("data".toByteArray(StandardCharsets.US_ASCII))
        buffer.putInt(dataSize)
        for (sample in samples) {
            buffer.putShort(toPcm16(sample))
        }
        return buffer.array()
    }

    fun writeWav(file: File, samples: FloatArray, sampleRate: Int = TARGET_SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        file.writeBytes(encodePcm16(samples, sampleRate))
    }

    /**
     * Decodes [bytes] as a WAV file. When [targetSampleRate] is non-null the samples are
     * linearly resampled to that rate (16 kHz by default for speech engines).
     */
    fun decodeWav(bytes: ByteArray, targetSampleRate: Int? = null): DecodedAudio {
        require(bytes.size >= HEADER_SIZE) { "Audio is too small to be a WAV file" }
        require(readAscii(bytes, 0, 4) == "RIFF" && readAscii(bytes, 8, 4) == "WAVE") {
            "Not a RIFF/WAVE file"
        }

        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        var offset = 12
        while (offset + 8 <= bytes.size) {
            val chunkId = readAscii(bytes, offset, 4)
            val chunkSize = readIntLe(bytes, offset + 4)
            val body = offset + 8
            when (chunkId) {
                "fmt " -> {
                    require(chunkSize >= 16 && body + 16 <= bytes.size) { "Invalid fmt chunk" }
                    audioFormat = readShortLe(bytes, body).toInt() and 0xFFFF
                    channels = readShortLe(bytes, body + 2).toInt() and 0xFFFF
                    sampleRate = readIntLe(bytes, body + 4)
                    bitsPerSample = readShortLe(bytes, body + 14).toInt() and 0xFFFF
                    if (audioFormat == FORMAT_EXTENSIBLE) {
                        // WAVE_FORMAT_EXTENSIBLE stores the actual format in the sub-format GUID.
                        require(chunkSize >= 40 && body + 26 <= bytes.size) { "Invalid extensible fmt chunk" }
                        audioFormat = readShortLe(bytes, body + 24).toInt() and 0xFFFF
                    }
                }
                "data" -> {
                    dataOffset = body
                    dataSize = minOf(chunkSize, bytes.size - body)
                    // Some writers set a bogus/zero size for streamed data; use what is available.
                    if (dataSize <= 0) dataSize = bytes.size - body
                    break
                }
            }
            offset = body + chunkSize + (chunkSize and 1)
        }

        require(audioFormat != 0 && channels > 0 && sampleRate > 0 && bitsPerSample > 0) {
            "WAV fmt chunk not found"
        }
        require(dataOffset >= 0) { "WAV data chunk not found" }

        val bytesPerSample = bitsPerSample / 8
        val frameSize = bytesPerSample * channels
        require(frameSize > 0) { "Invalid WAV frame size" }
        val frames = dataSize / frameSize
        require(frames > 0) { "WAV data chunk is empty" }

        val mono = FloatArray(frames)
        var position = dataOffset
        for (frame in 0 until frames) {
            var sum = 0f
            for (channel in 0 until channels) {
                sum += readSample(bytes, position, audioFormat, bitsPerSample)
                position += bytesPerSample
            }
            mono[frame] = sum / channels
        }

        val outputRate = targetSampleRate ?: sampleRate
        val samples = if (outputRate == sampleRate) mono else resampleLinear(mono, sampleRate, outputRate)
        return DecodedAudio(samples = samples, sampleRate = outputRate)
    }

    fun readWav(file: File, targetSampleRate: Int? = null): DecodedAudio =
        decodeWav(file.readBytes(), targetSampleRate)

    private const val HEADER_SIZE = 44
    private const val FORMAT_PCM = 1
    private const val FORMAT_FLOAT = 3
    private const val FORMAT_EXTENSIBLE = 0xFFFE

    private fun toPcm16(sample: Float): Short =
        (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

    private fun readSample(bytes: ByteArray, offset: Int, format: Int, bits: Int): Float =
        when (format) {
            FORMAT_PCM -> when (bits) {
                8 -> ((bytes[offset].toInt() and 0xFF) - 128) / 128f
                16 -> readShortLe(bytes, offset) / 32768f
                24 -> {
                    val value = (bytes[offset].toInt() and 0xFF) or
                        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                        (bytes[offset + 2].toInt() shl 16)
                    value / 8388608f
                }
                32 -> readIntLe(bytes, offset) / 2147483648f
                else -> error("Unsupported PCM bit depth: $bits")
            }
            FORMAT_FLOAT -> when (bits) {
                32 -> Float.fromBits(readIntLe(bytes, offset))
                64 -> java.lang.Double.longBitsToDouble(readLongLe(bytes, offset)).toFloat()
                else -> error("Unsupported float bit depth: $bits")
            }
            else -> error("Unsupported WAV format: $format")
        }

    internal fun resampleLinear(samples: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || samples.isEmpty()) return samples.copyOf()
        val outLength = ((samples.size.toLong() * toRate) / fromRate).toInt().coerceAtLeast(1)
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val out = FloatArray(outLength)
        for (i in 0 until outLength) {
            val srcPos = i * ratio
            val i0 = floor(srcPos).toInt().coerceAtMost(samples.size - 1)
            val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
            val frac = (srcPos - i0).toFloat()
            out[i] = samples[i0] * (1f - frac) + samples[i1] * frac
        }
        return out
    }

    private fun readAscii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, StandardCharsets.US_ASCII)

    private fun readShortLe(bytes: ByteArray, offset: Int): Short =
        ((bytes[offset + 1].toInt() shl 8) or (bytes[offset].toInt() and 0xFF)).toShort()

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readLongLe(bytes: ByteArray, offset: Int): Long =
        (readIntLe(bytes, offset).toLong() and 0xFFFFFFFFL) or
            (readIntLe(bytes, offset + 4).toLong() shl 32)
}
