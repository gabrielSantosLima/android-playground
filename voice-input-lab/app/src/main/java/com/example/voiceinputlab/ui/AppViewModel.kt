package com.example.voiceinputlab.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.voiceinputlab.benchmark.BenchmarkResult
import com.example.voiceinputlab.benchmark.BenchmarkRunner
import com.example.voiceinputlab.benchmark.CorpusClip
import com.example.voiceinputlab.benchmark.CorpusLoader
import com.example.voiceinputlab.core.audio.AudioRecorder
import com.example.voiceinputlab.core.audio.WavCodec
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelManager
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.data.HistoryEntry
import com.example.voiceinputlab.data.HistoryStore
import com.example.voiceinputlab.data.SettingsStore
import com.example.voiceinputlab.speech.HybridSegment
import com.example.voiceinputlab.speech.HybridSession
import com.example.voiceinputlab.speech.HybridSpeechEngine
import com.example.voiceinputlab.speech.HybridUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

enum class DictationStatus { IDLE, LISTENING, FINALIZING }

data class ModelUiState(
    val spec: ModelSpec,
    val installed: Boolean = false,
    val downloadedBytes: Long = 0,
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
)

data class DictationState(
    val status: DictationStatus = DictationStatus.IDLE,
    /** Text of segments already finalized by the offline model. */
    val finalizedText: String = "",
    /** Live partial text of the segment currently being spoken (streaming model). */
    val partialText: String = "",
    val segments: List<HybridSegment> = emptyList(),
    val level: Float = 0f,
    val firstPartialMs: Long? = null,
    val lastFinalizeMs: Long? = null,
    val errorMessage: String? = null,
) {
    val isActive: Boolean get() = status != DictationStatus.IDLE
    val hasText: Boolean get() = finalizedText.isNotBlank() || partialText.isNotBlank()
}

data class BenchmarkUiState(
    val running: Boolean = false,
    val results: List<BenchmarkResult> = emptyList(),
    val message: String? = null,
)

