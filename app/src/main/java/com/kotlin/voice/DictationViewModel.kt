package com.kotlin.voice

import android.app.Application
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.annotation.StringRes
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kotlin.voice.dictation.AndroidSpeechEngine
import com.kotlin.voice.dictation.SpeechEngine
import com.kotlin.voice.dictation.TextAssembly
import com.kotlin.voice.notes.Note
import com.kotlin.voice.notes.NotesRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The note open in the editor. Its text lives here (not only in storage) while it is edited. */
data class EditorState(
    val noteId: Long,
    val createdAt: Long,
    val value: TextFieldValue,
    /** Start dictating as soon as the editor shows (a new note from the big button or the shortcut). */
    val autoStart: Boolean = false,
)

/** Immutable UI state for the whole app: the note list, and the editor when a note is open. */
data class VoiceUiState(
    val notes: List<Note> = emptyList(),
    val notesLoaded: Boolean = false,
    val searchQuery: String = "",
    val editor: EditorState? = null,
    /** True for the whole dictation, across the recognizer's own stops and restarts. */
    val isListening: Boolean = false,
    /** What the recognizer is hearing right now, not yet part of the note. */
    val partialText: String = "",
    /** Languages the speech service reports; fewer than two means there is nothing to choose. */
    val languages: List<SpeechLanguage> = emptyList(),
    val settings: VoiceSettings = VoiceSettings(),
    /** False until stored settings arrive, so the UI never paints the wrong theme first. */
    val settingsLoaded: Boolean = false,
) {
    val visibleNotes: List<Note>
        get() {
            val query = searchQuery.trim()
            return if (query.isEmpty()) notes else notes.filter { it.text.contains(query, ignoreCase = true) }
        }
}

/** One-shot side effects the UI performs (they need an Activity). */
sealed interface VoiceEffect {
    data class OpenUrl(val url: String) : VoiceEffect
    data class ShowMessage(val message: String) : VoiceEffect
    /** Offers Undo; the note is already gone from storage. */
    data class NoteDeleted(val note: Note) : VoiceEffect
}

/**
 * Notes and non-stop dictation.
 *
 * Android's recognizer ends a session at the first pause. Dictation here is one session after
 * another for as long as the user wants it: each result is put into the note at the cursor and the
 * next session starts straight away, until the user taps stop, leaves the screen, or stays silent
 * for a while. Words heard but not yet final are never thrown away: they are committed when the
 * user stops and when an engine ends a session without a final result.
 */
