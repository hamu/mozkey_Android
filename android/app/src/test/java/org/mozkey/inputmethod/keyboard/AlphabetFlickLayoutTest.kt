package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 12-key alphabet flick keyboard (design: alphabet-flick-design.md §3, §7, §9). */
class AlphabetFlickLayoutTest {

    private val layout = KeyboardLayouts.forMode(KeyboardMode.ALPHABET_FLICK)
    private val kana = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK)

    private fun textOf(action: KeyAction): String = (action as KeyAction.Text).text

    /** Center, left, up, right, down of [key]; " " where there is no flick. */
    private fun chars(key: Key): String =
        textOf(key.action) + (0..3).joinToString("") { i -> key.flicks.getOrNull(i)?.let { textOf(it.action) } ?: " " }

    private fun functionKey(key: Key): FunctionKey? = (key.action as? KeyAction.Function)?.key

    @Test
    fun sameShapeAsKanaFlick() {
        assertEquals(4, layout.rows.size)
        for (row in layout.rows) {
            assertEquals(5, row.size)
            for (key in row) assertEquals(1f, key.weight)
        }
        assertEquals(kana.rowHeightDp, layout.rowHeightDp)
        assertEquals(54f, layout.rowHeightDp)
    }

    @Test
    fun keyAssignmentFollowsThePhoneKeypad() {
        // Center, left, up, right, down; " " = none. Positions of the kana keys あ … 、。.
        val expected = listOf(
            listOf(null, "@-_/1", "abc 2", "def 3", null),
            listOf(null, "ghi 4", "jkl 5", "mno 6", null),
            listOf(null, "pqrs7", "tuv 8", "wxyz9", null),
            listOf(null, null, "'\"()0", ".,?!:", null),
        )
        for ((r, row) in layout.rows.withIndex()) {
            for ((c, key) in row.withIndex()) {
                val want = expected[r][c]
                if (want == null) assertTrue("$r,$c should be a function key", key.functional)
                else assertEquals("$r,$c", want, chars(key))
            }
        }
    }

    @Test
    fun everyLetterExactlyOnceAndLowerCase() {
        val letters = ArrayList<String>()
        for (key in layout.rows.flatten()) {
            if (key.action !is KeyAction.Text) continue
            letters.add(textOf(key.action))
            key.flicks.filterNotNull().forEach { letters.add(textOf(it.action)) }
        }
        val alpha = letters.filter { it.single().isLetter() }
        assertEquals(('a'..'z').map { it.toString() }, alpha.sorted())
        assertEquals(alpha.size, alpha.toSet().size)
    }

    @Test
    fun onlyPqrsAndWxyzHaveARightFlickAmongLetters() {
        for (key in layout.rows.flatten()) {
            if (key.action !is KeyAction.Text || !textOf(key.action).single().isLetter()) continue
            val hasRight = key.flicks.getOrNull(Key.RIGHT) != null
            assertEquals(key.label, key.label == "p" || key.label == "w", hasRight)
        }
    }

    @Test
    fun allCharactersAreDirectTextWithMatchingLabels() {
        for (key in layout.rows.flatten()) {
            if (key.functional) {
                assertTrue(key.action is KeyAction.Function)
                assertFalse(key.hasFlicks)
                continue
            }
            assertTrue(key.action is KeyAction.Text)
            assertEquals(key.label, textOf(key.action))
            for (flick in key.flicks.filterNotNull()) {
                assertTrue(flick.action is KeyAction.Text)
                assertEquals(flick.label, textOf(flick.action))
            }
        }
    }

    @Test
    fun downFlickDigitsMatchTheKanaPositions() {
        var checked = 0
        for ((r, row) in layout.rows.withIndex()) {
            for ((c, key) in row.withIndex()) {
                val kanaKey = kana.rows[r][c]
                val digit = kanaKey.label.singleOrNull()?.let { TurnTables.NUMBERS[it] } ?: continue
                assertEquals(kanaKey.label, digit, key.flicks[Key.DOWN]?.let { textOf(it.action) })
                checked++
            }
        }
        assertEquals(10, checked) // あ … わ
    }

    @Test
    fun noTurnTreesSoTurnAndTrimFlicksStayOff() {
        for (show in listOf(true, false)) {
            for (key in KeyboardLayouts.forMode(KeyboardMode.ALPHABET_FLICK, show).rows.flatten()) {
                assertNull(key.label, key.turnRoot)
                assertNull(key.label, key.turnRootWithoutNumbers)
            }
        }
    }

    @Test
    fun functionKeysSitWhereTheKanaOnesDo() {
        val expected = mapOf(
            (0 to 0) to FunctionKey.SWITCH_IME,
            (0 to 4) to FunctionKey.BACKSPACE,
            (1 to 0) to FunctionKey.LEFT,
            (1 to 4) to FunctionKey.RIGHT,
            (2 to 0) to FunctionKey.MODE_SYMBOL,
            (2 to 4) to FunctionKey.SPACE,
            (3 to 0) to FunctionKey.MODE_KANA, // ABC on the kana keyboard
            (3 to 1) to FunctionKey.SHIFT, // 小゛゜ on the kana keyboard
            (3 to 4) to FunctionKey.ENTER,
        )
        for ((pos, fk) in expected) {
            val key = layout.rows[pos.first][pos.second]
            assertEquals("$pos", fk, functionKey(key))
            assertTrue(key.functional)
        }
        for ((pos, fk) in expected) {
            val kanaKey = kana.rows[pos.first][pos.second]
            when (fk) {
                FunctionKey.MODE_KANA -> assertEquals(FunctionKey.MODE_ALPHABET, functionKey(kanaKey))
                FunctionKey.SHIFT -> assertEquals("小゛゜", kanaKey.label)
                else -> assertEquals("$pos", fk, functionKey(kanaKey))
            }
        }
        val all = layout.rows.flatten().mapNotNull(::functionKey)
        assertFalse(FunctionKey.MODE_ALPHABET in all)
        assertTrue(layout.rows[0][4].repeatable)
        assertTrue(layout.rows[1][0].repeatable)
        assertTrue(layout.rows[1][4].repeatable)
    }

    @Test
    fun hiddenSwitchKeyLeavesABlankKey() {
        val hidden = KeyboardLayouts.forMode(KeyboardMode.ALPHABET_FLICK, showSwitchKey = false)
        assertEquals(FunctionKey.NONE, functionKey(hidden.rows[0][0]))
        assertEquals("", hidden.rows[0][0].label)
        assertEquals(layout.rows.map { it.size }, hidden.rows.map { it.size })
    }

    @Test
    fun sameInstanceForTheSameSwitchSetting() {
        // KeyboardView skips setLayout() for the same instance, so a shift change keeps a touch alive.
        assertTrue(layout === KeyboardLayouts.forMode(KeyboardMode.ALPHABET_FLICK, true))
    }

    @Test
    fun isAlphabetCoversBothAlphabetKeyboards() {
        for (mode in KeyboardMode.entries) {
            val want = mode == KeyboardMode.ALPHABET || mode == KeyboardMode.ALPHABET_FLICK
            assertEquals(mode.name, want, mode.isAlphabet)
        }
    }

    @Test
    fun casedLabelUppercasesOnlyTextWhileShifted() {
        val text = KeyAction.Text("a")
        assertEquals("A", KeyboardLayouts.casedLabel("a", text, shifted = true))
        assertEquals("a", KeyboardLayouts.casedLabel("a", text, shifted = false))
        assertEquals("@", KeyboardLayouts.casedLabel("@", KeyAction.Text("@"), shifted = true))
        assertEquals("2", KeyboardLayouts.casedLabel("2", KeyAction.Text("2"), shifted = true))
        val fn = KeyAction.Function(FunctionKey.SPACE)
        assertEquals("space", KeyboardLayouts.casedLabel("space", fn, shifted = true))
        assertEquals("ka", KeyboardLayouts.casedLabel("ka", KeyAction.MozcChar('k'.code), shifted = true))
    }
}
