package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.benchmark.CorpusClip
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.audio.AudioPreprocessor
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.text.Wer
import com.google.mlkit.common.MlKit
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * Opt-in comparison of **ML Kit GenAI Speech Recognition in Basic mode only**
 * (`com.google.mlkit:genai-speech-recognition:1.0.0-beta1`, MODE_BASIC) on the core corpus.
 * The dependency lives in androidTest only; the app APK is unchanged.
 *
 *   adb logcat -c
 *   adb shell am instrument -w -e class \
 *     com.example.voiceinputlab.MlKitBasicBenchmarkTest#mlKitBasic_corpusBenchmark \
 *     -e runMlkit true \
 *     com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
 *   adb logcat -d -s VoiceInputLabMlKit:I | grep 'MLKIT|'
 *
 * Log lines: MLKIT|status|..., MLKIT|download|..., MLKIT|clip|<name>|wer=..|elapsedMs=..|rtf=..|...
 */
@RunWith(AndroidJUnit4::class)
class MlKitBasicBenchmarkTest {

    private data class RunResult(
        val text: String,
        val elapsedMs: Long,
        val finals: Int,
        val partials: Int,
        val error: String?,
    )

    @Test
    fun mlKitBasic_corpusBenchmark() {
        assumeTrue(
            "Opt-in test: pass -e runMlkit true to run the ML Kit Basic benchmark",
            InstrumentationRegistry.getArguments().getString("runMlkit") == "true",
        )
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clips = CorpusLoader.load(context.assets)
        val cacheDir = File(context.cacheDir, "mlkit-basic").apply { mkdirs() }

        // Debug builds merge ML Kit's auto-init ContentProvider, which normally initializes it first.
        // Fall back to manual initialization when the provider has not run in this process.
        try {
            MlKit.initialize(context)
        } catch (_: IllegalStateException) {
            // Already initialized by MlKitInitProvider.
        }

        runBlocking {
            val options = speechRecognizerOptions {
                locale = Locale.US
                preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
            }
            val recognizer = SpeechRecognition.getClient(options)
            try {
                var status = recognizer.checkStatus()
                Log.i(
                    TAG,
                    "MLKIT|status|mode=BASIC|initial=$status|available=${FeatureStatus.AVAILABLE}|downloadable=${FeatureStatus.DOWNLOADABLE}|downloading=${FeatureStatus.DOWNLOADING}|unavailable=${FeatureStatus.UNAVAILABLE}|androidSdk=${android.os.Build.VERSION.SDK_INT}",
                )
                if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                    val completed = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                        var done = false
                        recognizer.download().collect { update ->
                            when (update) {
                                is DownloadStatus.DownloadProgress ->
                                    Log.i(TAG, "MLKIT|download|bytes=${update.totalBytesDownloaded}")
                                is DownloadStatus.DownloadCompleted -> {
                                    done = true
                                    Log.i(TAG, "MLKIT|download|completed")
                                }
                                is DownloadStatus.DownloadFailed ->
                                    Log.i(TAG, "MLKIT|download|failed|error=${update.e.errorCode}|${update.e.message}|aiCoreType=${update.e.aiCoreErrorType}|aiCoreCode=${update.e.aiCoreErrorCode}")
                                else -> Log.i(TAG, "MLKIT|download|$update")
                            }
                        }
                        done
                    }
                    Log.i(TAG, "MLKIT|download|result=$completed")
                    status = recognizer.checkStatus()
                    Log.i(TAG, "MLKIT|status|afterDownload=$status")
                }
                if (status != FeatureStatus.AVAILABLE) {
                    Log.i(TAG, "MLKIT|result|unavailableOnThisDevice|status=$status")
                    // Report as skipped (assumption) instead of a silent pass when the device cannot run Basic mode.
                    assumeTrue("ML Kit Basic is not available on this device (FeatureStatus=$status)", status == FeatureStatus.AVAILABLE)
                    return@runBlocking
                }

                // Warm-up (first recognition may still warm the engine): run jfk.wav once, unmeasured.
                val warmupClip = clips.first()
                val (warmupWav, _) = writePcm16Wav(context, cacheDir, warmupClip)
                val warmup = transcribe(recognizer, warmupWav)
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "MLKIT|warmup|clip=%s|elapsedMs=%d|finals=%d|partials=%d|error=%s|text=%s",
                        warmupClip.name, warmup.elapsedMs, warmup.finals, warmup.partials, warmup.error ?: "-", warmup.text,
                    ),
                )

                var okCount = 0
                for (clip in clips) {
                    val (wav, audioMs) = writePcm16Wav(context, cacheDir, clip)
                    val result = transcribe(recognizer, wav)
                    val wer = if (result.error == null) Wer.wordErrorRate(clip.reference, result.text) else Float.NaN
                    if (result.error == null && result.text.isNotBlank()) okCount++
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "MLKIT|clip|%s|wer=%.4f|elapsedMs=%d|rtf=%.3f|finals=%d|partials=%d|error=%s|text=%s",
                            clip.name, wer, result.elapsedMs, result.elapsedMs.toFloat() / audioMs.toFloat(), result.finals,
                            result.partials, result.error ?: "-", result.text,
                        ),
                    )
                }
                Log.i(TAG, "MLKIT|result|done|clips=${clips.size}|ok=$okCount")
            } finally {
                recognizer.close()
            }
        }
    }

    private suspend fun transcribe(recognizer: SpeechRecognizer, wav: File): RunResult {
        val source = AudioSource.fromFile(wav)
        val finals = ArrayList<String>()
        var partials = 0
        var error: String? = null
        val startNanos = System.nanoTime()
        try {
            val request = speechRecognizerRequest { audioSource = source }
            val finished = withTimeoutOrNull(CLIP_TIMEOUT_MS) {
                recognizer.startRecognition(request).collect { response ->
                    when (response) {
                        is SpeechRecognizerResponse.PartialTextResponse -> partials++
                        is SpeechRecognizerResponse.FinalTextResponse -> finals.add(response.text)
                        is SpeechRecognizerResponse.ErrorResponse ->
                            error = "code=${response.e.errorCode}|aiCoreErrorType=${response.e.aiCoreErrorType}|aiCoreErrorCode=${response.e.aiCoreErrorCode}|${response.e.message}"
                        is SpeechRecognizerResponse.CompletedResponse -> Unit
                        else -> Unit
                    }
                }
            }
            if (finished == null && error == null) error = "timeout after ${CLIP_TIMEOUT_MS} ms"
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        } finally {
            try {
                source.close()
            } catch (_: Throwable) {
            }
        }
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000
        return RunResult(
            text = finals.joinToString(" ").trim(),
            elapsedMs = elapsedMs,
            finals = finals.size,
            partials = partials,
            error = error,
        )
    }

    /** Writes the same normalized 16 kHz mono PCM16 WAV that BenchmarkRunner feeds to the local pipeline. */
    private fun writePcm16Wav(context: Context, dir: File, clip: CorpusClip): Pair<File, Long> {
        val samples = context.assets.open(clip.assetPath).use { input ->
            AudioPreprocessor.normalizePeak(WavCodec.decodeWav(input.readBytes(), targetSampleRate = 16_000).samples)
        }
        val file = File(dir, "${clip.name}.wav")
        WavCodec.writeWav(file, samples, 16_000)
        return file to (samples.size * 1000L / 16_000L)
    }

    companion object {
        private const val TAG = "VoiceInputLabMlKit"
        private const val DOWNLOAD_TIMEOUT_MS = 10 * 60 * 1000L
        private const val CLIP_TIMEOUT_MS = 60 * 1000L
    }
}
