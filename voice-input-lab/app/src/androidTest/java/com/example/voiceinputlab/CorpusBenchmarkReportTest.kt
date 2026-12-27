package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.benchmark.BenchmarkRunner
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * Full-corpus benchmark used to produce docs/benchmark.md. It is opt-in so the regular
 * `connectedDebugAndroidTest` run stays fast:
 *
 *   adb logcat -c
 *   adb shell am instrument -w -e class \
 *     com.example.voiceinputlab.CorpusBenchmarkReportTest#runsAllModelsOnCorpus \
 *     -e runBenchmark true \
 *     com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
 *   adb logcat -d -s VoiceInputLabReport:I | grep '^.*BENCH|'
 */
@RunWith(AndroidJUnit4::class)
class CorpusBenchmarkReportTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
    }

    @Test
    fun runsAllModelsOnCorpus() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Opt-in test: pass -e runBenchmark true to run the full corpus benchmark",
            arguments.getString("runBenchmark") == "true",
        )

        val clips = CorpusLoader.load(context.assets)
        assertTrue("No corpus clips packaged", clips.isNotEmpty())
        val runner = BenchmarkRunner(context, modelManager)
        val models: List<ModelSpec> = listOf(
            ModelCatalog.parakeetV2Int8,
            ModelCatalog.moonshineBaseEnInt8,
            ModelCatalog.whisperBaseEnInt8,
        )
        Log.i(TAG, "BENCH|meta|device=${android.os.Build.MODEL}|abi=${android.os.Build.SUPPORTED_ABIS.joinToString(",")}|sdk=${android.os.Build.VERSION.SDK_INT}|clips=${clips.size}|threads=${Runtime.getRuntime().availableProcessors()}")

        for (offlineSpec in models) {
            if (!modelManager.isInstalled(offlineSpec)) {
                val result = modelManager.download(offlineSpec)
                assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
            }
            for (clip in clips) {
                runner.runClip(clip, offlineSpec) { result ->
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "BENCH|%s|%s|%s|%.4f|%d|%.4f|%s|%s|%d|%s|%s",
                            offlineSpec.id,
                            clip.name,
                            result.mode.label,
                            result.wer,
                            result.totalLatencyMs,
                            result.rtf,
                            result.firstPartialMs?.toString() ?: "-",
                            result.finalizeLatencyMs?.toString() ?: "-",
                            result.segments,
                            result.error ?: "-",
                            result.text.replace("|", "/"),
                        ),
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "VoiceInputLabReport"
    }
}
