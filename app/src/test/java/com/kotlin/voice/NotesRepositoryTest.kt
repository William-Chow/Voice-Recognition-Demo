package com.kotlin.voice

import com.kotlin.voice.notes.Note
import com.kotlin.voice.notes.NotesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** org.json is part of Android, hence Robolectric; storage is a throwaway folder. */
@RunWith(RobolectricTestRunner::class)
class NotesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun file() = File(tempFolder.root, NotesRepository.FILE_NAME)
    private fun repository() = NotesRepository(file(), Dispatchers.Unconfined)

    @Test
    fun `starts empty when there is no file`() = runTest {
        assertEquals(emptyList<Note>(), repository().notes.first())
    }

    @Test
    fun `notes survive a restart, newest change first`() = runTest {
        val first = repository()
        first.upsert(Note(1, "older", createdAt = 10, updatedAt = 10))
        first.upsert(Note(2, "newer", createdAt = 20, updatedAt = 20))

        val reopened = repository().notes.first()
        assertEquals(listOf(2L, 1L), reopened.map { it.id })
        assertEquals("newer", reopened.first().text)
    }

    @Test
    fun `upsert replaces the note with the same id`() = runTest {
        val repository = repository()
        repository.upsert(Note(1, "draft", 10, 10))
        repository.upsert(Note(1, "final", 10, 30))

        val notes = repository.notes.first()
        assertEquals(1, notes.size)
        assertEquals("final", notes.single().text)
        assertEquals(10, notes.single().createdAt)
    }

    @Test
    fun `delete removes only that note and restore brings it back`() = runTest {
        val repository = repository()
        val keep = Note(1, "keep", 10, 10)
        val drop = Note(2, "drop", 20, 20)
        repository.upsert(keep)
        repository.upsert(drop)

        repository.delete(2)
        assertEquals(listOf(keep), repository.notes.first())
        assertNull(repository.get(2))

        repository.upsert(drop)
        assertEquals(drop, repository.get(2))
    }

    @Test
    fun `text survives exactly, including line breaks, quotes and emoji`() = runTest {
        val text = "Line one\n\n\"Quoted\" — 中文, Bahasa Melayu 🙂\tend"
        repository().upsert(Note(1, text, 1, 1))
        assertEquals(text, repository().get(1)?.text)
    }

    @Test
    fun `new ids never collide with stored ones`() = runTest {
        val repository = repository()
        repository.upsert(Note(100, "a", 1, 1))
        repository.upsert(Note(101, "b", 1, 1))
        val id = repository.newId(now = 100)
        assertNotEquals(100L, id)
        assertNotEquals(101L, id)
        assertEquals(102L, id)
    }

    @Test
    fun `a damaged file is set aside instead of being overwritten`() = runTest {
        file().writeText("{ not json")
        val repository = repository()
        assertEquals(emptyList<Note>(), repository.notes.first())

        repository.upsert(Note(1, "new", 1, 1))

        val setAside = tempFolder.root.listFiles().orEmpty().filter { it.name.contains("damaged") }
        assertEquals(1, setAside.size)
        assertEquals("{ not json", setAside.single().readText())
        assertTrue(file().readText().contains("new"))
    }

    @Test
    fun `title is the first non-empty line and preview the rest`() {
        val note = Note(1, "\n  Shopping  \neggs\n\nrice", 1, 1)
        assertEquals("Shopping", note.title)
        assertEquals("eggs rice", note.preview)
    }
}
