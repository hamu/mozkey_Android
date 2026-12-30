package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Which layouts have the trim flick and what it sends (design notes §12; アルテ design
 * §6.4, Phase 3). The view enables it with `trimFlickEnabled && layout.trimActive(turn)`.
 */
class LayoutTrimTest {

    private fun layout(mode: KeyboardMode, switchKey: Boolean = true) = KeyboardLayouts.forMode(mode, switchKey)

    @Test
    fun kanaFlickKeepsItsTrimWithTheTurnFlickOnly() {
        for (switchKey in listOf(true, false)) {
            val flick = layout(KeyboardMode.KANA_FLICK, switchKey)
            assertTrue(flick.hasTurnKeys)
            assertTrue(flick.trimActive(turnFlickEnabled = true))
            assertFalse(flick.trimActive(turnFlickEnabled = false))
            // The flick table's codes (た行キー + 小), exactly as before アルテ.
            assertEquals(TurnTables.TRIM_ACTION, flick.trim!!.action)
            assertTrue(flick.trim!!.needsTurnFlick)
        }
    }

    @Test
    fun arteHasTheTrimWithOrWithoutTheTurnFlick() {
        for (switchKey in listOf(true, false)) {
            val arte = layout(KeyboardMode.KANA_ARTE, switchKey)
            assertFalse(arte.hasTurnKeys)
            assertTrue(arte.trimActive(turnFlickEnabled = false))
            assertTrue(arte.trimActive(turnFlickEnabled = true))
            assertFalse(arte.trim!!.needsTurnFlick)
            // The QWERTY mobile table: "xtu" = っ, not the flick table's codes.
            assertEquals(KeyAction.MozcSequence(intArrayOf('x'.code, 't'.code, 'u'.code)), arte.trim!!.action)
            assertEquals(ArteLayout.TRIM_ACTION, arte.trim!!.action)
            assertNotEquals(TurnTables.TRIM_ACTION, arte.trim!!.action)
        }
    }

    @Test
    fun otherLayoutsHaveNoTrim() {
        for (mode in KeyboardMode.entries) {
            // アルテ改, アルテ改2 and アルテ改3 have アルテ's trim (ArteKaiTest, ArteZigzagTest, ArteZigzag5Test).
            if (mode == KeyboardMode.KANA_FLICK || mode == KeyboardMode.KANA_ARTE || mode == KeyboardMode.KANA_ARTE_KAI ||
                mode == KeyboardMode.KANA_ARTE_ZIGZAG || mode == KeyboardMode.KANA_ARTE_ZIGZAG5
            ) {
                continue
            }
            for (switchKey in listOf(true, false)) {
                val l = layout(mode, switchKey)
                assertNull(mode.name, l.trim)
                assertFalse(mode.name, l.trimActive(turnFlickEnabled = true))
                assertFalse(mode.name, l.trimActive(turnFlickEnabled = false))
            }
        }
    }

    /** A layout that needs the turn flick also needs turn keys (as the old view rule did). */
    @Test
    fun needsTurnKeysToo() {
        val noTurnKeys = KeyboardLayout(
            rows = listOf(listOf(Key("a", KeyAction.MozcChar('a'.code)))),
            rowHeightDp = 54f,
            trim = TrimSpec(TurnTables.TRIM_ACTION, needsTurnFlick = true),
        )
        assertFalse(noTurnKeys.hasTurnKeys)
        assertFalse(noTurnKeys.trimActive(turnFlickEnabled = true))
    }

    @Test
    fun xtuIsSmallTsuInTheQwertyMobileTable() {
        val file = listOf(
            "../../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "../src/data/preedit/qwerty_mobile-hiragana.tsv",
            "src/data/preedit/qwerty_mobile-hiragana.tsv",
        ).map(::File).firstOrNull { it.isFile }
        assumeTrue("qwerty_mobile-hiragana.tsv not found from ${File(".").absolutePath}", file != null)
        val rows = file!!.readLines().map { it.split('\t') }.filter { it.size >= 2 }
        val xtu = rows.firstOrNull { it[0] == "xtu" }
        assertEquals(TurnTables.TRIM_OUTPUT, xtu?.get(1))
        // Nothing pending after it (no third column): the っ is complete.
        assertTrue(xtu!!.size < 3 || xtu[2].isEmpty())
    }
}
