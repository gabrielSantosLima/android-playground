package com.example.voiceinputlab

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.example.voiceinputlab.core.audio.AudioRecorder
import com.example.voiceinputlab.core.audio.WavCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class AudioRecorderTest {

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @Test
    fun capturesMicrophoneAudioAndWritesPlayableWav() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = File(instrumentation.targetContext.cacheDir, "recorder-test.wav")
        val recorder = AudioRecorder(sampleRate = 16_000, chunkMillis = 100)
        val chunks = AtomicInteger(0)
        val error = AtomicReference<String?>(null)
        val firstChunk = CountDownLatch(1)

        val started = recorder.start(object : AudioRecorder.Listener {
            override fun onChunk(samples: FloatArray, totalSamples: Long) {
                chunks.incrementAndGet()
                firstChunk.countDown()
                if (chunks.get() >= 5) recorder.stop()
            }

            override fun onError(message: String) {
                error.set(message)
            }
        })
        assertTrue("AudioRecorder failed to start: ${error.get()}", started)
        assertTrue("No audio chunk received in time", firstChunk.await(5, TimeUnit.SECONDS))
        val samples = recorder.saveWav(output)

        assertFalse("Recording should be stopped", recorder.isRecording)
        assertTrue("Expected at least one chunk", chunks.get() >= 1)
        assertTrue("Expected captured samples", samples.isNotEmpty())
        assertTrue("WAV file was not written", output.isFile && output.length() > 44)
        val decoded = WavCodec.readWav(output, targetSampleRate = 16_000)
        assertEquals(samples.size, decoded.samples.size)
        assertEquals(16_000, decoded.sampleRate)
    }
}