data class AppUiState(
    val models: List<ModelUiState> = emptyList(),
    val selectedOfflineModelId: String = ModelCatalog.parakeetV2Int8.id,
    val totalInstalledBytes: Long = 0,
    val dictation: DictationState = DictationState(),
    val history: List<HistoryEntry> = emptyList(),
    val benchmark: BenchmarkUiState = BenchmarkUiState(),
    val corpus: List<CorpusClip> = emptyList(),
) {
    val selectedOfflineModel: ModelSpec
        get() = ModelCatalog.findById(selectedOfflineModelId) ?: ModelCatalog.parakeetV2Int8

    fun model(id: String): ModelUiState? = models.firstOrNull { it.spec.id == id }

    val streamingModelInstalled: Boolean
        get() = model(ModelCatalog.zipformerEnStreaming.id)?.installed == true

    val selectedOfflineInstalled: Boolean
        get() = model(selectedOfflineModelId)?.installed == true
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val modelManager = ModelManager(File(app.filesDir, "models"))
    private val settings = SettingsStore(app)
    private val historyStore = HistoryStore(File(app.filesDir, "history.json"))
    private val modelJobs = mutableMapOf<String, Job>()

    private val _uiState = MutableStateFlow(AppUiState(corpus = CorpusLoader.load(app.assets)))
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private var recorder: AudioRecorder? = null
    private var hybridEngine: HybridSpeechEngine? = null
    private var hybridSession: HybridSession? = null
    private var consumerJob: Job? = null
    private var chunkChannel: Channel<FloatArray>? = null
    private var recordingStartMs = 0L
    private var activeOfflineModelId: String? = null
    private val recordedChunks = ArrayList<FloatArray>()
    private var sessionTimestampMs = 0L

    init {
        refreshModels()
        _uiState.update {
            it.copy(
                selectedOfflineModelId = settings.selectedOfflineModelId,
                history = historyStore.load(),
            )
        }
    }

    // ---------------------------------------------------------------- models

    private fun refreshModels() {
        _uiState.update { state ->
            val previous = state.models.associateBy { it.spec.id }
            val models = ModelCatalog.all.map { spec ->
                val old = previous[spec.id]
                val downloading = old?.isDownloading == true
                val installed = !downloading && modelManager.isInstalled(spec)
                ModelUiState(
                    spec = spec,
                    installed = installed,
                    downloadedBytes = if (downloading) old!!.downloadedBytes else modelManager.installedBytes(spec),
                    isDownloading = downloading,
                    progress = when {
                        downloading -> old!!.progress
                        installed -> 1f
                        else -> 0f
                    },
                    error = old?.error,
                )
            }
            state.copy(models = models, totalInstalledBytes = models.sumOf { it.downloadedBytes })
        }
    }

    fun downloadModel(id: String) {
        val spec = ModelCatalog.findById(id) ?: return
        if (modelJobs[id]?.isActive == true) return
        modelJobs[id] = viewModelScope.launch {
            updateModel(id) { it.copy(isDownloading = true, progress = 0f, error = null) }
            val result = modelManager.download(spec) { completed, total ->
                val progress = if (total > 0) completed.toFloat() / total else 0f
                updateModel(id) { it.copy(isDownloading = true, progress = progress.coerceIn(0f, 1f)) }
            }
            updateModel(id) { current ->
                if (result.isSuccess) {
                    current.copy(
                        isDownloading = false,
                        installed = true,
                        progress = 1f,
                        downloadedBytes = modelManager.installedBytes(spec),
                        error = null,
                    )
                } else {
                    current.copy(
                        isDownloading = false,
                        error = result.exceptionOrNull()?.message ?: "Download failed",
                    )
                }
            }
            syncTotalBytes()
        }
    }

    fun deleteModel(id: String) {
        val spec = ModelCatalog.findById(id) ?: return
        if (modelJobs[id]?.isActive == true) return
        if (_uiState.value.dictation.isActive) return // do not pull a model from under a live session
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { modelManager.delete(spec) }
            updateModel(id) { current ->
                current.copy(
                    installed = false,
                    downloadedBytes = 0,
                    progress = 0f,
                    error = if (deleted) null else "Could not delete model files",
                )
            }
            syncTotalBytes()
        }
    }

    fun selectOfflineModel(id: String) {
        if (ModelCatalog.offlineModels.none { it.id == id }) return
        if (_uiState.value.dictation.isActive) return
        settings.selectedOfflineModelId = id
        _uiState.update { it.copy(selectedOfflineModelId = id) }
    }

    private fun updateModel(id: String, transform: (ModelUiState) -> ModelUiState) {
        _uiState.update { state ->
            state.copy(models = state.models.map { if (it.spec.id == id) transform(it) else it })
        }
    }

    private fun syncTotalBytes() {
        _uiState.update { state -> state.copy(totalInstalledBytes = state.models.sumOf { it.downloadedBytes }) }
    }

    // ------------------------------------------------------------- dictation

    fun startDictation() {
        val state = _uiState.value
        if (state.dictation.status != DictationStatus.IDLE) return

        val streamingSpec = ModelCatalog.zipformerEnStreaming
        val offlineSpec = state.selectedOfflineModel
        val setupError = when {
            state.benchmark.running -> "Wait for the benchmark to finish before dictating."
            !state.streamingModelInstalled ->
                "Streaming model \"${streamingSpec.displayName}\" is not installed. Download it in Settings."
            !state.selectedOfflineInstalled ->
                "Offline model \"${offlineSpec.displayName}\" is not installed. Download it in Settings."
            else -> null
        }
        if (setupError != null) {
            _uiState.update { it.copy(dictation = DictationState(errorMessage = setupError)) }
            return
        }

        val engine = HybridSpeechEngine(app, streamingSpec, offlineSpec, modelManager)
        val session = try {
            engine.startSession()
        } catch (t: Throwable) {
            engine.close()
            setDictationError(t.message ?: "Could not start the transcription engine")
            return
        }

        val channel = Channel<FloatArray>(Channel.UNLIMITED)
        val audioRecorder = AudioRecorder()
        val started = audioRecorder.start(object : AudioRecorder.Listener {
            override fun onChunk(samples: FloatArray, totalSamples: Long) {
                synchronized(recordedChunks) { recordedChunks.add(samples) }
                channel.trySend(samples)
            }

            override fun onLevel(rms: Float) {
                _uiState.update { current ->
                    if (current.dictation.status == DictationStatus.LISTENING) {
                        current.copy(dictation = current.dictation.copy(level = rms))
                    } else {
                        current
                    }
                }
            }

            override fun onError(message: String) {
                channel.close(IllegalStateException(message))
            }
        })
        if (!started) {
            channel.close()
            session.close()
            engine.close()
            setDictationError("Could not start microphone recording. Check the microphone permission.")
            return
        }

        recorder = audioRecorder
        hybridEngine = engine
        hybridSession = session
        chunkChannel = channel
        activeOfflineModelId = offlineSpec.id
        recordingStartMs = SystemClock.elapsedRealtime()
        sessionTimestampMs = System.currentTimeMillis()
        synchronized(recordedChunks) { recordedChunks.clear() }
        Log.i(
            DEBUG_TAG,
            "SESSION_START offlineModel=${offlineSpec.id} streamingModel=${streamingSpec.id} elapsedRealtimeMs=$recordingStartMs",
        )
        _uiState.update { it.copy(dictation = DictationState(status = DictationStatus.LISTENING)) }

        consumerJob = viewModelScope.launch(Dispatchers.Default) {
            var failure: String? = null
            try {
                for (chunk in channel) {
                    applyDictationUpdate(session.accept(chunk, SAMPLE_RATE))
                }
                applyDictationUpdate(session.finish())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                failure = t.message ?: t.javaClass.simpleName
            } finally {
                finishDictationSession(failure)
            }
        }
    }

    fun stopDictation() {
        if (_uiState.value.dictation.status != DictationStatus.LISTENING) return
        _uiState.update {
            it.copy(dictation = it.dictation.copy(status = DictationStatus.FINALIZING, level = 0f))
        }
        chunkChannel?.close()
        val activeRecorder = recorder
        viewModelScope.launch(Dispatchers.IO) { activeRecorder?.stop() }
    }

    fun onMicrophonePermissionDenied() {
        if (!_uiState.value.dictation.isActive) {
            setDictationError("Microphone permission is required for dictation.")
        }
    }

    fun dismissDictationError() {
        _uiState.update { current ->
            if (current.dictation.isActive) current else current.copy(dictation = DictationState())
        }
    }

    fun clearDictation() {
        if (_uiState.value.dictation.isActive) return
        _uiState.update { it.copy(dictation = DictationState()) }
    }

    private fun applyDictationUpdate(update: HybridUpdate) {
        val elapsedMs = SystemClock.elapsedRealtime() - recordingStartMs
        if (update.isEndpoint) {
            Log.i(
                DEBUG_TAG,
                "ENDPOINT elapsedMs=$elapsedMs partial=\"${update.partialText}\" finalized=[" +
                    update.finalizedSegments.joinToString("; ") {
                        "text=\"${it.text}\" audioMs=${it.audioDurationMs} finalizeMs=${it.finalizeLatencyMs} engine=${it.engineId}"
                    } + "]",
            )
        } else if (update.partialText.isNotBlank() && update.partialText != _uiState.value.dictation.partialText) {
            Log.i(DEBUG_TAG, "PARTIAL elapsedMs=$elapsedMs text=\"${update.partialText}\"")
        }
        _uiState.update { state ->
            val current = state.dictation
            val updated = if (update.isEndpoint) {
                val finalized = update.finalizedSegments
                val combined = buildString {
                    append(current.finalizedText)
                    for (segment in finalized) {
                        if (isNotEmpty()) append(' ')
                        append(segment.text.trim())
                    }
                }.trim()
                val firstPartial = current.firstPartialMs
                    ?: elapsedMs.takeIf { update.partialText.isNotBlank() }
                current.copy(
                    finalizedText = combined,
                    partialText = "",
                    segments = current.segments + finalized,
                    firstPartialMs = firstPartial,
                    lastFinalizeMs = finalized.lastOrNull()?.finalizeLatencyMs ?: current.lastFinalizeMs,
                )
            } else {
                val firstPartial = current.firstPartialMs
                    ?: elapsedMs.takeIf { update.partialText.isNotBlank() }
                current.copy(partialText = update.partialText, firstPartialMs = firstPartial)
            }
            state.copy(dictation = updated)
        }
    }

    private suspend fun finishDictationSession(failure: String?) {
        val activeRecorder = recorder
        recorder = null
        withContext(Dispatchers.IO) {
            try {
                activeRecorder?.stop()
            } catch (_: Throwable) {
            }
        }
        hybridSession?.close()
        hybridSession = null
        hybridEngine?.close()
        hybridEngine = null
        chunkChannel = null
        consumerJob = null
        val modelId = activeOfflineModelId ?: ""
        activeOfflineModelId = null
        logAndSaveRecordedAudio(elapsedMs = SystemClock.elapsedRealtime() - recordingStartMs, failure = failure)

        if (failure != null) {
            _uiState.update { state ->
                state.copy(
                    dictation = state.dictation.copy(
                        status = DictationStatus.IDLE,
                        level = 0f,
                        partialText = "",
                        errorMessage = "Transcription failed: $failure",
                    ),
                )
            }
            return
        }

        val current = _uiState.value.dictation
        val text = current.finalizedText.trim()
        Log.i(
            DEBUG_TAG,
            "FINAL segments=${current.segments.size} firstPartialMs=${current.firstPartialMs} lastFinalizeMs=${current.lastFinalizeMs} text=\"$text\"",
        )
        var history = _uiState.value.history
        if (text.isNotBlank()) {
            val now = System.currentTimeMillis()
            val entry = HistoryEntry(
                id = now,
                timestampMs = now,
                text = text,
                modelId = modelId,
                audioDurationMs = current.segments.sumOf { it.audioDurationMs },
                firstPartialMs = current.firstPartialMs,
                lastFinalizeMs = current.lastFinalizeMs,
                segmentCount = current.segments.size,
            )
            history = withContext(Dispatchers.IO) { historyStore.add(entry) }
        }
        _uiState.update { state ->
            state.copy(
                dictation = state.dictation.copy(
                    status = DictationStatus.IDLE,
                    level = 0f,
                    partialText = "",
                    errorMessage = null,
                ),
                history = history,
            )
        }
    }

    /**
     * Diagnostics: logs audio statistics of the last session and, on debuggable builds, saves the
     * captured audio to filesDir/recordings/session-<timestamp>.wav for offline inspection.
     */
    private suspend fun logAndSaveRecordedAudio(elapsedMs: Long, failure: String?) {
        val parts = synchronized(recordedChunks) {
            val copy = recordedChunks.toList()
            recordedChunks.clear()
            copy
        }
        if (parts.isEmpty()) {
            Log.i(DEBUG_TAG, "SESSION_END elapsedMs=$elapsedMs noAudio failure=${failure ?: "-"}")
            return
        }
        val total = parts.sumOf { it.size }
        val samples = FloatArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(samples, offset)
            offset += part.size
        }
        var peak = 0f
        var sumSquares = 0.0
        var clipped = 0
        var dcSum = 0.0
        for (value in samples) {
            val magnitude = abs(value)
            if (magnitude > peak) peak = magnitude
            if (magnitude >= 0.999f) clipped++
            sumSquares += value.toDouble() * value.toDouble()
            dcSum += value
        }
        val rms = sqrt(sumSquares / samples.size).toFloat()
        Log.i(
            DEBUG_TAG,
            String.format(
                Locale.US,
                "SESSION_END elapsedMs=%d samples=%d durationMs=%d peak=%.4f peakDbfs=%.1f rms=%.5f rmsDbfs=%.1f clippedSamples=%d dcOffset=%.5f failure=%s",
                elapsedMs,
                samples.size,
                samples.size * 1000L / SAMPLE_RATE,
                peak,
                20.0 * kotlin.math.log10(peak.coerceAtLeast(1e-6f).toDouble()),
                rms,
                20.0 * kotlin.math.log10(rms.coerceAtLeast(1e-6f).toDouble()),
                clipped,
                dcSum / samples.size,
                failure ?: "-",
            ),
        )
        val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable) {
            val file = File(app.filesDir, "recordings/session-$sessionTimestampMs.wav")
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    WavCodec.writeWav(file, samples, SAMPLE_RATE)
                    file.absolutePath
                }.getOrNull()
            }
            Log.i(DEBUG_TAG, "AUDIO_SAVED path=$savedPath")
        }
    }

    private fun setDictationError(message: String) {
        _uiState.update { it.copy(dictation = DictationState(errorMessage = message)) }
    }

    // --------------------------------------------------------------- history

    fun clearHistory() {
        viewModelScope.launch {
            val empty = withContext(Dispatchers.IO) { historyStore.clear() }
            _uiState.update { it.copy(history = empty) }
        }
    }

    // ------------------------------------------------------------- benchmark

    fun runBenchmark() {
        val state = _uiState.value
        if (state.benchmark.running || state.dictation.isActive) return
        val clips = state.corpus
        if (clips.isEmpty()) {
            _uiState.update {
                it.copy(
                    benchmark = BenchmarkUiState(
                        message = "No audio corpus in assets. Run scripts/fetch-testdata.sh and rebuild the debug app.",
                    ),
                )
            }
            return
        }
        val offlineSpec = state.selectedOfflineModel
        _uiState.update {
            it.copy(benchmark = BenchmarkUiState(running = true, results = emptyList(), message = null))
        }
        viewModelScope.launch {
            val results = ArrayList<BenchmarkResult>()
            var message: String? = null
            try {
                val runner = BenchmarkRunner(app, modelManager)
                for (clip in clips) {
                    runner.runClip(clip, offlineSpec) { result ->
                        results.add(result)
                        _uiState.update { current ->
                            current.copy(benchmark = current.benchmark.copy(results = results.toList()))
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                message = t.message ?: "Benchmark failed"
            }
            _uiState.update { current ->
                current.copy(
                    benchmark = current.benchmark.copy(
                        running = false,
                        results = results.toList(),
                        message = message,
                    ),
                )
            }
        }
    }

    override fun onCleared() {
        chunkChannel?.close()
        consumerJob?.cancel()
        recorder?.stop()
        hybridSession?.close()
        hybridEngine?.close()
        super.onCleared()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val DEBUG_TAG = "VoiceInputLabDebug"
    }
}
