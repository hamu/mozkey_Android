package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The word stroke guide's composer (design §17.5) against Mozc's QWERTY mobile table. */
class RomajiComposerTest {

    private fun mozcRows(): List<List<String>> {
        val file = listOf(
            "../../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "src/data/preedit/qwerty_mobile-hiragana.tsv",
        ).map(::File).firstOrNull { it.isFile }
        assumeTrue("qwerty_mobile-hiragana.tsv not found from ${File(".").absolutePath}", file != null)
        return file!!.readLines().map { it.split('\t') }.filter { it.size >= 2 && it[0].isNotEmpty() }
    }

    /** Every row of the tsv made of the letters アルテ sends is in the table, unchanged, and nothing else. */
    @Test
    fun tableEqualsTheMozcRows() {
        // "-" (ー): O's flick spilled out of the 12 keys in a word (W2).
        val letters = "aiueoksthnmyrwgzdbpfjcqlxv-".toSet()
        val expected = mozcRows()
            .filter { row -> row[0].all { it in letters } }
            .associate { it[0] to (it[1] to it.getOrElse(2) { "" }) }
        assertEquals(expected.size, RomajiComposer.TABLE.size)
        for ((romaji, row) in expected) assertEquals(romaji, row, RomajiComposer.TABLE[romaji])
    }

    @Test
    fun wordsComposeLikeMozc() {
        val cases = mapOf(
            "kyouto" to "きょうと",
            "toukyou" to "とうきょう",
            "gakkou" to "がっこう",
            "kyuu" to "きゅう",
            "kensa" to "けんさ",
            "watasi" to "わたし",
            // n + consonant = ん; n + vowel / y = な行 / にゃ行; nn = ん (design §17.1).
            "kanzi" to "かんじ",
            "kanji" to "かんじ",
            "kinnenn" to "きんえん",
            "honya" to "ほにゃ",
            "honnya" to "ほんや",
            "kanno" to "かんお",
            "konnnitiha" to "こんにちは",
            "kann" to "かん",
            "nn" to "ん",
            // Doubled consonants = っ + the consonant again.
            "tta" to "った",
            "wwa" to "っわ",
            "xtu" to "っ",
            // ー (W2: O → right spilled out and back).
            "ko-hi-" to "こーひー",
            "ra-men" to "らーめn",
            // Pending letters at the end are shown as they are.
            "k" to "k",
            "ky" to "ky",
            "kyo" to "きょ",
            "n" to "n",
            "yi" to "yい",
        )
        for ((romaji, kana) in cases) assertEquals(romaji, kana, RomajiComposer.compose(romaji))
    }

    /** The syllable guide's table (ArteKana) and the composer agree on every entry of ArteKana. */
    @Test
    fun agreesWithArteKana() {
        for (romaji in ArteKana.TABLE.keys) assertEquals(romaji, ArteKana.preview(romaji), RomajiComposer.compose(romaji))
    }
}
