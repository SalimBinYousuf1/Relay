package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.relayDataStore: DataStore<Preferences> by preferencesDataStore(name = "relay_prefs")

class ThemePreferences(private val context: Context) {
    private val themeKey = stringPreferencesKey("theme_mode")

    val themeModeFlow: Flow<String> = context.relayDataStore.data.map { prefs ->
        val raw = prefs[themeKey] ?: "system"
        if (raw in listOf("system", "light", "dark")) raw else "system"
    }

    suspend fun setThemeMode(mode: String) {
        val safeMode = if (mode in listOf("system", "light", "dark")) mode else "system"
        context.relayDataStore.edit { prefs ->
            prefs[themeKey] = safeMode
        }
    }
}
