package com.kotlin.voice

import android.app.Application
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.kotlin.voice.dictation.SpeechEngine
import com.kotlin.voice.notes.Note
import com.kotlin.voice.notes.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Swaps Dispatchers.Main for a test dispatcher so viewModelScope runs on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = StandardTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** Stands in for the device recognizer: records what dictation asked of it. */
private class FakeSpeechEngine : SpeechEngine {
    var available = true
    var starts = 0
    var cancels = 0
    var resets = 0
    var lastLanguage: String? = null
    var lastPreferOffline = false
    var lastFormatting = false

    override fun isAvailable() = available

    override fun start(listener: RecognitionListener, languageTag: String, preferOffline: Boolean, formatting: Boolean) {
        starts++
        lastLanguage = languageTag
        lastPreferOffline = preferOffline
        lastFormatting = formatting
    }

    override fun cancel() {
        cancels++
    }

    override fun reset() {
        resets++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DictationViewModelTest {

    @get:Rule(order = 0)
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule(order = 1)
    val tempFolder = TemporaryFolder()

    private lateinit var storeScope: CoroutineScope
    private lateinit var settings: SettingsRepository
    private lateinit var notes: NotesRepository
    private val engine = FakeSpeechEngine()
    private var now = 1_000_000L

    @Before
    fun setUp() {
        // Storage shares the test scheduler, so advanceUntilIdle() also drains its writes.
        val unconfined = UnconfinedTestDispatcher(mainDispatcherRule.dispatcher.scheduler)
        storeScope = CoroutineScope(unconfined + Job())
        val store = PreferenceDataStoreFactory.create(scope = storeScope) {
            File(tempFolder.root, "vm.preferences_pb")
        }
        settings = SettingsRepository(store)
        notes = NotesRepository(File(tempFolder.root, "notes.json"), unconfined)
    }

    @After
    fun tearDown() {
        storeScope.cancel()
    }

    // region Dictation

    @Test
    fun `what is heard goes into the note and dictation carries on after a pause`() = runTest {
        val viewModel = dictating()

        viewModel.onResults(resultsOf("buy milk"))
        assertEquals("Buy milk", editorText(viewModel))
        assertTrue("still listening across the pause", viewModel.uiState.value.isListening)

        advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        assertEquals("a new session starts by itself", 2, engine.starts)

        viewModel.onResults(resultsOf("and bread"))
        assertEquals("Buy milk and bread", editorText(viewModel))
    }

    @Test
    fun `stopping keeps the words that were heard but not yet final`() = runTest {
        val viewModel = dictating()
        viewModel.onPartialResults(resultsOf("call mum tonight"))

        viewModel.stopListening()

        assertEquals("Call mum tonight", editorText(viewModel))
        assertFalse(viewModel.uiState.value.isListening)
        assertEquals("", viewModel.uiState.value.partialText)
    }

    @Test
    fun `a result arriving after stop is not added twice`() = runTest {
        val viewModel = dictating()
        viewModel.onPartialResults(resultsOf("hello"))
        viewModel.stopListening()

        viewModel.onResults(resultsOf("hello"))
        advanceUntilIdle()

        assertEquals("Hello", editorText(viewModel))
        assertEquals(1, engine.starts)
    }

    @Test
    fun `a pause that ends without a final result keeps the words on screen`() = runTest {
        val viewModel = dictating()
        viewModel.onPartialResults(resultsOf("remember the keys"))

        viewModel.onError(SpeechRecognizer.ERROR_NO_MATCH)

        assertEquals("Remember the keys", editorText(viewModel))
        assertTrue(viewModel.uiState.value.isListening)
    }

    @Test
    fun `a long silence pauses dictation and says so`() = runTest {
        val viewModel = dictating()
        val effects = collectEffects(viewModel)

        repeat(DictationViewModel.MAX_SILENT_SESSIONS) {
            viewModel.onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        }

        assertFalse(viewModel.uiState.value.isListening)
        assertEquals(DictationViewModel.MAX_SILENT_SESSIONS, engine.starts)
        assertTrue(effects.single() is VoiceEffect.ShowMessage)
    }

    @Test
    fun `speech resets the silence count`() = runTest {
        val viewModel = dictating()
        repeat(DictationViewModel.MAX_SILENT_SESSIONS - 1) {
            viewModel.onError(SpeechRecognizer.ERROR_NO_MATCH)
            advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        }
        viewModel.onResults(resultsOf("still here"))
        advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        viewModel.onError(SpeechRecognizer.ERROR_NO_MATCH)

        assertTrue(viewModel.uiState.value.isListening)
    }

    @Test
    fun `no connection switches to on-device recognition, then reports`() = runTest {
        val viewModel = dictating()
        val effects = collectEffects(viewModel)

        viewModel.onError(SpeechRecognizer.ERROR_NETWORK)
        advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        assertEquals(2, engine.starts)
        assertTrue(engine.lastPreferOffline)
        assertTrue(effects.isEmpty())

        viewModel.onError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
        runCurrent()
        assertFalse(viewModel.uiState.value.isListening)
        assertEquals(1, effects.size)
    }

    @Test
    fun `a busy recognizer is recreated and retried, then given up on`() = runTest {
        val viewModel = dictating()
        val effects = collectEffects(viewModel)

        repeat(DictationViewModel.MAX_FAILED_STARTS) { attempt ->
            viewModel.onError(SpeechRecognizer.ERROR_CLIENT)
            advanceTimeBy(DictationViewModel.RETRY_DELAY_MS * (attempt + 1) + 1)
        }
        assertEquals(DictationViewModel.MAX_FAILED_STARTS, engine.resets)
        assertEquals(1 + DictationViewModel.MAX_FAILED_STARTS, engine.starts)
        assertTrue(effects.isEmpty())

        viewModel.onError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        runCurrent()
        assertFalse(viewModel.uiState.value.isListening)
        assertEquals(1, effects.size)
    }

    @Test
    fun `an engine that refuses formatting gets a second try without it`() = runTest {
        val viewModel = dictating()
        val effects = collectEffects(viewModel)
        assertTrue(engine.lastFormatting)

        viewModel.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)
        assertFalse(engine.lastFormatting)
        assertTrue(viewModel.uiState.value.isListening)

        viewModel.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        runCurrent()
        assertFalse(viewModel.uiState.value.isListening)
        assertEquals(1, effects.size)
    }

    @Test
    fun `errors from a stopped session are silent`() = runTest {
        val viewModel = dictating()
        val effects = collectEffects(viewModel)
        viewModel.stopListening()

        viewModel.onError(SpeechRecognizer.ERROR_CLIENT)
        advanceUntilIdle()

        assertTrue(effects.isEmpty())
        assertEquals(1, engine.starts)
    }

    @Test
    fun `no recognizer on the device means a message and no session`() = runTest {
        val viewModel = createViewModel()
        openNew(viewModel)
        engine.available = false
        val effects = collectEffects(viewModel)

        viewModel.startListening()

        assertEquals(0, engine.starts)
        assertFalse(viewModel.uiState.value.isListening)
        assertEquals(1, effects.size)
    }

    @Test
    fun `switching language mid-dictation keeps the words and carries on in the new one`() = runTest {
        val viewModel = dictating()
        viewModel.onPartialResults(resultsOf("selamat pagi"))

        viewModel.onLanguageSelected("ms-MY")
        advanceTimeBy(DictationViewModel.RESTART_DELAY_MS + 1)

        assertEquals("Selamat pagi", editorText(viewModel))
        assertEquals("ms-MY", engine.lastLanguage)
        assertEquals(listOf("ms-MY", "en-US"), viewModel.uiState.value.settings.recentLanguages)
        assertTrue(viewModel.uiState.value.isListening)
    }

    @Test
    fun `dictated words go in at the cursor`() = runTest {
        val viewModel = createViewModel()
        openNew(viewModel)
        viewModel.onEditorValueChange(TextFieldValue("Buy bread", TextRange(4)))
        startDictating(viewModel)

        viewModel.onResults(resultsOf("milk and"))

        assertEquals("Buy milk and bread", editorText(viewModel))
    }

    @Test
    fun `leaving the app stops listening and saves the note`() = runTest {
        val viewModel = dictating()
        viewModel.onPartialResults(resultsOf("half a thought"))

        viewModel.onStop()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isListening)
        assertEquals("Half a thought", notes.notes.first().single().text)
    }

