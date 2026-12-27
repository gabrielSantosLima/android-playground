package com.example.voiceinputlab.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.voiceinputlab.benchmark.BenchmarkResult
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.ui.AppUiState
import com.example.voiceinputlab.ui.AppViewModel
import com.example.voiceinputlab.ui.formatMs
import com.example.voiceinputlab.ui.formatPercent
import com.example.voiceinputlab.ui.formatSeconds

@Composable
fun BenchmarkScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val benchmark = state.benchmark
    val modelsReady = state.streamingModelInstalled && state.selectedOfflineInstalled
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Corpus benchmark", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Clips available: ${state.corpus.size} (${state.corpus.joinToString { it.name }.ifBlank { "none" }})",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Offline model: ${state.selectedOfflineModel.displayName}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Each clip runs through Streaming (${ModelCatalog.zipformerEnStreaming.displayName}), Offline and Hybrid pipelines. Audio is fed in 100 ms chunks as fast as possible, so latencies are compute-only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { viewModel.runBenchmark() },
                    enabled = !benchmark.running && !state.dictation.isActive && state.corpus.isNotEmpty(),
                ) {
                    if (benchmark.running) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(18.dp)
                                .padding(end = 0.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Run benchmark")
                    }
                }
                if (benchmark.running) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                benchmark.message?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (!modelsReady) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = buildString {
                            append("Missing models:")
                            if (!state.streamingModelInstalled) append(" ${ModelCatalog.zipformerEnStreaming.displayName};")
                            if (!state.selectedOfflineInstalled) append(" ${state.selectedOfflineModel.displayName};")
                            append(" benchmark rows that need them will report an error.")
                        },
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = onOpenSettings) { Text("Open Settings") }
                }
            }
        }

        if (benchmark.results.isEmpty() && !benchmark.running) {
            Text(
                text = if (state.corpus.isEmpty()) {
                    "No test clips were packaged into this build. Run scripts/fetch-testdata.sh, then rebuild the debug app."
                } else {
                    "Tap \"Run benchmark\" to measure Word Error Rate, latency, first-partial position and finalization time for the selected offline model."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        benchmark.results.forEach { result -> BenchmarkResultCard(result) }
    }
}

@Composable
private fun BenchmarkResultCard(result: BenchmarkResult) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = when (result.mode) {
                        com.example.voiceinputlab.benchmark.BenchmarkMode.HYBRID -> MaterialTheme.colorScheme.primaryContainer
                        com.example.voiceinputlab.benchmark.BenchmarkMode.OFFLINE -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.tertiaryContainer
                    },
                ) {
                    Text(
                        text = result.mode.label,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Text(
                    text = result.clipName,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                )
                Text(
                    text = if (result.wer.isNaN()) "WER —" else "WER ${formatPercent(result.wer)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = result.engineLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (result.error != null) {
                Text(
                    text = "Error: ${result.error}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(
                    text = "audio ${formatSeconds(result.audioDurationMs)} · total ${formatMs(result.totalLatencyMs)} · RTF ${"%.3f".format(result.rtf)} · first partial ${formatMs(result.firstPartialMs)} · finalize ${formatMs(result.finalizeLatencyMs)} · segments ${result.segments}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = result.text.ifBlank { "(empty transcript)" }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
