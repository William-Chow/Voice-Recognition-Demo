package com.kotlin.voice.dictation

import java.util.Locale

/**
 * Turns what the recognizer heard into text that reads like it was typed, and fits it into the
 * note at the cursor. Pure functions, so every rule here is unit-tested without a device.
 */
object TextAssembly {

    /** Scripts written without spaces between words: no space is added between dictated chunks. */
    private val UNSPACED_LANGUAGES = setOf("zh", "ja", "ko", "th", "lo", "km", "my")

    private val SENTENCE_END = setOf('.', '?', '!', '。', '？', '！', '\n')
    private val CLOSING_PUNCTUATION = setOf(',', '.', '?', '!', ':', ';', '，', '。', '？', '！', '：', '；', '、')

    fun isUnspaced(languageTag: String): Boolean = language(languageTag) in UNSPACED_LANGUAGES

    /**
     * Applies spoken punctuation ("comma" → ",") when [spokenPunctuation] is on, then tidies the
     * spacing it leaves behind. Phrases only match as whole words in spaced languages, so "commas"
     * or "periodic" are left alone.
     */
    fun format(raw: String, languageTag: String, spokenPunctuation: Boolean): String {
        var text = raw.trim()
        if (text.isEmpty()) return text
        if (spokenPunctuation) text = SpokenPunctuation.apply(text, languageTag)
        return tidy(text, isUnspaced(languageTag))
    }

    /** The result of putting a dictated chunk into the note. */
    data class Insertion(val text: String, val cursor: Int)

    /**
     * Inserts [chunk] (already [format]ted) into [text], replacing the range [selectionStart] until
     * [selectionEnd]. Adds the space a typist would, capitalises a sentence start in cased scripts,
     * and returns where the cursor should sit afterwards (right after the inserted text).
     */
    fun insert(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        chunk: String,
        languageTag: String,
    ): Insertion {
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        if (chunk.isEmpty()) return Insertion(text, end)

        val unspaced = isUnspaced(languageTag)
        var before = text.substring(0, start)
        val after = text.substring(end)
        var piece = chunk

        val startsWithPunctuation = piece.first() in CLOSING_PUNCTUATION
        if (startsWithPunctuation) {
            // "Hello " + ", world" should read "Hello, world": drop the space the last chunk left.
            before = before.trimEnd(' ', '\t')
        } else if (!unspaced && before.isNotEmpty() && !before.last().isWhitespace() && piece.first() != '\n') {
            piece = " $piece"
        }

        if (!unspaced && startsSentence(before)) piece = capitaliseFirstLetter(piece, languageTag)

        if (!unspaced && after.isNotEmpty() && !after.first().isWhitespace() &&
            after.first() !in CLOSING_PUNCTUATION && !piece.last().isWhitespace()
        ) {
            piece = "$piece "
        }

        val merged = before + piece + after
        return Insertion(merged, before.length + piece.length)
    }

    fun wordCount(text: String): Int {
        if (text.isBlank()) return 0
        var count = 0
        var inWord = false
        for (char in text) {
            when {
                // Each CJK character is a word of its own; that is how editors count them.
                isCjk(char) -> {
                    count++
                    inWord = false
                }
                char.isWhitespace() || char in CLOSING_PUNCTUATION -> inWord = false
                !inWord -> {
                    count++
                    inWord = true
                }
            }
        }
        return count
    }

    private fun tidy(text: String, unspaced: Boolean): String {
        var result = text
            // Spaces around a line break are leftovers of "new line" / "new paragraph".
            .replace(Regex("[ \\t]*\\n[ \\t]*"), "\n")
            // "hello , world" → "hello, world"
            .replace(Regex("[ \\t]+([,.?!:;，。？！：；、])"), "$1")
        if (unspaced) result = result.replace(Regex("([，。？！：；、])[ \\t]+"), "$1")
        // Inside a chunk, a sentence that follows sentence-ending punctuation starts with a capital.
        if (!unspaced) {
            result = Regex("([.?!]\\s+|\\n)(\\p{Ll})").replace(result) { match ->
                match.groupValues[1] + match.groupValues[2].uppercase()
            }
        }
        return result.trim(' ', '\t')
    }

