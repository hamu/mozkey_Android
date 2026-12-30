package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArteLayoutTest {

    private val arte = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE)
    private val flick = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK)
    private val keys: Map<String, Key> = ArteLayout.KEYS.flatten().associateBy { it.label }

    private fun describe(action: KeyAction): String = when (action) {
        is KeyAction.MozcChar -> "char:${action.code.toChar()}"
        is KeyAction.MozcAsIs -> "asis:${action.text}"
        is KeyAction.Function -> "fn:${action.key}"
        else -> action.toString()
    }

    @Test
    fun sameShapeAndFunctionKeysAsTheKanaFlickKeyboard() {
        assertEquals(flick.rowHeightDp, arte.rowHeightDp, 0f)
        assertEquals(4, arte.rows.size)
        for ((r, row) in arte.rows.withIndex()) {
            assertEquals(5, row.size)
            for (col in listOf(0, 4)) {
                val a = row[col]
                val f = flick.rows[r][col]
                assertEquals(f.label, a.label)
                assertEquals(f.action, a.action)
                assertEquals(f.repeatable, a.repeatable)
                assertTrue(a.functional)
                assertNull(a.arte)
            }
            assertEquals(ArteLayout.KEYS[r], row.subList(1, 4))
        }
        // Also without the IME switch key.
        val noSwitch = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE, showSwitchKey = false)
        assertEquals(KeyAction.Function(FunctionKey.NONE), noSwitch.rows[0][0].action)
    }

    @Test
    fun keysAndRoles() {
        assertEquals(
            listOf("AKH", "YST", "INR", "UEO"),
            ArteLayout.KEYS.map { row -> row.joinToString("") { it.label } },
        )
        val roles = ArteLayout.KEYS.flatten().associate { it.label to it.arte }
        for (c in "KHSTNR") assertEquals(ArteRole.CONSONANT, roles[c.toString()])
        for (v in "AIUEO") assertEquals(ArteRole.VOWEL, roles[v.toString()])
        assertEquals(ArteRole.Y, roles["Y"])
        for (key in ArteLayout.KEYS.flatten()) {
            // Lower-case codes for the romaji table, whatever the label.
            assertEquals(KeyAction.MozcChar(key.label.lowercase()[0].code), key.action)
            // No turn tree: the turn flick setting never applies to アルテ keys.
            assertNull(key.turnRoot)
            assertNull(key.turnRootWithoutNumbers)
        }
    }

    /**
     * Design §2.1: the five characters of each key (center, left, up, right, down).
     * Phase 3 adds S's up flick: the 10-key digits (design §6.5, decision 9).
     */
    @Test
    fun flicksFollowTheDesignTable() {
        val expected = mapOf(
            "A" to listOf("char:c", "char:x", null, null),
            "K" to listOf(null, "char:f", "char:g", null),
            "H" to listOf(null, "char:p", "char:b", null),
            "Y" to listOf("char:l", null, null, null),
            "S" to listOf(null, "fn:MODE_ARTE_NUMBER", "char:z", null),
            "T" to listOf(null, null, "char:d", null),
            "I" to listOf("char:q", null, null, null),
            "N" to listOf(null, null, "char:m", null),
            "R" to listOf(null, "char:j", "char:w", null),
            "U" to listOf("char:v", null, "char:.", "asis:〜"),
            "E" to listOf("asis:！", null, "char:,", "asis:（"),
            "O" to listOf("asis:？", null, "char:-", "asis:）"),
        )
        for ((label, flicks) in expected) {
            val key = keys.getValue(label)
            assertEquals(label, flicks, key.flicks.map { it?.let { f -> describe(f.action) } })
        }
        val labels = keys.mapValues { (_, k) -> k.flicks.map { it?.label } }
        assertEquals(listOf("c", "X", null, null), labels["A"])
        assertEquals(listOf(null, "F", "G", null), labels["K"])
        assertEquals(listOf(null, "123", "z", null), labels["S"])
        assertEquals(listOf("v", null, "。", "〜"), labels["U"])
        assertEquals(listOf("！", null, "、", "（"), labels["E"])
        assertEquals(listOf("？", null, "ー", "）"), labels["O"])
    }

    /** Decision 3: the vowel-pair punctuation is one table, and the vowel keys use it. */
    @Test
    fun vowelPairPunctuationIsData() {
        val bottom = listOf('u', 'e', 'o')
        assertEquals(4, ArteLayout.VOWEL_PAIR_PUNCTUATION.size)
        for ((pair, punctuation) in ArteLayout.VOWEL_PAIR_PUNCTUATION) {
            val (from, to) = pair
            val direction = if (bottom.indexOf(to) > bottom.indexOf(from)) Key.RIGHT else Key.LEFT
            assertEquals(1, abs(bottom.indexOf(to) - bottom.indexOf(from)))
            val key = keys.getValue(from.uppercase())
            assertEquals("$pair", punctuation.action, key.flicks[direction]!!.action)
        }
        assertEquals("。", ArteLayout.VOWEL_PAIR_PUNCTUATION.getValue('u' to 'e').label)
        assertEquals("！", ArteLayout.VOWEL_PAIR_PUNCTUATION.getValue('e' to 'u').label)
        assertEquals("、", ArteLayout.VOWEL_PAIR_PUNCTUATION.getValue('e' to 'o').label)
        assertEquals("？", ArteLayout.VOWEL_PAIR_PUNCTUATION.getValue('o' to 'e').label)
        // After a consonant they are ordinary vowel pairs (こえ, くえ).
        assertFalse(ArteLayout.PUNCTUATION_PAIRS_AFTER_CONSONANT)
    }

    private fun abs(v: Int) = if (v < 0) -v else v

    @Test
    fun strokeCells() {
        val area = TrimTracker.Area(0f, 0f, 70f, 54f)
        val k = ArteLayout.cell(keys.getValue("K"), area)!!
        assertEquals(ArteRole.CONSONANT, k.role)
        assertEquals('k', k.letter)
        assertEquals(listOf(null, 'f', 'g', null), k.flicks)
        assertTrue(k.flicksStroke)
        assertNull(k.upSwitch)
        // S: the up flick is the 10-key switch, not a consonant to latch (Phase 3).
        val s = ArteLayout.cell(keys.getValue("S"), area)!!
        assertEquals(listOf(null, null, 'z', null), s.flicks)
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), s.upSwitch)
        // No other key has a switch.
        for (key in ArteLayout.KEYS.flatten()) {
            if (key.label != "S") assertNull(key.label, ArteLayout.cell(key, area)!!.upSwitch)
        }
        val y = ArteLayout.cell(keys.getValue("Y"), area)!!
        assertEquals(listOf('l', null, null, null), y.flicks)
        // Decision 6 revised (design §16, 2026-12-18): Y's L and the vowel keys' c X Q v stroke too.
        assertTrue(y.flicksStroke)
        assertTrue(ArteLayout.strokes(y))
        val none = listOf<KeyAction?>(null, null, null, null)
        assertEquals(none, y.plain)
        assertEquals(none, k.plain)
        val a = ArteLayout.cell(keys.getValue("A"), area)!!
        assertEquals(listOf('c', 'x', null, null), a.flicks)
        assertTrue(a.flicksStroke)
        assertEquals(none, a.plain)
        assertEquals(listOf('q', null, null, null), ArteLayout.cell(keys.getValue("I"), area)!!.flicks)
        // U: v latches; 。 and 〜 stay plain flicks.
        val u = ArteLayout.cell(keys.getValue("U"), area)!!
        assertEquals(listOf('v', null, null, null), u.flicks)
        assertEquals(
            listOf(null, null, KeyAction.MozcChar('.'.code), KeyAction.MozcAsIs("〜")),
            u.plain,
        )
        // E and O have no flick consonant: plain flicks only, no stroke at all.
        for (label in listOf("E", "O")) {
            val cell = ArteLayout.cell(keys.getValue(label), area)!!
            assertEquals(label, listOf<Char?>(null, null, null, null), cell.flicks)
            assertFalse(label, ArteLayout.strokes(cell))
            assertEquals(label, keys.getValue(label).flicks.map { it?.action }, cell.plain)
        }
        for (label in listOf("A", "I", "U", "K", "S", "N")) {
            assertTrue(label, ArteLayout.strokes(ArteLayout.cell(keys.getValue(label), area)!!))
        }
        assertEquals("q", ArteLayout.CONSONANTS_WITHOUT_Y)
        // Function keys and the other layouts' keys are not アルテ cells.
        assertNull(ArteLayout.cell(arte.rows[0][0], area))
        assertNull(ArteLayout.cell(flick.rows[0][1], area))
    }

    @Test
    fun otherLayoutsHaveNoArteKeys() {
        for (mode in KeyboardMode.entries) {
            // アルテ改 has the アルテ keys as well (ArteKaiTest), アルテ改2 its own 16 (ArteZigzagTest),
            // アルテ改3 its own 20 (ArteZigzag5Test).
            if (mode == KeyboardMode.KANA_ARTE || mode == KeyboardMode.KANA_ARTE_KAI || mode == KeyboardMode.KANA_ARTE_ZIGZAG ||
                mode == KeyboardMode.KANA_ARTE_ZIGZAG5
            ) {
                continue
            }
            val layout = KeyboardLayouts.forMode(mode)
            assertTrue(mode.name, layout.rows.flatten().none { it.arte != null })
        }
        assertEquals(12, arte.rows.flatten().count { it.arte != null })
    }

    @Test
    fun kanaModes() {
        assertTrue(KeyboardMode.KANA_FLICK.isKana)
        assertTrue(KeyboardMode.KANA_QWERTY.isKana)
        assertTrue(KeyboardMode.KANA_ARTE.isKana)
        assertTrue(KeyboardMode.KANA_ARTE_NUMBER.isKana)
        for (mode in listOf(KeyboardMode.ALPHABET, KeyboardMode.ALPHABET_FLICK, KeyboardMode.SYMBOL_1, KeyboardMode.SYMBOL_2)) {
            assertFalse(mode.name, mode.isKana)
        }
        assertFalse(KeyboardMode.KANA_ARTE.isAlphabet)
        assertNotNull(KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE))
    }
}
