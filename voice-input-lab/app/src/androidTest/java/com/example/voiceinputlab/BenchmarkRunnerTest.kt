package com.example.voiceinputlab

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voiceinputlab.benchmark.BenchmarkMode
import com.example.voiceinputlab.benchmark.BenchmarkResult
import com.example.voiceinputlab.benchmark.BenchmarkRunner
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class BenchmarkRunnerTest {

    private lateinit var context: Context
    private lateinit var modelManager: ModelManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelManager = ModelManager(File(context.filesDir, "models"))
        ensureInstalled(ModelCatalog.zipformerEnStreaming)
        ensureInstalled(ModelCatalog.moonshineBaseEnInt8)
    }

    @Test
    fun corpusLoader_readsJfkFromPackagedManifest() {
        val clips = CorpusLoader.load(context.assets)
        assertTrue("Expected 21 packaged clips, found ${clips.size}", clips.size >= 21)
        val jfk = clips.firstOrNull { it.name == "jfk.wav" }
        assertNotNull("jfk.wav missing from manifest", jfk)
        assertTrue(jfk!!.reference.contains("fellow Americans"))
        assertTrue(clips.any { it.assetPath.startsWith("corpus/librispeech-") })
        assertTrue(clips.any { it.assetPath.startsWith("corpus/fleurs-") })

        val longClips = CorpusLoader.load(context.assets, CorpusLoader.SUITE_LONG)
        assertEquals("Expected 3 long-form fixtures", 3, longClips.size)
        assertTrue(longClips.all { it.assetPath.startsWith("long/long-") })
        assertTrue(longClips.all { (it.durationSeconds ?: 0f) >= 28f })
        assertTrue(longClips.any { it.name == "long-session-1" && it.reference.contains("fellow Americans") })
        assertTrue(longClips.any { it.name == "long-continuous-1" })
    }

    @Test
    fun benchmarkRunner_reportsStreamingOfflineAndHybridResultsForJfk() {
        runBlocking {
            val clips = CorpusLoader.load(context.assets)
            val jfk = clips.first { it.name == "jfk.wav" }
            val results = ArrayList<BenchmarkResult>()
            BenchmarkRunner(context, modelManager).runClip(jfk, ModelCatalog.moonshineBaseEnInt8) { results.add(it) }

            assertEquals(listOf(BenchmarkMode.STREAMING, BenchmarkMode.OFFLINE, BenchmarkMode.HYBRID), results.map { it.mode })
            for (result in results) {
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "benchmark %s: wer=%.3f elapsed=%d rtf=%.3f firstPartial=%s finalize=%s segments=%d error=%s",
                        result.mode.label,
                        result.wer,
                        result.totalLatencyMs,
                        result.rtf,
                        result.firstPartialMs,
                        result.finalizeLatencyMs,
                        result.segments,
                        result.error,
                    ),
                )
                assertEquals("Unexpected error in ${result.mode}: ${result.error}", null, result.error)
                assertEquals(11_000L, result.audioDurationMs)
                assertTrue("Empty text for ${result.mode}", result.text.isNotBlank())
            }
            val streaming = results.first { it.mode == BenchmarkMode.STREAMING }
            val offline = results.first { it.mode == BenchmarkMode.OFFLINE }
            val hybrid = results.first { it.mode == BenchmarkMode.HYBRID }
            assertTrue("Streaming WER too high: ${streaming.wer}", streaming.wer <= 0.25f)
            assertTrue("Streaming first partial missing", streaming.firstPartialMs != null)
            assertTrue("Offline WER too high: ${offline.wer}", offline.wer <= 0.10f)
            assertTrue("Hybrid WER too high: ${hybrid.wer}", hybrid.wer <= 0.10f)
            assertNotNull("Hybrid finalize latency missing", hybrid.finalizeLatencyMs)
            assertEquals(ModelCatalog.zipformerEnStreaming.id + "+" + ModelCatalog.moonshineBaseEnInt8.id, hybrid.engineId)
        }
    }

    @Test
    fun benchmarkRunner_gainNormalizesQuietFleursClip() {
        runBlocking {
            val clips = CorpusLoader.load(context.assets)
            val fleurs = clips.first { it.assetPath.startsWith("corpus/fleurs-") }
            val results = ArrayList<BenchmarkResult>()
            BenchmarkRunner(context, modelManager).runClip(fleurs, ModelCatalog.moonshineBaseEnInt8) { results.add(it) }

            for (result in results) {
                Log.i(
                    TAG,
                    String.format(Locale.US, "fleurs benchmark %s: wer=%.3f elapsed=%d segments=%d error=%s text=%s", result.mode.label, result.wer, result.totalLatencyMs, result.segments, result.error, result.text),
                )
                assertEquals("Unexpected error in ${result.mode}: ${result.error}", null, result.error)
                assertTrue("Empty ${result.mode} text for quiet FLEURS clip", result.text.isNotBlank())
                assertTrue("${result.mode} WER too high for ${fleurs.name}: ${result.wer}", result.wer <= 0.35f)
            }
            val hybrid = results.first { it.mode == BenchmarkMode.HYBRID }
            assertTrue("Hybrid must finalize at least one segment", hybrid.segments >= 1)
            assertTrue("Hybrid first partial missing", hybrid.firstPartialMs != null)
        }
    }

    @Test
    fun benchmarkRunner_reportsErrorForMissingOfflineModel() {
        runBlocking {
            val clips = CorpusLoader.load(context.assets)
            val jfk = clips.first { it.name == "jfk.wav" }
            val missingRoot = File(context.cacheDir, "benchmark-missing-${System.nanoTime()}")
            val missingManager = ModelManager(missingRoot)
            val results = ArrayList<BenchmarkResult>()
            BenchmarkRunner(context, missingManager).runClip(jfk, ModelCatalog.whisperBaseEnInt8) { results.add(it) }

            val offline = results.first { it.mode == BenchmarkMode.OFFLINE }
            val hybrid = results.first { it.mode == BenchmarkMode.HYBRID }
            val streaming = results.first { it.mode == BenchmarkMode.STREAMING }
            assertTrue("Offline should fail with missing model", offline.error.orEmpty().contains("not installed"))
            assertTrue("Hybrid should fail with missing model", hybrid.error.orEmpty().contains("not installed"))
            assertTrue("Streaming should fail with missing streaming model", streaming.error.orEmpty().contains("not installed"))
            missingRoot.deleteRecursively()
        }
    }

    private fun ensureInstalled(spec: ModelSpec) {
        if (modelManager.isInstalled(spec)) return
        val result = runBlocking { modelManager.download(spec) }
        assertTrue("download failed: ${result.exceptionOrNull()}", result.isSuccess)
    }

    companion object {
        private const val TAG = "VoiceInputLabTest"
    }
}
