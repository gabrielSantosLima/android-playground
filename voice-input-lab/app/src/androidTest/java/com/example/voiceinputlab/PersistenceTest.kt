package com.example.voiceinputlab

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.voiceinputlab.core.models.ModelCatalog
import com.example.voiceinputlab.data.HistoryEntry
import com.example.voiceinputlab.data.HistoryStore
import com.example.voiceinputlab.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun historyStore_persistsEntriesAcrossInstances() {
        val file = File(context.cacheDir, "history-test-${System.nanoTime()}.json")
        val store = HistoryStore(file)
        assertTrue(store.load().isEmpty())

        val first = HistoryEntry(
            id = 1L,
            timestampMs = 123_456L,
            text = "hello world",
            modelId = ModelCatalog.moonshineBaseEnInt8.id,
            audioDurationMs = 2_000L,
            firstPartialMs = 1_200L,
            lastFinalizeMs = 150L,
            segmentCount = 1,
        )
        store.add(first)
        assertEquals(listOf(first), HistoryStore(file).load())

        // Nullable metrics and newest-first ordering must survive a round trip.
        val second = first.copy(id = 2L, text = "second entry", firstPartialMs = null, lastFinalizeMs = null, segmentCount = 2)
        val afterAdd = HistoryStore(file).add(second)
        assertEquals(listOf(2L, 1L), afterAdd.map { it.id })
        assertEquals(listOf(second, first), HistoryStore(file).load())

        assertTrue(store.clear().isEmpty())
        assertTrue(HistoryStore(file).load().isEmpty())
        file.delete()
    }

    @Test
    fun settingsStore_persistsSelectedOfflineModelAndRejectsUnknownIds() {
        val settings = SettingsStore(context)
        try {
            val original = settings.selectedOfflineModelId
            settings.selectedOfflineModelId = ModelCatalog.whisperBaseEnInt8.id
            assertEquals(ModelCatalog.whisperBaseEnInt8.id, SettingsStore(context).selectedOfflineModelId)

            settings.selectedOfflineModelId = "does-not-exist"
            assertEquals(ModelCatalog.parakeetV2Int8.id, SettingsStore(context).selectedOfflineModelId)

            settings.selectedOfflineModelId = original
        } finally {
            settings.selectedOfflineModelId = ModelCatalog.parakeetV2Int8.id
        }
    }
}
