package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.QualityTier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pindrop_prefs")

data class UserPreferences(
    val defaultQuality: QualityTier = QualityTier.HIGH,
    val autoFetchSharedLinks: Boolean = true,
)

class UserPreferencesRepository(
    private val context: Context,
) {
    private object Keys {
        val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
        val AUTO_FETCH_SHARED = booleanPreferencesKey("auto_fetch_shared")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val tier = when (prefs[Keys.DEFAULT_QUALITY]) {
            QualityTier.MEDIUM.name -> QualityTier.MEDIUM
            else -> QualityTier.HIGH
        }
        UserPreferences(
            defaultQuality = tier,
            autoFetchSharedLinks = prefs[Keys.AUTO_FETCH_SHARED] ?: true,
        )
    }

    suspend fun setDefaultQuality(tier: QualityTier) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEFAULT_QUALITY] = tier.name
        }
    }

    suspend fun setAutoFetchSharedLinks(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_FETCH_SHARED] = enabled
        }
    }
}
