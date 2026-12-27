package com.example.voiceinputlab.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryEntry(
    val id: Long,
    val timestampMs: Long,
    val text: String,
    val modelId: String,
    val audioDurationMs: Long,
    val firstPartialMs: Long?,
    val lastFinalizeMs: Long?,
    val segmentCount: Int,
)

/**
 * Persists the latest dictation sessions as a JSON array in the app's private storage.
 * Keeps the implementation dependency-free; at most [MAX_ENTRIES] entries are retained.
 */
class HistoryStore(private val file: File) {
    private val lock = Any()

    fun load(): List<HistoryEntry> = synchronized(lock) { readFile() }

    fun add(entry: HistoryEntry): List<HistoryEntry> = synchronized(lock) {
        val updated = (listOf(entry) + readFile()).take(MAX_ENTRIES)
        writeFile(updated)
        updated
    }

    fun clear(): List<HistoryEntry> = synchronized(lock) {
        if (file.exists()) file.delete()
        emptyList()
    }

    private fun readFile(): List<HistoryEntry> {
        if (!file.isFile) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val json = array.optJSONObject(i) ?: continue
                    add(
                        HistoryEntry(
                            id = json.optLong("id"),
                            timestampMs = json.optLong("timestampMs"),
                            text = json.optString("text"),
                            modelId = json.optString("modelId"),
                            audioDurationMs = json.optLong("audioDurationMs"),
                            firstPartialMs = json.optionalLong("firstPartialMs"),
                            lastFinalizeMs = json.optionalLong("lastFinalizeMs"),
                            segmentCount = json.optInt("segmentCount"),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeFile(entries: List<HistoryEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("timestampMs", entry.timestampMs)
                    .put("text", entry.text)
                    .put("modelId", entry.modelId)
                    .put("audioDurationMs", entry.audioDurationMs)
                    .put("firstPartialMs", entry.firstPartialMs ?: JSONObject.NULL)
                    .put("lastFinalizeMs", entry.lastFinalizeMs ?: JSONObject.NULL)
                    .put("segmentCount", entry.segmentCount),
            )
        }
        file.parentFile?.mkdirs()
        file.writeText(array.toString())
    }

    private fun JSONObject.optionalLong(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    private companion object {
        const val MAX_ENTRIES = 50
    }
}