    private fun startsSentence(before: String): Boolean {
        val trimmed = before.trimEnd(' ', '\t')
        return trimmed.isEmpty() || trimmed.last() in SENTENCE_END
    }

    private fun capitaliseFirstLetter(piece: String, languageTag: String): String {
        val index = piece.indexOfFirst { it.isLetter() }
        if (index < 0 || !piece[index].isLowerCase()) return piece
        val locale = Locale.forLanguageTag(languageTag)
        return piece.substring(0, index) + piece[index].toString().uppercase(locale) + piece.substring(index + 1)
    }

    private fun isCjk(char: Char): Boolean {
        val block = Character.UnicodeBlock.of(char)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES
    }

    internal fun language(languageTag: String): String =
        Locale.forLanguageTag(languageTag).language.lowercase(Locale.ROOT)
}

/**
 * Punctuation said out loud, per language. Only languages listed here get it; elsewhere the words
 * are kept as spoken. Longer phrases come first so "new paragraph" wins over a shorter overlap.
 */
object SpokenPunctuation {

    private val RULES: Map<String, List<Pair<String, String>>> = mapOf(
        "en" to listOf(
            "new paragraph" to "\n\n",
            "new line" to "\n",
            "question mark" to "?",
            "exclamation mark" to "!",
            "exclamation point" to "!",
            "full stop" to ".",
            "period" to ".",
            "comma" to ",",
            "colon" to ":",
        ),
        "ms" to listOf(
            "perenggan baru" to "\n\n",
            "baris baru" to "\n",
            "tanda soal" to "?",
            "tanda tanya" to "?",
            "tanda seru" to "!",
            "noktah" to ".",
            "titik" to ".",
            "koma" to ",",
        ),
        "id" to listOf(
            "paragraf baru" to "\n\n",
            "baris baru" to "\n",
            "tanda tanya" to "?",
            "tanda seru" to "!",
            "titik dua" to ":",
            "titik" to ".",
            "koma" to ",",
        ),
        "es" to listOf(
            "nuevo párrafo" to "\n\n",
            "nueva línea" to "\n",
            "signo de interrogación" to "?",
            "signo de exclamación" to "!",
            "punto final" to ".",
            "punto y seguido" to ".",
            "coma" to ",",
            "dos puntos" to ":",
        ),
        "pt" to listOf(
            "novo parágrafo" to "\n\n",
            "nova linha" to "\n",
            "ponto de interrogação" to "?",
            "ponto de exclamação" to "!",
            "ponto final" to ".",
            "vírgula" to ",",
            "dois pontos" to ":",
        ),
        "zh" to listOf(
            "新段落" to "\n\n",
            "换行" to "\n",
            "換行" to "\n",
            "问号" to "？",
            "問號" to "？",
            "感叹号" to "！",
            "感嘆號" to "！",
            "句号" to "。",
            "句號" to "。",
            "逗号" to "，",
            "逗號" to "，",
            "冒号" to "：",
            "冒號" to "：",
        ),
    )

    fun isSupported(languageTag: String): Boolean = TextAssembly.language(languageTag) in RULES

    /** The words to say for a comma, full stop, question mark and line break, for an on-screen hint. */
    fun examples(languageTag: String): List<String> {
        val rules = RULES[TextAssembly.language(languageTag)] ?: return emptyList()
        return listOf(",", ".", "?", "\n").mapNotNull { symbol ->
            rules.firstOrNull { (_, value) -> value == symbol || value == FULL_WIDTH[symbol] }?.first
        }
    }

    private val FULL_WIDTH = mapOf("," to "，", "." to "。", "?" to "？")

    fun apply(text: String, languageTag: String): String {
        val language = TextAssembly.language(languageTag)
        val rules = RULES[language] ?: return text
        val unspaced = TextAssembly.isUnspaced(languageTag)
        var result = text
        for ((phrase, symbol) in rules) {
            val pattern = if (unspaced) {
                Regex(Regex.escape(phrase))
            } else {
                // Whole words only, any case: "Comma" and "comma" both count, "commas" does not.
                Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            }
            result = pattern.replace(result, Regex.escapeReplacement(symbol))
        }
        return result
    }
}
