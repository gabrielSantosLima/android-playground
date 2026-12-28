package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.core.text.Wer
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.OfflineSpeechEngine
import com.example.voiceinputlab.speech.StreamingSimulator
import com.example.voiceinputlab.speech.StreamingSpeechEngine
import com.google.mlkit.common.MlKit
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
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
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Opt-in diagnostics: re-transcribes every WAV saved by the app (filesDir/recordings) with each
 * available engine and compares against the phrase spoken in the test.
 *
 *   adb logcat -c
 *   adb shell am instrument -w -e class \
 *     com.example.voiceinputlab.RecordingsAnalysisTest#analyzeRecordings \
 *     -e analyzeRecordings true -e phrase "start gym mode" \
 *     com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
 *   adb logcat -d -s VoiceInputLabAnalyze:I | grep 'ANALYZE|'
 */
@RunWith(AndroidJUnit4::class)
class RecordingsAnalysisTest {

    private data class MlKitResult(val text: String, val elapsedMs: Long, val error: String?, val beyond: Int)

    @Test
    fun analyzeRecordings() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Opt-in: pass -e analyzeRecordings true", args.getString("analyzeRecordings") == "true")
        val phrase = args.getString("phrase") ?: "start gym mode"
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.filesDir, "recordings")
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }?.sortedBy { it.name }.orEmpty()
        Log.i(TAG, "ANALYZE|meta|phrase=\"$phrase\"|files=${files.size}|device=${android.os.Build.MODEL}|sdk=${android.os.Build.VERSION.SDK_INT}")
        if (files.isEmpty()) return

        val modelManager = ModelManager(File(context.filesDir, "models"))
        val offlineSpecs = listOf(
            ModelCatalog.parakeetV2Int8,
            ModelCatalog.moonshineBaseEnInt8,
            ModelCatalog.whisperBaseEnInt8,
        )
        val textByEngine = HashMap<String, String>()

        // ML Kit GenAI Speech Recognizer (Basic mode only)
        try {
            MlKit.initialize(context)
        } catch (_: IllegalStateException) {
        }
        val mlKit = runCatching {
            SpeechRecognition.getClient(
                speechRecognizerOptions {
                    locale = Locale.US
                    preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
                },
            )
        }.getOrNull()
        val mlKitStatus = mlKit?.let { runBlocking { runCatching { it.checkStatus() }.getOrDefault(-1) } } ?: -1
        Log.i(TAG, "ANALYZE|mlkitStatus|status=$mlKitStatus|available=${FeatureStatus.AVAILABLE}")
        if (mlKit != null && mlKitStatus == FeatureStatus.DOWNLOADABLE) {
            runBlocking { runCatching { mlKit.download().collect { } } }
        }

        runBlocking {
        try {
            for (file in files) {
                val samples = WavCodec.readWav(file, targetSampleRate = 16_000).samples
                val audioMs = samples.size * 1000L / 16_000
                Log.i(TAG, "ANALYZE|file|${file.name}|audioMs=$audioMs")

                for (spec in offlineSpecs) {
                    val result = runCatching {
                        OfflineSpeechEngine(context, spec, modelManager).use { it.transcribe(samples, 16_000) }
                    }
                    val text = result.getOrNull()?.text ?: ""
                    textByEngine[spec.id] = text
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "ANALYZE|offline|%s|%s|wer=%.4f|elapsedMs=%d|rtf=%.3f|error=%s|text=%s",
                            file.name, spec.id,
                            if (result.isSuccess) Wer.wordErrorRate(phrase, text) else Float.NaN,
                            result.getOrNull()?.elapsedMs ?: 0,
                            result.getOrNull()?.realTimeFactor ?: 0f,
                            result.exceptionOrNull()?.message ?: "-",
                            text,
                        ),
                    )
                }

                // Silence-trimmed variant (energy-based) for the two most relevant offline models:
                // checks whether leading/trailing silence or long pauses change the offline result.
                val trimmed = trimSilence(samples, thresholdDbfs = -35.0, padMs = 150)
                if (trimmed.size < samples.size) {
                    Log.i(TAG, "ANALYZE|trimmedAudio|${file.name}|audioMs=${trimmed.size * 1000L / 16_000}")
                    for (spec in listOf(ModelCatalog.parakeetV2Int8, ModelCatalog.moonshineBaseEnInt8)) {
                        val result = runCatching {
                            OfflineSpeechEngine(context, spec, modelManager).use { it.transcribe(trimmed, 16_000) }
                        }
                        val text = result.getOrNull()?.text ?: ""
                        Log.i(
                            TAG,
                            String.format(
                                Locale.US,
                                "ANALYZE|offlineTrimmed|%s|%s|wer=%.4f|elapsedMs=%d|error=%s|text=%s",
                                file.name, spec.id,
                                if (result.isSuccess) Wer.wordErrorRate(phrase, text) else Float.NaN,
                                result.getOrNull()?.elapsedMs ?: 0,
                                result.exceptionOrNull()?.message ?: "-",
                                text,
                            ),
                        )
                    }
                }

                // Streaming-only (Zipformer)
                val streaming = StreamingSpeechEngine(context, ModelCatalog.zipformerEnStreaming, modelManager)
                try {
                    val session = streaming.startSession()
                    val events = try {
                        StreamingSimulator(chunkMillis = 100, paceRealtime = false).run(session, samples)
                    } finally {
                        session.close()
                    }
                    val text = StreamingSimulator.finalizedSegments(events).joinToString(" ")
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "ANALYZE|streaming|%s|zipformer|wer=%.4f|firstPartialAudioMs=%s|text=%s",
                            file.name, Wer.wordErrorRate(phrase, text),
                            StreamingSimulator.firstPartial(events)?.audioMs?.toString() ?: "-", text,
                        ),
                    )
                } finally {
                    streaming.close()
                }

                // Hybrid: Zipformer partials/endpoints + each offline model for final text
                for (spec in offlineSpecs) {
                    val engine = HybridSpeechEngine(context, ModelCatalog.zipformerEnStreaming, spec, modelManager)
                    try {
                        val session = engine.startSession()
                        val events = try {
                            StreamingSimulator(chunkMillis = 100, paceRealtime = false).runHybrid(session, samples)
                        } finally {
                            session.close()
                        }
                        val segments = StreamingSimulator.hybridSegments(events)
                        val text = segments.joinToString(" ") { it.text }
                        Log.i(
                            TAG,
                            String.format(
                                Locale.US,
                                "ANALYZE|hybrid|%s|zipformer+%s|wer=%.4f|segments=%d|segAudioMs=%s|finalizeMs=%s|firstPartialAudioMs=%s|text=%s",
                                file.name, spec.id, Wer.wordErrorRate(phrase, text), segments.size,
                                segments.map { it.audioDurationMs }, segments.map { it.finalizeLatencyMs },
                                StreamingSimulator.firstHybridPartial(events)?.audioMs?.toString() ?: "-", text,
                            ),
                        )
                    } finally {
                        engine.close()
                    }
                }

                // ML Kit Basic on the saved WAV file
                if (mlKit != null && mlKitStatus == FeatureStatus.AVAILABLE) {
                    val ml = transcribeMlKit(mlKit, file)
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "ANALYZE|mlkitBasic|%s|soda|wer=%.4f|elapsedMs=%d|rtf=%.3f|error=%s|text=%s",
                            file.name,
                            if (ml.error == null) Wer.wordErrorRate(phrase, ml.text) else Float.NaN,
                            ml.elapsedMs,
                            ml.elapsedMs.toFloat() / audioMs,
                            ml.error ?: "-", ml.text,
                        ),
                    )
                }
            }
        } finally {
            mlKit?.close()
        }
        }
    }

    /** Keeps only the region between the first and last 50 ms window above [thresholdDbfs], plus [padMs] padding. */
    private fun trimSilence(samples: FloatArray, thresholdDbfs: Double, padMs: Int): FloatArray {
        val win = 800 // 50 ms at 16 kHz
        val threshold = 10.0.pow(thresholdDbfs / 20.0).toFloat()
        var first = -1
        var last = -1
        var i = 0
        while (i + win <= samples.size) {
            var sum = 0.0
            for (j in i until i + win) sum += samples[j].toDouble() * samples[j].toDouble()
            if (sqrt(sum / win) >= threshold) {
                if (first < 0) first = i
                last = i + win
            }
            i += win
        }
        if (first < 0) return samples
        val pad = 16 * padMs / 1000
        val start = (first - pad).coerceAtLeast(0)
        val end = (last + pad).coerceAtMost(samples.size)
        return samples.copyOfRange(start, end)
    }

    private suspend fun transcribeMlKit(recognizer: com.google.mlkit.genai.speechrecognition.SpeechRecognizer, wav: File): MlKitResult {
        val source = AudioSource.fromFile(wav)
        val finals = ArrayList<String>()
        var error: String? = null
        val start = System.nanoTime()
        try {
            val request = speechRecognizerRequest { audioSource = source }
            withTimeoutOrNull(30_000) {
                recognizer.startRecognition(request).collect { response ->
                    when (response) {
                        is SpeechRecognizerResponse.FinalTextResponse -> finals.add(response.text)
                        is SpeechRecognizerResponse.ErrorResponse -> error = "code=${response.e.errorCode}:${response.e.message}"
                        else -> Unit
                    }
                }
            }
            if (error == null && finals.isEmpty()) error = "no final text"
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        } finally {
            runCatching { source.close() }
        }
        return MlKitResult(finals.joinToString(" ").trim(), (System.nanoTime() - start) / 1_000_000, error, 0)
    }

    companion object {
        private const val TAG = "VoiceInputLabAnalyze"
    }
}
