package com.kotlin.voice

import com.kotlin.voice.dictation.SpokenPunctuation
import com.kotlin.voice.dictation.TextAssembly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAssemblyTest {

    // region format

    @Test
    fun `spoken punctuation becomes symbols with typist spacing`() {
        assertEquals(
            "hello, how are you? I am fine.",
            TextAssembly.format("hello comma how are you question mark I am fine period", "en-US", true),
        )
    }

    @Test
    fun `a sentence after spoken punctuation starts with a capital`() {
        assertEquals(
            "done. Next one! Ok",
            TextAssembly.format("done full stop next one exclamation mark ok", "en-GB", true),
        )
    }

    @Test
    fun `new line and new paragraph break the text without stray spaces`() {
        assertEquals("eggs\nRice\n\nThat is all", TextAssembly.format("eggs new line rice new paragraph that is all", "en-US", true))
    }

    @Test
    fun `phrases only match whole words`() {
        assertEquals("commas and periodic tables", TextAssembly.format("commas and periodic tables", "en-US", true))
    }

    @Test
    fun `with spoken punctuation off the words stay as said`() {
        assertEquals("hello comma world", TextAssembly.format("hello comma world", "en-US", false))
    }

    @Test
    fun `malay punctuation words`() {
        assertEquals("saya lapar, jom makan? Ok.", TextAssembly.format("saya lapar koma jom makan tanda soal ok titik", "ms-MY", true))
    }

    @Test
    fun `indonesian punctuation words`() {
        assertEquals("halo, apa kabar?", TextAssembly.format("halo koma apa kabar tanda tanya", "id-ID", true))
    }

    @Test
    fun `chinese punctuation words become full-width symbols without spaces`() {
        assertEquals("今天天气很好，我们去公园吧。", TextAssembly.format("今天天气很好逗号我们去公园吧句号", "zh-CN", true))
        assertEquals("你好嗎？", TextAssembly.format("你好嗎問號", "zh-TW", true))
    }

    @Test
    fun `a language without rules is left alone`() {
        assertEquals("hallo komma welt", TextAssembly.format("hallo komma welt", "de-DE", true))
    }

    @Test
    fun `numbers and times are not respaced`() {
        assertEquals("meet at 10:30 at google.com", TextAssembly.format("meet at 10:30 at google.com", "en-US", true))
    }

    // endregion

    // region insert

    @Test
    fun `the first chunk of a note starts with a capital`() {
        val result = TextAssembly.insert("", 0, 0, "buy milk", "en-US")
        assertEquals("Buy milk", result.text)
        assertEquals(8, result.cursor)
    }

    @Test
    fun `a following chunk gets a space and no capital mid-sentence`() {
        val result = TextAssembly.insert("Buy milk", 8, 8, "and bread", "en-US")
        assertEquals("Buy milk and bread", result.text)
        assertEquals(result.text.length, result.cursor)
    }

    @Test
    fun `a chunk after a full stop is capitalised`() {
        assertEquals("Done. Next task", TextAssembly.insert("Done.", 5, 5, "next task", "en-US").text)
    }

    @Test
    fun `punctuation joins the previous word`() {
        assertEquals("Hello, world", TextAssembly.insert("Hello ", 6, 6, ", world", "en-US").text)
        assertEquals("Hello.", TextAssembly.insert("Hello", 5, 5, ".", "en-US").text)
    }

    @Test
    fun `inserting in the middle keeps spaces on both sides`() {
        val result = TextAssembly.insert("Buy bread", 4, 4, "milk and", "en-US")
        assertEquals("Buy milk and bread", result.text)
        assertEquals("Buy milk and ".length, result.cursor)
    }

    @Test
    fun `a selection is replaced like typing`() {
        val result = TextAssembly.insert("Buy bread today", 4, 9, "rice", "en-US")
        assertEquals("Buy rice today", result.text)
        assertEquals(8, result.cursor)
    }

    @Test
    fun `a reversed selection is handled`() {
        assertEquals("Buy rice today", TextAssembly.insert("Buy bread today", 9, 4, "rice", "en-US").text)
    }

    @Test
    fun `chinese chunks join without spaces`() {
        val result = TextAssembly.insert("今天", 2, 2, "天气很好", "zh-CN")
        assertEquals("今天天气很好", result.text)
        assertEquals(6, result.cursor)
    }

    @Test
    fun `a chunk after a line break gets no leading space and a capital`() {
        assertEquals("Eggs\nRice", TextAssembly.insert("Eggs\n", 5, 5, "rice", "en-US").text)
    }

    @Test
    fun `an out-of-range cursor is clamped instead of crashing`() {
        assertEquals("Hi there", TextAssembly.insert("Hi", 99, 99, "there", "en-US").text)
    }

    // endregion

    @Test
    fun `word count counts words and each chinese character`() {
        assertEquals(0, TextAssembly.wordCount("   "))
        assertEquals(4, TextAssembly.wordCount("Hello, world. How  are"))
        assertEquals(4, TextAssembly.wordCount("今天天气"))
        assertEquals(3, TextAssembly.wordCount("OK 你好"))
    }

    @Test
    fun `punctuation hints exist for supported languages only`() {
        assertEquals(listOf("comma", "full stop", "question mark", "new line"), SpokenPunctuation.examples("en-US"))
        assertEquals(listOf("逗号", "句号", "问号", "换行"), SpokenPunctuation.examples("zh-CN"))
        assertTrue(SpokenPunctuation.isSupported("pt-BR"))
        assertFalse(SpokenPunctuation.isSupported("fr-FR"))
        assertEquals(emptyList<String>(), SpokenPunctuation.examples("fr-FR"))
    }
}