class DictationViewModel @JvmOverloads constructor(
    app: Application,
    // @JvmOverloads keeps the single-argument constructor AndroidViewModelFactory looks for.
    private val settingsRepository: SettingsRepository = SettingsRepository(app),
    private val notesRepository: NotesRepository = NotesRepository(app),
    private val engine: SpeechEngine = AndroidSpeechEngine(app),
    private val clock: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(app), RecognitionListener {

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    private val _effects = Channel<VoiceEffect>(Channel.BUFFERED)
    val effects: Flow<VoiceEffect> = _effects.receiveAsFlow()

    // Audio level is high-frequency; kept off the main UI state so only the mic animation observes it.
    private val _rms = MutableStateFlow(0f)
    val rms: StateFlow<Float> = _rms.asStateFlow()

    /** The user wants to be dictating. Survives the recognizer's own stops; cleared by stop. */
    private var sessionActive = false
    private var preferOffline = false
    private var formatting = true
    private var silentSessions = 0
    private var failedStarts = 0
    private var restartJob: Job? = null
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            notesRepository.notes.collect { list ->
                _uiState.update { it.copy(notes = list, notesLoaded = true) }
            }
        }
        viewModelScope.launch { settingsRepository.clearLegacySearchHistory() }
        viewModelScope.launch {
            settingsRepository.settings.collect { stored ->
                _uiState.update { it.copy(settings = stored, settingsLoaded = true) }
            }
        }
        viewModelScope.launch {
            val languages = SpeechLanguages.query(getApplication())
            _uiState.update { it.copy(languages = languages) }
        }
    }

    // region Notes and navigation

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    /** Opens an empty note; with [startDictation] the editor starts listening as soon as it shows. */
    fun openNewNote(startDictation: Boolean) {
        if (_uiState.value.editor != null) closeEditor()
        viewModelScope.launch {
            val now = clock()
            val id = notesRepository.newId(now)
            _uiState.update {
                it.copy(editor = EditorState(id, now, TextFieldValue(""), autoStart = startDictation))
            }
        }
    }

    fun openNote(id: Long) {
        val note = _uiState.value.notes.firstOrNull { it.id == id } ?: return
        _uiState.update {
            it.copy(
                editor = EditorState(
                    noteId = note.id,
                    createdAt = note.createdAt,
                    value = TextFieldValue(note.text, TextRange(note.text.length)),
                )
            )
        }
    }

    fun consumeAutoStart() {
        _uiState.update { state -> state.copy(editor = state.editor?.copy(autoStart = false)) }
    }

    /** Back from the editor: whatever was heard is kept, the note saved (or dropped if empty). */
    fun closeEditor() {
        endSession(message = null, persist = false)
        val snapshot = _uiState.value.editor ?: return
        _uiState.update { it.copy(editor = null) }
        persistNow(snapshot)
    }

    fun deleteOpenNote() {
        val snapshot = _uiState.value.editor ?: return
        // Close first, so stopping the dictation has no editor to save into.
        _uiState.update { it.copy(editor = null) }
        saveJob?.cancel()
        endSession(message = null, persist = false)
        viewModelScope.launch {
            notesRepository.delete(snapshot.noteId)
            if (snapshot.value.text.isNotBlank()) {
                emit(VoiceEffect.NoteDeleted(Note(snapshot.noteId, snapshot.value.text, snapshot.createdAt, clock())))
            }
        }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch {
            val note = notesRepository.get(id) ?: return@launch
            notesRepository.delete(id)
            emit(VoiceEffect.NoteDeleted(note))
        }
    }

    fun restoreNote(note: Note) {
        viewModelScope.launch { notesRepository.upsert(note) }
    }

    /** Typing, or moving the cursor, in the editor. */
    fun onEditorValueChange(value: TextFieldValue) {
        val editor = _uiState.value.editor ?: return
        val textChanged = value.text != editor.value.text
        _uiState.update { it.copy(editor = editor.copy(value = value)) }
        if (textChanged) scheduleSave()
    }

    /** Searches the selected words, or the whole note when nothing is selected. */
    fun searchWeb() {
        val state = _uiState.value
        val value = state.editor?.value ?: return
        val selected = if (value.selection.collapsed) "" else value.text.substring(value.selection.min, value.selection.max)
        val query = selected.ifBlank { value.text }.trim().take(MAX_QUERY_CHARS)
        if (query.isEmpty()) return
        emit(VoiceEffect.OpenUrl(state.settings.engine.urlFor(query)))
    }

    // endregion

    // region Dictation

    fun startListening() {
        if (_uiState.value.editor == null) return
        val context = getApplication<Application>()
        if (!engine.isAvailable()) {
            emit(VoiceEffect.ShowMessage(context.getString(R.string.speech_not_supported)))
            return
        }
        restartJob?.cancel()
        sessionActive = true
        preferOffline = false
        formatting = true
        silentSessions = 0
        failedStarts = 0
        _rms.value = 0f
        _uiState.update { it.copy(isListening = true, partialText = "") }
        startSession()
    }

    /** The stop button. Words already heard are kept. */
    fun stopListening() {
        endSession(message = null)
    }

    private fun startSession() {
        engine.start(this, activeLanguageTag(), preferOffline, formatting)
    }

    private fun scheduleRestart(delayMs: Long) {
        restartJob?.cancel()
        restartJob = viewModelScope.launch {
            delay(delayMs)
            if (sessionActive) startSession()
        }
    }

    /**
     * Ends dictation for good (until the user taps the mic again), keeping what was heard. With
     * [persist] the open note is written straight away rather than after the save delay.
     */
    private fun endSession(@StringRes message: Int?, persist: Boolean = true) {
        val wasListening = sessionActive || _uiState.value.isListening
        sessionActive = false
        restartJob?.cancel()
        if (!wasListening) return
        commitPartial()
        engine.cancel()
        _rms.value = 0f
        _uiState.update { it.copy(isListening = false, partialText = "") }
        message?.let { emit(VoiceEffect.ShowMessage(getApplication<Application>().getString(it))) }
        if (persist) _uiState.value.editor?.let(::persistNow)
    }

    /** The language to transcribe in: the user's explicit pick, else the app's own language. */
    private fun activeLanguageTag(): String =
        _uiState.value.settings.languageTag ?: SpeechLanguages.appLanguageTag()

    /** Puts recognised words into the note at the cursor (replacing a selection, like typing). */
    private fun insertDictated(raw: String) {
        val editor = _uiState.value.editor ?: return
        val language = activeLanguageTag()
        val chunk = TextAssembly.format(raw, language, _uiState.value.settings.spokenPunctuation)
        if (chunk.isEmpty()) return
        val value = editor.value
        val inserted = TextAssembly.insert(value.text, value.selection.start, value.selection.end, chunk, language)
        _uiState.update {
            it.copy(editor = editor.copy(value = TextFieldValue(inserted.text, TextRange(inserted.cursor))))
        }
        scheduleSave()
    }

    /** Keeps words that were heard but never confirmed by a final result. */
    private fun commitPartial(): Boolean {
        val partial = _uiState.value.partialText
        _uiState.update { it.copy(partialText = "") }
        if (partial.isBlank()) return false
        insertDictated(partial)
        return true
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    override fun onRmsChanged(rmsdB: Float) {
        if (sessionActive) _rms.value = rmsdB
    }

    override fun onEndOfSpeech() {
        _rms.value = 0f
    }

    override fun onPartialResults(partialResults: Bundle?) {
        if (!sessionActive) return
        val text = firstResult(partialResults) ?: return
        failedStarts = 0
        _uiState.update { it.copy(partialText = text) }
    }

    override fun onResults(results: Bundle?) {
        _rms.value = 0f
        // A late result from a session the user already stopped: its words were committed then.
        if (!sessionActive) return
        val text = firstResult(results).orEmpty()
        _uiState.update { it.copy(partialText = "") }
        if (text.isNotBlank()) {
            insertDictated(text)
            silentSessions = 0
            failedStarts = 0
        }
        scheduleRestart(RESTART_DELAY_MS)
    }

    override fun onError(error: Int) {
        _rms.value = 0f
        if (!sessionActive) {
            // The tail of a session the user stopped (often ERROR_CLIENT): nothing to report.
            _uiState.update { it.copy(isListening = false, partialText = "") }
            return
        }
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                // A pause. Some engines end here without a final result for words already shown.
                if (commitPartial()) silentSessions = 0 else silentSessions++
                if (silentSessions >= MAX_SILENT_SESSIONS) {
                    endSession(R.string.dictation_paused)
                } else {
                    scheduleRestart(RESTART_DELAY_MS)
                }
            }
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> {
                commitPartial()
                if (!preferOffline) {
                    // No connection: carry on with the on-device model for the rest of this dictation.
                    preferOffline = true
                    scheduleRestart(RESTART_DELAY_MS)
                } else {
                    endSession(R.string.speech_offline_unavailable)
                }
            }
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> {
                // Usually a restart that came too soon. A fresh recognizer and a short wait fix it.
                commitPartial()
                failedStarts++
                if (failedStarts > MAX_FAILED_STARTS) {
                    endSession(R.string.speech_error)
                } else {
                    engine.reset()
                    scheduleRestart(RETRY_DELAY_MS * failedStarts)
                }
            }
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                commitPartial()
                if (formatting) {
                    // Some engines refuse formatting for a language they can still transcribe.
                    formatting = false
                    scheduleRestart(RESTART_DELAY_MS)
                } else {
                    // Only the user can fix this, by picking another language, so say so.
                    endSession(R.string.speech_language_unavailable)
                }
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> endSession(R.string.permission_denied)
            else -> endSession(R.string.speech_error)
        }
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    // endregion

    // region Saving

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            _uiState.value.editor?.let { persist(it) }
        }
    }

    private fun persistNow(editor: EditorState) {
        saveJob?.cancel()
        viewModelScope.launch { persist(editor) }
    }

    /** Writes the editor's text; an emptied note is removed rather than kept as a blank row. */
    private suspend fun persist(editor: EditorState) = withContext(NonCancellable) {
        val text = editor.value.text
        val stored = notesRepository.get(editor.noteId)
        when {
            text.isBlank() -> if (stored != null) notesRepository.delete(editor.noteId)
            stored?.text == text -> Unit
            else -> notesRepository.upsert(Note(editor.noteId, text, editor.createdAt, clock()))
        }
    }

    // endregion

    // region Settings

    fun onLanguageSelected(tag: String?) {
        updateSettings({ settings ->
            val recent = if (tag == null) {
                settings.recentLanguages
            } else {
                (listOf(tag) + settings.recentLanguages.filter { it != tag }).take(VoiceSettings.MAX_RECENT_LANGUAGES)
            }
            settings.copy(languageTag = tag, recentLanguages = recent)
        }) { settingsRepository.setLanguageTag(tag) }
        if (sessionActive) {
            // Switch mid-dictation: keep what was heard, carry on in the new language.
            engine.cancel()
            commitPartial()
            formatting = true
            scheduleRestart(RESTART_DELAY_MS)
        }
    }

    fun onEngineSelected(engine: SearchEngine) {
        updateSettings({ it.copy(engine = engine) }) { settingsRepository.setEngine(engine) }
    }

    fun onThemeModeSelected(mode: ThemeMode) {
        updateSettings({ it.copy(themeMode = mode) }) { settingsRepository.setThemeMode(mode) }
    }

    fun onDynamicColorChanged(enabled: Boolean) {
        updateSettings({ it.copy(dynamicColor = enabled) }) { settingsRepository.setDynamicColor(enabled) }
    }

    fun onSpokenPunctuationChanged(enabled: Boolean) {
        updateSettings({ it.copy(spokenPunctuation = enabled) }) { settingsRepository.setSpokenPunctuation(enabled) }
    }

    fun onKeepScreenOnChanged(enabled: Boolean) {
        updateSettings({ it.copy(keepScreenOn = enabled) }) { settingsRepository.setKeepScreenOn(enabled) }
    }

    /** Applies the change to state at once so controls react, then persists it. */
    private inline fun updateSettings(
        crossinline transform: (VoiceSettings) -> VoiceSettings,
        crossinline persist: suspend () -> Unit,
    ) {
        _uiState.update { it.copy(settings = transform(it.settings)) }
        viewModelScope.launch { persist() }
    }

    // endregion

    /** The app left the foreground: stop capturing audio and make sure the note is on disk. */
    fun onStop() {
        if (sessionActive || _uiState.value.isListening) {
            endSession(message = null)
        } else {
            _uiState.value.editor?.let(::persistNow)
        }
    }

    fun onPermissionDenied() {
        emit(VoiceEffect.ShowMessage(getApplication<Application>().getString(R.string.permission_denied)))
    }

    private fun emit(effect: VoiceEffect) {
        _effects.trySend(effect)
    }

    override fun onCleared() {
        sessionActive = false
        restartJob?.cancel()
        engine.reset()
    }

    internal companion object {
        /** Long enough for the engine to release the microphone, short enough not to lose words. */
        const val RESTART_DELAY_MS = 150L
        const val RETRY_DELAY_MS = 400L
        const val MAX_FAILED_STARTS = 3
        /** Back-to-back sessions with nothing heard before dictation pauses itself (≈ 30–60 s). */
        const val MAX_SILENT_SESSIONS = 6
        const val SAVE_DEBOUNCE_MS = 800L
        const val MAX_QUERY_CHARS = 300
    }
}
