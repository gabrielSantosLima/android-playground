package com.example.voiceinputlab.data

import android.content.Context
import com.example.voiceinputlab.core.models.ModelCatalog

/** Small key-value store for user preferences (SharedPreferences is enough for two keys). */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var selectedOfflineModelId: String
        get() {
            val id = prefs.getString(KEY_OFFLINE_MODEL, ModelCatalog.parakeetV2Int8.id)
            return if (id != null && ModelCatalog.offlineModels.any { it.id == id }) {
                id
            } else {
                ModelCatalog.parakeetV2Int8.id
            }
        }
        set(value) {
            prefs.edit().putString(KEY_OFFLINE_MODEL, value).apply()
        }

    private companion object {
        const val PREFS_NAME = "voiceinputlab_settings"
        const val KEY_OFFLINE_MODEL = "selected_offline_model_id"
    }
}
