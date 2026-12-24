package com.dzianisv.docsapp.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val context: Context) {
    private val geminiKey = stringPreferencesKey("gemini_api_key")
    private val folderKey = stringPreferencesKey("library_folder_uri")

    val geminiApiKey: Flow<String> = context.dataStore.data.map { it[geminiKey] ?: "" }
    val libraryFolderUri: Flow<String?> = context.dataStore.data.map { it[folderKey] }

    suspend fun setGeminiApiKey(value: String) {
        context.dataStore.edit { it[geminiKey] = value.trim() }
    }

    suspend fun setLibraryFolderUri(value: String?) {
        context.dataStore.edit { prefs ->
            if (value == null) prefs.remove(folderKey) else prefs[folderKey] = value
        }
    }
}
