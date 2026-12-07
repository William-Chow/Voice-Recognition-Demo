package com.kotlin.voice

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// The file keeps its 6.x name so people updating keep their theme, language and search engine.
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "voice_search")

/** How the app picks between the light and dark palettes. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Everything the user can configure, delivered as one value so the UI applies a consistent set
 * rather than reacting to several independent flows arriving in an arbitrary order.
 */
data class VoiceSettings(
    /** Where "Search the web" sends a note's text. */
    val engine: SearchEngine = SearchEngine.GOOGLE,
    /** BCP-47 tag for recognition, or null to follow the app's own language. */
    val languageTag: String? = null,
    /** Speech languages picked before, most recent first, for one-tap switching. */
    val recentLanguages: List<String> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    /** Say "comma", "period", "new line"… and get the symbol. */
    val spokenPunctuation: Boolean = true,
    /** Keep the screen awake while dictating, so a long dictation isn't cut off by the screen timeout. */
    val keepScreenOn: Boolean = true,
) {
    companion object {
        const val MAX_RECENT_LANGUAGES = 4
    }
}

class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.dataStore)

    val settings: Flow<VoiceSettings> = dataStore.data.map { prefs ->
        VoiceSettings(
            // An engine or theme dropped in a later release must not brick the app, so an
            // unrecognised stored name falls back to the default rather than throwing.
            engine = prefs[ENGINE_KEY]
                ?.let { stored -> SearchEngine.entries.firstOrNull { it.name == stored } }
                ?: SearchEngine.GOOGLE,
            languageTag = prefs[LANGUAGE_KEY]?.takeIf { it.isNotBlank() },
            recentLanguages = prefs[RECENT_LANGUAGES_KEY].orEmpty()
                .split(SEPARATOR)
                .filter { it.isNotBlank() }
                .take(VoiceSettings.MAX_RECENT_LANGUAGES),
            themeMode = prefs[THEME_KEY]
                ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
                ?: ThemeMode.SYSTEM,
            dynamicColor = prefs[DYNAMIC_COLOR_KEY] ?: true,
            spokenPunctuation = prefs[SPOKEN_PUNCTUATION_KEY] ?: true,
            keepScreenOn = prefs[KEEP_SCREEN_ON_KEY] ?: true,
        )
    }

    /**
     * 6.x kept the last 20 voice searches here. Nothing shows them any more, so they are deleted
     * rather than left behind on the device.
     */
    suspend fun clearLegacySearchHistory() {
        dataStore.edit { prefs -> prefs.remove(LEGACY_HISTORY_KEY) }
    }

    suspend fun setEngine(engine: SearchEngine) {
        dataStore.edit { prefs -> prefs[ENGINE_KEY] = engine.name }
    }

    /** Stores the pick and moves it to the front of the recent list (null = follow the app). */
    suspend fun setLanguageTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag.isNullOrBlank()) {
                prefs.remove(LANGUAGE_KEY)
            } else {
                prefs[LANGUAGE_KEY] = tag
                val recent = prefs[RECENT_LANGUAGES_KEY].orEmpty().split(SEPARATOR).filter { it.isNotBlank() }
                prefs[RECENT_LANGUAGES_KEY] = (listOf(tag) + recent.filter { it != tag })
                    .take(VoiceSettings.MAX_RECENT_LANGUAGES)
                    .joinToString(SEPARATOR)
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs -> prefs[THEME_KEY] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[DYNAMIC_COLOR_KEY] = enabled }
    }

    suspend fun setSpokenPunctuation(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[SPOKEN_PUNCTUATION_KEY] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEEP_SCREEN_ON_KEY] = enabled }
    }

    private companion object {
        const val SEPARATOR = "\n"
        val ENGINE_KEY = stringPreferencesKey("search_engine")
        val LANGUAGE_KEY = stringPreferencesKey("speech_language")
        val RECENT_LANGUAGES_KEY = stringPreferencesKey("recent_speech_languages")
        val THEME_KEY = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR_KEY = booleanPreferencesKey("dynamic_color")
        val SPOKEN_PUNCTUATION_KEY = booleanPreferencesKey("spoken_punctuation")
        val KEEP_SCREEN_ON_KEY = booleanPreferencesKey("keep_screen_on")
        val LEGACY_HISTORY_KEY = stringPreferencesKey("recent_searches")
    }
}
