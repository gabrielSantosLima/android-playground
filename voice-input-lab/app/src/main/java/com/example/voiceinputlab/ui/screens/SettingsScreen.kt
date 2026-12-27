package com.example.voiceinputlab.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.core.models.ModelRole
import com.example.voiceinputlab.core.models.ModelSpec
import com.example.voiceinputlab.ui.AppUiState
import com.example.voiceinputlab.ui.AppViewModel
import com.example.voiceinputlab.ui.ModelUiState
import com.example.voiceinputlab.ui.formatBytes
import com.example.voiceinputlab.ui.formatPercent

@Composable
fun SettingsScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
) {
    val dictationActive = state.dictation.isActive
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("On-device models", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "Installed: ${formatBytes(state.totalInstalledBytes)}. Models are downloaded on demand and verified with SHA-256. Final text model: ${state.selectedOfflineModel.displayName}.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ModelCatalog.all.forEach { spec ->
            val model = state.model(spec.id) ?: ModelUiState(spec = spec)
            ModelCard(
                model = model,
                isSelectedOffline = spec.id == state.selectedOfflineModelId,
                dictationActive = dictationActive,
                onDownload = { viewModel.downloadModel(spec.id) },
                onDelete = { viewModel.deleteModel(spec.id) },
                onSelect = { viewModel.selectOfflineModel(spec.id) },
            )
        }

        Spacer(Modifier.height(4.dp))
        Text("Remote providers", style = MaterialTheme.typography.titleMedium)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Planned for phase 2", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "Cloud transcription (Groq Whisper large-v3-turbo as the main candidate, plus Deepgram/AssemblyAI for comparison) is not enabled in phase 1. Phase 1 runs entirely on device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelUiState,
    isSelectedOffline: Boolean,
    dictationActive: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onSelect: () -> Unit,
) {
    val spec = model.spec
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = spec.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = roleLabel(spec.role),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Text(spec.description, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = "Download ~${formatBytes(spec.totalBytes)} · License ${spec.license} · ${spec.files.size} file(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (spec.role == ModelRole.OFFLINE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = isSelectedOffline,
                        onClick = onSelect,
                        enabled = !dictationActive,
                    )
                    Text(
                        text = if (isSelectedOffline) "Used for final text" else "Use for final text",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (spec.recommended) {
                        Text(
                            text = "Recommended",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }

            when {
                model.isDownloading -> {
                    LinearProgressIndicator(
                        progress = { model.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Downloading… ${formatPercent(model.progress)} of ${formatBytes(spec.totalBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                model.installed -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Installed (${formatBytes(model.downloadedBytes)})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(onClick = onDelete, enabled = !dictationActive) {
                            Icon(Icons.Filled.Delete, contentDescription = null)
                            Spacer(Modifier.height(0.dp))
                            Text("Delete", modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }

                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = onDownload) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                            Text("Download", modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }

            model.error?.let { error ->
                Text(
                    text = "Error: $error",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun roleLabel(role: ModelRole): String = when (role) {
    ModelRole.STREAMING -> "Live partials"
    ModelRole.OFFLINE -> "Final transcript"
    ModelRole.VAD -> "VAD"
}
