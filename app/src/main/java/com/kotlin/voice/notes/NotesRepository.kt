package com.kotlin.voice.notes

import android.content.Context
import android.util.Log
import androidx.core.util.AtomicFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One note. [text] is everything; the title shown in the list is just its first line. */
data class Note(
    val id: Long,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val title: String
        get() = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

    /** What follows the title, flattened to one line for the list preview. */
    val preview: String
        get() {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            return lines.drop(1).joinToString(" ")
        }
}

/**
 * The notes, kept in one JSON file in the app's private storage. A note app has to be boringly
 * reliable, so every write goes through [AtomicFile] (a crash mid-write leaves the old file intact)
 * and a file that cannot be parsed is set aside rather than overwritten.
 *
 * Volumes are small (a long dictation is a few KB), so the whole list is held in memory and
 * rewritten on change; that keeps search instant and the code obvious.
 */
class NotesRepository(
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    private val atomicFile = AtomicFile(file)
    private val mutex = Mutex()
    private val state = MutableStateFlow<List<Note>?>(null)

    /** Every note, most recently changed first. Reads the file on first collection. */
    val notes: Flow<List<Note>> = flow {
        ensureLoaded()
        emitAll(state.filterNotNull())
    }

    suspend fun get(id: Long): Note? {
        ensureLoaded()
        return state.value?.firstOrNull { it.id == id }
    }

    /** Inserts or replaces the note with the same id. */
    suspend fun upsert(note: Note) = update { list -> list.filter { it.id != note.id } + note }

    suspend fun delete(id: Long) = update { list -> list.filter { it.id != id } }

    /** A fresh id that no stored note uses: the creation time, nudged forward on a collision. */
    suspend fun newId(now: Long): Long {
        ensureLoaded()
        val used = state.value.orEmpty().map { it.id }.toSet()
        var id = now
        while (id in used) id++
        return id
    }

    private suspend fun ensureLoaded() {
        if (state.value != null) return
        mutex.withLock {
            if (state.value == null) state.value = withContext(io) { read() }
        }
    }

    private suspend fun update(transform: (List<Note>) -> List<Note>) {
        ensureLoaded()
        mutex.withLock {
            val next = transform(state.value.orEmpty()).sortedByDescending { it.updatedAt }
            withContext(io) { write(next) }
            state.value = next
        }
    }

    private fun read(): List<Note> {
        if (!file.exists()) return emptyList()
        return try {
            val json = JSONObject(String(atomicFile.readFully(), Charsets.UTF_8))
            val array = json.optJSONArray(KEY_NOTES) ?: JSONArray()
            (0 until array.length())
                .mapNotNull { index -> array.optJSONObject(index)?.toNote() }
                .sortedByDescending { it.updatedAt }
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't read notes", e)
            setAside()
            emptyList()
        } catch (e: JSONException) {
            Log.w(TAG, "Notes file is damaged", e)
            setAside()
            emptyList()
        }
    }

    private fun write(notes: List<Note>) {
        val array = JSONArray()
        notes.forEach { array.put(it.toJson()) }
        val bytes = JSONObject()
            .put(KEY_VERSION, 1)
            .put(KEY_NOTES, array)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val stream = atomicFile.startWrite()
        try {
            stream.write(bytes)
            atomicFile.finishWrite(stream)
        } catch (e: IOException) {
            atomicFile.failWrite(stream)
            throw e
        }
    }

    /** Keeps an unreadable file for recovery instead of letting the next save replace it. */
    private fun setAside() {
        val target = File(file.parentFile, "${file.nameWithoutExtension}.damaged-${System.currentTimeMillis()}.json")
        if (!file.renameTo(target)) Log.w(TAG, "Couldn't set the damaged notes file aside")
    }

    private fun Note.toJson(): JSONObject = JSONObject()
        .put(KEY_ID, id)
        .put(KEY_TEXT, text)
        .put(KEY_CREATED, createdAt)
        .put(KEY_UPDATED, updatedAt)

    private fun JSONObject.toNote(): Note? {
        if (!has(KEY_ID)) return null
        val created = optLong(KEY_CREATED, 0L)
        return Note(
            id = getLong(KEY_ID),
            text = optString(KEY_TEXT, ""),
            createdAt = created,
            updatedAt = optLong(KEY_UPDATED, created),
        )
    }

    companion object {
        const val FILE_NAME = "notes.json"
        private const val TAG = "NotesRepository"
        private const val KEY_VERSION = "version"
        private const val KEY_NOTES = "notes"
        private const val KEY_ID = "id"
        private const val KEY_TEXT = "text"
        private const val KEY_CREATED = "createdAt"
        private const val KEY_UPDATED = "updatedAt"
    }
}
