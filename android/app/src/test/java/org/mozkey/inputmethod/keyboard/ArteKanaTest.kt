package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ArteKanaTest {

    private fun mozcTable(): List<String> {
        val file = listOf(
            "../../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "src/data/preedit/qwerty_mobile-hiragana.tsv",
        ).map(::File).firstOrNull { it.isFile }
        assumeTrue("qwerty_mobile-hiragana.tsv not found from ${File(".").absolutePath}", file != null)
        return file!!.readLines()
    }

    /**
     * Everything a Phase 1 release can send from a consonant key, Y, or a vowel key's
     * flick consonant (letters + suffix; design §16 added L and c X Q v).
     */
    private fun strokeRomaji(): List<String> {
        val area = TrimTracker.Area(0f, 0f, 70f, 54f)
        val cells = ArteLayout.KEYS.flatten().mapNotNull { ArteLayout.cell(it, area) }
        val out = ArrayList<String>()
        for (cell in cells) {
            val own = if (cell.role == ArteRole.VOWEL) emptyList() else listOf(cell.letter)
            val consonants = own + if (cell.flicksStroke) cell.flicks.filterNotNull() else emptyList()
            for (c in consonants) {
                out.add(c.toString())
                for (v in "aiueo") out.add("$c$v")
                if (cell.role != ArteRole.Y) out.add("${c}y")
            }
        }
        return out
    }

    @Test
    fun everyEntryMatchesMozcTable() {
        val rows = mozcTable().map { it.split('\t') }.filter { it.size >= 2 && it[0].isNotEmpty() }
            .associate { it[0] to (it[1] to it.getOrElse(2) { "" }) }
        for ((romaji, kana) in ArteKana.TABLE) {
            val row = rows[romaji]
            assertEquals(romaji, kana to "", row)
        }
    }

    @Test
    fun previewTypesLikeMozc() {
        val composer = Composer(mozcTable())
        val all = strokeRomaji()
        assertTrue(all.size > 100)
        for (romaji in all) assertEquals(romaji, composer.type(romaji), ArteKana.preview(romaji))
    }

    @Test
    fun previews() {
        assertEquals("k", ArteKana.preview("k"))
        assertEquals("き", ArteKana.preview("ki"))
        assertEquals("ぎ", ArteKana.preview("gi"))
        assertEquals("ky", ArteKana.preview("ky"))
        assertEquals("きょ", ArteKana.preview("kyo"))
        assertEquals("じゃ", ArteKana.preview("ja"))
        assertEquals("を", ArteKana.preview("wo"))
        assertEquals("yい", ArteKana.preview("yi"))
        assertEquals("いぇ", ArteKana.preview("ye"))
        assertEquals("ん", ArteKana.preview("nn"))
        assertEquals("きょう", ArteKana.preview("kyou"))
        // The flick consonants of Y and the vowel keys (design §16).
        assertEquals("ぁ", ArteKana.preview("la"))
        assertEquals("ぁ", ArteKana.preview("xa"))
        assertEquals("ぃ", ArteKana.preview("li"))
        assertEquals("ゃ", ArteKana.preview("xya"))
        assertEquals("し", ArteKana.preview("ci"))
        assertEquals("ちょ", ArteKana.preview("cyo"))
        assertEquals("くぁ", ArteKana.preview("qa"))
        assertEquals("ゔ", ArteKana.preview("vu"))
        assertEquals("ゔぇ", ArteKana.preview("ve"))
        assertEquals("ぁん", ArteKana.preview("xann"))
    }

    /**
     * A small model of Mozc's composer: a letter that may still grow into a longer row
     * stays pending; at the end, pending letters are shown as they are.
     */
    private class Composer(lines: List<String>) {
        private val rows: Map<String, Pair<String, String>> = lines
            .map { it.split('\t') }
            .filter { it.size >= 2 && it[0].isNotEmpty() }
            .associate { it[0] to (it[1] to it.getOrElse(2) { "" }) }
        private val prefixes: Set<String> = rows.keys.flatMap { key -> (1 until key.length).map { key.substring(0, it) } }.toSet()

        fun type(input: String): String {
            val out = StringBuilder()
            var pending = ""
            fun feed(c: Char) {
                val candidate = pending + c
                if (candidate in prefixes) {
                    pending = candidate
                    return
                }
                val row = rows[candidate]
                if (row != null) {
                    out.append(row.first)
                    pending = row.second
                    return
                }
                if (pending.isNotEmpty()) {
                    out.append(pending)
                    pending = ""
                    feed(c)
                } else {
                    out.append(c)
                }
            }
            for (c in input) feed(c)
            return out.append(pending).toString()
        }
    }
}
