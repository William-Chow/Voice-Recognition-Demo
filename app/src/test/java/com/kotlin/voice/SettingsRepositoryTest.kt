package com.kotlin.voice

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Backed by a throwaway DataStore file, so nothing here touches real app storage. */
class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storeScope: CoroutineScope
    private lateinit var store: DataStore<Preferences>
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        store = PreferenceDataStoreFactory.create(scope = storeScope) {
            File(tempFolder.root, "test.preferences_pb")
        }
        repository = SettingsRepository(store)
    }

    @After
    fun tearDown() {
        storeScope.cancel()
    }

    @Test
    fun `engine defaults to Google before anything is stored`() = runTest {
        assertEquals(SearchEngine.GOOGLE, repository.settings.first().engine)
    }

    @Test
    fun `engine round-trips through storage`() = runTest {
        repository.setEngine(SearchEngine.DUCKDUCKGO)
        assertEquals(SearchEngine.DUCKDUCKGO, repository.settings.first().engine)
    }

    @Test
    fun `an engine removed from a future build falls back to Google`() = runTest {
        store.edit { it[stringPreferencesKey("search_engine")] = "ALTAVISTA" }
        assertEquals(SearchEngine.GOOGLE, repository.settings.first().engine)
    }

    @Test
    fun `speech language is unset until the user picks one`() = runTest {
        assertNull(repository.settings.first().languageTag)
    }

    @Test
    fun `speech language round-trips through storage`() = runTest {
        repository.setLanguageTag("zh-CN")
        assertEquals("zh-CN", repository.settings.first().languageTag)
    }

    @Test
    fun `choosing follow-app-language clears the stored tag`() = runTest {
        repository.setLanguageTag("zh-CN")
        repository.setLanguageTag(null)
        assertNull(repository.settings.first().languageTag)
    }

    @Test
    fun `a blank stored tag reads back as follow-app-language`() = runTest {
        repository.setLanguageTag("   ")
        assertNull(repository.settings.first().languageTag)
    }

    @Test
    fun `theme mode round-trips through storage`() = runTest {
        repository.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, repository.settings.first().themeMode)
    }

    @Test
    fun `a theme removed from a future build falls back to system`() = runTest {
        store.edit { it[stringPreferencesKey("theme_mode")] = "SEPIA" }
        assertEquals(ThemeMode.SYSTEM, repository.settings.first().themeMode)
    }

    @Test
    fun `dynamic colour defaults on and round-trips`() = runTest {
        assertEquals(true, repository.settings.first().dynamicColor)
        repository.setDynamicColor(false)
        assertEquals(false, repository.settings.first().dynamicColor)
    }

    @Test
    fun `picking languages keeps the most recent four, newest first, without repeats`() = runTest {
        listOf("en-US", "ms-MY", "zh-CN", "ms-MY", "id-ID", "es-ES").forEach { repository.setLanguageTag(it) }
        assertEquals(listOf("es-ES", "id-ID", "ms-MY", "zh-CN"), repository.settings.first().recentLanguages)
    }

    @Test
    fun `following the app language keeps the recent list`() = runTest {
        repository.setLanguageTag("ms-MY")
        repository.setLanguageTag("en-MY")
        repository.setLanguageTag(null)
        assertEquals(listOf("en-MY", "ms-MY"), repository.settings.first().recentLanguages)
    }

    @Test
    fun `spoken punctuation and keep-screen-on default on and round-trip`() = runTest {
        val defaults = repository.settings.first()
        assertTrue(defaults.spokenPunctuation)
        assertTrue(defaults.keepScreenOn)

        repository.setSpokenPunctuation(false)
        repository.setKeepScreenOn(false)

        val stored = repository.settings.first()
        assertFalse(stored.spokenPunctuation)
        assertFalse(stored.keepScreenOn)
    }

    @Test
    fun `the 6_x search history is deleted and nothing else is touched`() = runTest {
        store.edit { it[stringPreferencesKey("recent_searches")] = "private search\nanother" }
        repository.setEngine(SearchEngine.BING)

        repository.clearLegacySearchHistory()

        val prefs = store.data.first()
        assertNull(prefs[stringPreferencesKey("recent_searches")])
        assertEquals(SearchEngine.BING, repository.settings.first().engine)
    }
}