    // endregion

    // region Notes

    @Test
    fun `a note is saved shortly after it changes`() = runTest {
        val viewModel = createViewModel()
        openNew(viewModel)

        viewModel.onEditorValueChange(TextFieldValue("Typed note"))
        advanceTimeBy(DictationViewModel.SAVE_DEBOUNCE_MS - 100)
        assertTrue("not before the delay", notes.notes.first().isEmpty())

        advanceUntilIdle()
        val stored = notes.notes.first().single()
        assertEquals("Typed note", stored.text)
        assertEquals("Typed note", viewModel.uiState.value.notes.single().text)
    }

    @Test
    fun `closing a note saves it at once and an empty note is not kept`() = runTest {
        val viewModel = createViewModel()
        openNew(viewModel)
        viewModel.onEditorValueChange(TextFieldValue("Keep me"))
        viewModel.closeEditor()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.editor)
        assertEquals(listOf("Keep me"), notes.notes.first().map { it.text })

        openNew(viewModel)
        viewModel.closeEditor()
        advanceUntilIdle()
        assertEquals(1, notes.notes.first().size)
    }

    @Test
    fun `emptying a stored note removes it`() = runTest {
        notes.upsert(Note(5, "Old", 1, 1))
        val viewModel = createViewModel()
        viewModel.openNote(5)

        viewModel.onEditorValueChange(TextFieldValue(""))
        viewModel.closeEditor()
        advanceUntilIdle()

        assertTrue(notes.notes.first().isEmpty())
    }

    @Test
    fun `editing keeps the creation time and moves the note to the top`() = runTest {
        notes.upsert(Note(1, "First", createdAt = 10, updatedAt = 10))
        notes.upsert(Note(2, "Second", createdAt = 20, updatedAt = 20))
        val viewModel = createViewModel()

        viewModel.openNote(1)
        viewModel.onEditorValueChange(TextFieldValue("First, edited"))
        viewModel.closeEditor()
        advanceUntilIdle()

        val stored = notes.notes.first()
        assertEquals(listOf(1L, 2L), stored.map { it.id })
        assertEquals(10L, stored.first().createdAt)
        assertEquals(now, stored.first().updatedAt)
    }

    @Test
    fun `deleting the open note offers undo, and undo restores it`() = runTest {
        val viewModel = createViewModel()
        openNew(viewModel)
        viewModel.onEditorValueChange(TextFieldValue("Oops"))
        advanceUntilIdle()
        val effects = collectEffects(viewModel)

        viewModel.deleteOpenNote()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.editor)
        assertTrue(notes.notes.first().isEmpty())

        val deleted = effects.single() as VoiceEffect.NoteDeleted
        viewModel.restoreNote(deleted.note)
        advanceUntilIdle()
        assertEquals("Oops", notes.notes.first().single().text)
    }

    @Test
    fun `deleting while dictating does not bring the note back`() = runTest {
        val viewModel = dictating()
        viewModel.onResults(resultsOf("secret"))
        viewModel.onPartialResults(resultsOf("more"))

        viewModel.deleteOpenNote()
        advanceUntilIdle()

        assertTrue(notes.notes.first().isEmpty())
        assertFalse(viewModel.uiState.value.isListening)
    }

    @Test
    fun `search filters notes by their text, ignoring case`() = runTest {
        notes.upsert(Note(1, "Shopping: Rice and eggs", 1, 1))
        notes.upsert(Note(2, "Meeting notes", 2, 2))
        val viewModel = createViewModel()

        viewModel.onSearchQueryChange("  RICE ")

        assertEquals(listOf(1L), viewModel.uiState.value.visibleNotes.map { it.id })
        viewModel.onSearchQueryChange("")
        assertEquals(2, viewModel.uiState.value.visibleNotes.size)
    }

    @Test
    fun `search the web uses the selection, else the whole note, with the chosen engine`() = runTest {
        val viewModel = createViewModel()
        viewModel.onEngineSelected(SearchEngine.DUCKDUCKGO)
        openNew(viewModel)
        val effects = collectEffects(viewModel)

        viewModel.onEditorValueChange(TextFieldValue("nasi lemak near me", TextRange(0, 10)))
        viewModel.searchWeb()
        viewModel.onEditorValueChange(TextFieldValue("nasi lemak near me", TextRange(3)))
        viewModel.searchWeb()

        val urls = effects.map { (it as VoiceEffect.OpenUrl).url }
        assertEquals(SearchEngine.DUCKDUCKGO.urlFor("nasi lemak"), urls[0])
        assertEquals(SearchEngine.DUCKDUCKGO.urlFor("nasi lemak near me"), urls[1])
    }

    @Test
    fun `a new note from the dictate button asks the editor to start listening`() = runTest {
        val viewModel = createViewModel()

        viewModel.openNewNote(startDictation = true)
        advanceUntilIdle()
        val editor = viewModel.uiState.value.editor
        assertNotNull(editor)
        assertTrue(editor!!.autoStart)

        viewModel.consumeAutoStart()
        assertFalse(viewModel.uiState.value.editor!!.autoStart)
    }

    // endregion

    // region Settings

    @Test
    fun `settings persist`() = runTest {
        val viewModel = createViewModel()

        viewModel.onThemeModeSelected(ThemeMode.DARK)
        viewModel.onDynamicColorChanged(false)
        viewModel.onSpokenPunctuationChanged(false)
        viewModel.onKeepScreenOnChanged(false)
        advanceUntilIdle()

        val stored = settings.settings.first()
        assertEquals(ThemeMode.DARK, stored.themeMode)
        assertFalse(stored.dynamicColor)
        assertFalse(stored.spokenPunctuation)
        assertFalse(stored.keepScreenOn)
    }

    @Test
    fun `with spoken punctuation off the words are kept as said`() = runTest {
        val viewModel = createViewModel()
        viewModel.onSpokenPunctuationChanged(false)
        viewModel.onLanguageSelected("en-US")
        advanceUntilIdle()
        openNew(viewModel)
        startDictating(viewModel)

        viewModel.onResults(resultsOf("hello comma world"))

        assertEquals("Hello comma world", editorText(viewModel))
    }

    @Test
    fun `settings are not reported loaded until they arrive`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = DictationViewModel(app, settings, notes, engine) { now }

        assertFalse(viewModel.uiState.value.settingsLoaded)

        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.settingsLoaded)
        assertTrue(viewModel.uiState.value.notesLoaded)
    }

    // endregion

    private fun TestScope.createViewModel(): DictationViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = DictationViewModel(app, settings, notes, engine) { now }
        // Let the init collectors deliver their first stored values before the test acts.
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.openNew(viewModel: DictationViewModel) {
        viewModel.openNewNote(startDictation = false)
        advanceUntilIdle()
    }

    private fun TestScope.startDictating(viewModel: DictationViewModel) {
        viewModel.startListening()
        runCurrent()
    }

    /** A view model with an empty note open and dictation running, in English. */
    private fun TestScope.dictating(): DictationViewModel {
        val viewModel = createViewModel()
        viewModel.onLanguageSelected("en-US")
        advanceUntilIdle()
        openNew(viewModel)
        startDictating(viewModel)
        assertEquals(1, engine.starts)
        return viewModel
    }

    private fun editorText(viewModel: DictationViewModel): String =
        viewModel.uiState.value.editor?.value?.text.orEmpty()

    private fun TestScope.collectEffects(viewModel: DictationViewModel): List<VoiceEffect> {
        val effects = mutableListOf<VoiceEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.effects.collect { effects += it }
        }
        return effects
    }

    private fun resultsOf(vararg matches: String): Bundle = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, ArrayList(matches.toList()))
    }
}
