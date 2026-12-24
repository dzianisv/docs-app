package com.dzianisv.docsapp.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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

    // ---------------- v0.1.7: last scan result + upgrade purge ----------------

    private val lastScanCountKey = intPreferencesKey("last_scan_count")
    private val purgedPhotosKey = intPreferencesKey("purged_photos_count")
    private val purgeDoneKey = booleanPreferencesKey("purge_v017_done")

    /** Documents found by the most recent scan; -1 = never scanned. */
    val lastScanCount: Flow<Int> = context.dataStore.data.map { it[lastScanCountKey] ?: -1 }

    /** How many indexed photos the one-time v0.1.7 purge removed (0 = none). */
    val purgedPhotosCount: Flow<Int> = context.dataStore.data.map { it[purgedPhotosKey] ?: 0 }

    /** True once the v0.1.7 upgrade purge has run (even if it removed 0). */
    val purgeDone: Flow<Boolean> = context.dataStore.data.map { it[purgeDoneKey] ?: false }

    suspend fun setLastScanCount(value: Int) {
        context.dataStore.edit { it[lastScanCountKey] = value }
    }

    suspend fun setPurgeResult(removedCount: Int) {
        context.dataStore.edit { prefs ->
            prefs[purgedPhotosKey] = removedCount
            prefs[purgeDoneKey] = true
        }
    }

    // ---------------- v0.1.10: plain-text purge ----------------

    private val purgedTextKey = intPreferencesKey("purged_text_count")
    private val purgeTextDoneKey = booleanPreferencesKey("purge_v0110_done")

    /** How many indexed .txt/.csv files the one-time v0.1.10 purge removed (0 = none). */
    val purgedTextCount: Flow<Int> = context.dataStore.data.map { it[purgedTextKey] ?: 0 }

    /** True once the v0.1.10 plain-text purge has run (even if it removed 0). */
    val purgeTextDone: Flow<Boolean> = context.dataStore.data.map { it[purgeTextDoneKey] ?: false }

    suspend fun setTextPurgeResult(removedCount: Int) {
        context.dataStore.edit { prefs ->
            prefs[purgedTextKey] = removedCount
            prefs[purgeTextDoneKey] = true
        }
    }
}
