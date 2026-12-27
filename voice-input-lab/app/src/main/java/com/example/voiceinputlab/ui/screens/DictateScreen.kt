package com.example.voiceinputlab.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.data.HistoryEntry
import com.example.voiceinputlab.ui.AppUiState
import com.example.voiceinputlab.ui.AppViewModel
import com.example.voiceinputlab.ui.DictationStatus
import com.example.voiceinputlab.ui.formatMs
import com.example.voiceinputlab.ui.formatSeconds
import com.example.voiceinputlab.ui.formatTimestamp

@Composable
fun DictateScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dictation = state.dictation
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.startDictation() else viewModel.onMicrophonePermissionDenied()
    }

    val displayText = buildString {
        append(dictation.finalizedText.trim())
        if (dictation.partialText.isNotBlank()) {
            if (isNotEmpty()) append(' ')
            append(dictation.partialText.trim())
        }
    }.trim()

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ModelSummaryCard(state, onOpenSettings)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Button(
                        onClick = {
                            when (dictation.status) {
                                DictationStatus.IDLE -> {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO,
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        viewModel.startDictation()
                                    } else {
                                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }

                                DictationStatus.LISTENING -> viewModel.stopDictation()
                                DictationStatus.FINALIZING -> Unit
                            }
                        },
                        enabled = dictation.status != DictationStatus.FINALIZING,
                        shape = CircleShape,
                        colors = if (dictation.status == DictationStatus.LISTENING) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.size(88.dp),
                    ) {
                        if (dictation.status == DictationStatus.FINALIZING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = if (dictation.status == DictationStatus.LISTENING) Icons.Filled.Stop else Icons.Filled.Mic,
                                contentDescription = if (dictation.status == DictationStatus.LISTENING) "Stop dictation" else "Start dictation",
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                }

                Text(
                    text = when (dictation.status) {
                        DictationStatus.IDLE -> "Tap the microphone to start dictating in English"
                        DictationStatus.LISTENING -> "Listening… tap stop to finalize"
                        DictationStatus.FINALIZING -> "Finalizing the last segment…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (dictation.status == DictationStatus.LISTENING) {
                    LinearProgressIndicator(
                        progress = { (dictation.level * 12f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        dictation.errorMessage?.let { message ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = message,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { viewModel.dismissDictationError() }) { Text("Dismiss") }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Transcript",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (dictation.partialText.isNotBlank() && dictation.status != DictationStatus.IDLE) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = "live partial",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (dictation.hasText) {
                    SelectionContainer {
                        Text(
                            text = buildAnnotatedTranscript(dictation.finalizedText, dictation.partialText),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                } else {
                    Text(
                        text = "Your transcript will appear here. Live partials come from the streaming model and are replaced by offline high-accuracy text at each pause.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { clipboard.setText(AnnotatedString(displayText)) },
                        enabled = displayText.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Copy")
                    }
                    FilledTonalButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, displayText)
                            }
                            context.startActivity(Intent.createChooser(send, "Share transcript"))
                        },
                        enabled = displayText.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Share")
                    }
                    FilledTonalButton(
                        onClick = { viewModel.clearDictation() },
                        enabled = !dictation.isActive && (dictation.hasText || dictation.errorMessage != null),
                    ) {
                        Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (dictation.hasText || dictation.segments.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Session metrics", style = MaterialTheme.typography.titleMedium)
                    MetricRow("First partial", formatMs(dictation.firstPartialMs))
                    MetricRow("Last segment finalization", formatMs(dictation.lastFinalizeMs))
                    MetricRow("Finalized segments", dictation.segments.size.toString())
                    MetricRow(
                        "Finalized audio",
                        formatSeconds(dictation.segments.sumOf { it.audioDurationMs }),
                    )
                }
            }
        }

        HistorySection(
            history = state.history,
            canClear = !dictation.isActive,
            onCopy = { clipboard.setText(AnnotatedString(it)) },
            onClearHistory = { viewModel.clearHistory() },
        )
    }
}

private fun buildAnnotatedTranscript(finalized: String, partial: String): AnnotatedString = AnnotatedString.Builder().apply {
    val finalText = finalized.trim()
    val partialText = partial.trim()
    if (finalText.isNotEmpty()) {
        append(finalText)
    }
    if (partialText.isNotEmpty()) {
        if (finalText.isNotEmpty()) append(' ')
        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            append(partialText)
        }
    }
}.toAnnotatedString()

@Composable
private fun ModelSummaryCard(state: AppUiState, onOpenSettings: () -> Unit) {
    val offline = state.selectedOfflineModel
    val streaming = ModelCatalog.zipformerEnStreaming
    val streamingInstalled = state.streamingModelInstalled
    val ready = streamingInstalled && state.selectedOfflineInstalled
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (ready) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Hybrid pipeline", style = MaterialTheme.typography.labelLarge)
            Text(
                text = "Partials: ${streaming.displayName}${if (streamingInstalled) "" else " (not installed)"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Final text: ${offline.displayName}${if (state.selectedOfflineInstalled) "" else " (not installed)"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!ready) {
                Text(
                    text = "Download the missing models in Settings to enable dictation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                TextButton(onClick = onOpenSettings) { Text("Open Settings") }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySection(
    history: List<HistoryEntry>,
    canClear: Boolean,
    onCopy: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "History",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClearHistory, enabled = canClear && history.isNotEmpty()) {
                Text("Clear history")
            }
        }
        if (history.isEmpty()) {
            Text(
                text = "Finished dictations are saved here on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        history.forEach { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${formatTimestamp(entry.timestampMs)} · ${ModelCatalog.findById(entry.modelId)?.displayName ?: entry.modelId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onCopy(entry.text) }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy transcript")
                        }
                    }
                    Text(
                        text = "segments ${entry.segmentCount} · audio ${formatSeconds(entry.audioDurationMs)} · first partial ${formatMs(entry.firstPartialMs)} · finalize ${formatMs(entry.lastFinalizeMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
