package com.example.voiceinputlab.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

fun formatMs(ms: Long?): String = if (ms == null) "—" else "%,d ms".format(Locale.US, ms)

fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1f s", ms / 1000.0)

fun formatPercent(value: Float): String = String.format(Locale.US, "%.1f%%", value * 100f)

fun formatTimestamp(timestampMs: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(timestampMs))
