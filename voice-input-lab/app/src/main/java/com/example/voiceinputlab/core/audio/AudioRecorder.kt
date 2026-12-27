package com.example.voiceinputlab.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import kotlin.math.sqrt

/**
 * Captures 16 kHz mono PCM16 audio from the microphone and emits normalized float chunks.
 *
 * The caller must hold the `RECORD_AUDIO` permission; if it is missing, [start] reports the
 * problem through [Listener.onError] and returns `false` instead of throwing.
 */
class AudioRecorder(
    private val sampleRate: Int = WavCodec.TARGET_SAMPLE_RATE,
    private val chunkMillis: Int = 100,
) {
    interface Listener {
        /** Called from the capture thread for every chunk. Samples are in [-1, 1]. */
        fun onChunk(samples: FloatArray, totalSamples: Long) {}

        /** Root-mean-square level of the most recent chunk, in [0, 1]. */
        fun onLevel(rms: Float) {}

        fun onError(message: String) {}
    }

    private val lock = Any()
    private val recordedChunks = ArrayList<FloatArray>()
    private val chunkSamples: Int = sampleRate * chunkMillis / 1000

    @Volatile
    private var recording = false
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null

    val isRecording: Boolean
        get() = recording

    @SuppressLint("MissingPermission")
    fun start(listener: Listener): Boolean {
        if (recording) return false

        val minBufferBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) {
            listener.onError("AudioRecord is not available on this device (code $minBufferBytes)")
            return false
        }
        val bufferBytes = maxOf(minBufferBytes, chunkSamples * 2 * 4)

        val record = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
        } catch (e: SecurityException) {
            listener.onError("Microphone permission not granted")
            return false
        } catch (e: Exception) {
            listener.onError("Could not create AudioRecord: ${e.message}")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            listener.onError("AudioRecord could not be initialized")
            return false
        }

        audioRecord = record
        synchronized(lock) { recordedChunks.clear() }
        recording = true
        try {
            record.startRecording()
        } catch (e: Exception) {
            recording = false
            record.release()
            audioRecord = null
            listener.onError("Could not start recording: ${e.message}")
            return false
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            recording = false
            record.release()
            audioRecord = null
            listener.onError("Microphone is not recording (in use or unavailable)")
            return false
        }

        worker = Thread({ readLoop(record, listener) }, "VoiceInputLab-AudioRecorder").apply {
            isDaemon = true
            start()
        }
        return true
    }

    /** Stops recording and returns every sample captured since [start]. */
    fun stop(): FloatArray {
        if (!recording && audioRecord == null) return snapshot()
        recording = false
        worker?.let { thread ->
            try {
                thread.join(1500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        worker = null
        audioRecord?.let { record ->
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } catch (_: IllegalStateException) {
            }
            record.release()
        }
        audioRecord = null
        return snapshot()
    }

    /** Writes everything captured since [start] to [file] as a 16-bit mono WAV. */
    fun saveWav(file: File): FloatArray {
        val samples = stop()
        WavCodec.writeWav(file, samples, sampleRate)
        return samples
    }

    private fun readLoop(record: AudioRecord, listener: Listener) {
        val shortBuffer = ShortArray(chunkSamples)
        var totalSamples = 0L
        while (recording) {
            val read = try {
                record.read(shortBuffer, 0, shortBuffer.size)
            } catch (e: Exception) {
                if (recording) listener.onError("Audio capture failed: ${e.message}")
                break
            }
            if (read < 0) {
                if (recording) listener.onError("AudioRecord read error ($read)")
                break
            }
            if (read == 0) continue

            val chunk = FloatArray(read)
            var sumSquares = 0.0
            for (i in 0 until read) {
                val value = shortBuffer[i] / 32768f
                chunk[i] = value
                sumSquares += value.toDouble() * value.toDouble()
            }
            synchronized(lock) { recordedChunks.add(chunk) }
            totalSamples += read
            listener.onLevel(sqrt(sumSquares / read).toFloat())
            listener.onChunk(chunk, totalSamples)
        }
    }

    private fun snapshot(): FloatArray {
        val parts = synchronized(lock) { recordedChunks.toList() }
        val total = parts.sumOf { it.size }
        val out = FloatArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }
}
