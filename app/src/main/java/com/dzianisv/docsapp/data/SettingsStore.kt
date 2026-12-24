package com.dzianisv.docsapp.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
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

    private val seenKey = stringPreferencesKey("discovery_seen_uris")
    private val discoveryDoneKey = stringPreferencesKey("discovery_done")

    val discoverySeen: Flow<Set<String>> = context.dataStore.data.map {
        it[seenKey]?.split("\n")?.filter { v -> v.isNotBlank() }?.toSet() ?: emptySet()
    }
    val discoveryDone: Flow<Boolean> = context.dataStore.data.map { it[discoveryDoneKey] == "1" }

    suspend fun addDiscoverySeen(uris: Collection<String>) {
        context.dataStore.edit { prefs ->
            val current = prefs[seenKey]?.split("\n")?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()
            current += uris
            prefs[seenKey] = current.joinToString("\n")
            prefs[discoveryDoneKey] = "1"
        }
    }

    private val onboardingDoneKey = booleanPreferencesKey("onboarding_done")

    /** True once the first-launch permission onboarding has been completed (or skipped). */
    val onboardingDone: Flow<Boolean> = context.dataStore.data.map { it[onboardingDoneKey] ?: false }

    suspend fun setOnboardingDone(value: Boolean) {
        context.dataStore.edit { it[onboardingDoneKey] = value }
    }

    suspend fun setLibraryFolderUri(value: String?) {
        context.dataStore.edit { prefs ->
            if (value == null) prefs.remove(folderKey) else prefs[folderKey] = value
        }
    }
}
