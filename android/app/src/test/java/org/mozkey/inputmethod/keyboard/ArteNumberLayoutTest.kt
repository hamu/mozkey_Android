package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The アルテ 10-key digits (design §6.5, decision 9; Phase 3). */
class ArteNumberLayoutTest {

    private val number = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_NUMBER)
    private val arte = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE)
    private val center: List<List<Key>> = number.rows.map { it.subList(1, 4) }
    private val backToKana = KeyAction.Function(FunctionKey.MODE_KANA)

    @Test
    fun sameFrameAsArte() {
        assertEquals(arte.rowHeightDp, number.rowHeightDp, 0f)
        assertEquals(4, number.rows.size)
        for ((r, row) in number.rows.withIndex()) {
            assertEquals(5, row.size)
            for (col in listOf(0, 4)) {
                val a = arte.rows[r][col]
                val n = row[col]
                assertEquals(a.label, n.label)
                assertEquals(a.action, n.action)
                assertEquals(a.repeatable, n.repeatable)
                assertTrue(n.functional)
            }
            assertEquals(ArteLayout.NUMBER_KEYS[r], row.subList(1, 4))
        }
        val noSwitch = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_NUMBER, showSwitchKey = false)
        assertEquals(KeyAction.Function(FunctionKey.NONE), noSwitch.rows[0][0].action)
    }

    @Test
    fun phoneOrderDigitsIntoTheComposition() {
        assertEquals(
            listOf("123", "456", "789", ".0/"),
            center.map { row -> row.joinToString("") { it.label } },
        )
        for (key in center.flatten()) {
            // Half-width, into the composition as is (like the turn flick digits).
            assertEquals(key.label, KeyAction.MozcAsIs(key.label), key.action)
            assertFalse(key.label, key.functional)
            assertNull(key.label, key.arte) // no strokes
            assertNull(key.label, key.turnRoot) // no turn flick
        }
    }

    @Test
    fun upAndDownGoBackToArte() {
        for (key in center.flatten()) {
            for (dir in listOf(Key.UP, Key.DOWN)) {
                val flick = key.flicks[dir]!!
                assertEquals(key.label, backToKana, flick.action)
                assertEquals("あ", flick.label)
                // Every key has them: no hint on the idle keys (the pressed key's bubbles show them).
                assertFalse(flick.hint)
            }
        }
    }

    @Test
    fun sideFlicksAreSymbols() {
        fun sides(label: String) = center.flatten().first { it.label == label }.flicks.let { f ->
            listOf(f[Key.LEFT], f[Key.RIGHT]).map { (it?.action as? KeyAction.MozcAsIs)?.text }
        }
        assertEquals(listOf(",", "-"), sides("."))
        assertEquals(listOf(":", "%"), sides("/"))
        for (d in "0123456789") assertEquals("$d", listOf(null, null), sides("$d"))
        for (key in center.flatten()) {
            for (dir in listOf(Key.LEFT, Key.RIGHT)) key.flicks[dir]?.let { assertTrue(it.hint) }
        }
    }

    @Test
    fun aKanaModeWithoutTrim() {
        assertTrue(KeyboardMode.KANA_ARTE_NUMBER.isKana)
        assertFalse(KeyboardMode.KANA_ARTE_NUMBER.isAlphabet)
        assertNull(number.trim)
        assertFalse(number.trimActive(turnFlickEnabled = true))
        assertFalse(number.trimActive(turnFlickEnabled = false))
    }

    /** Only アルテ's S leads here; no other layout has the switch. */
    @Test
    fun onlyArteSSwitches() {
        val switch = KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER)
        for (mode in KeyboardMode.entries) {
            val found = KeyboardLayouts.forMode(mode).rows.flatten().flatMap { key ->
                (listOf(key.action) + key.flicks.mapNotNull { it?.action }).filter { it == switch }.map { key.label }
            }
            // アルテ改 keeps S where it is, with the same switch (ArteKaiTest); アルテ改2's S has it too (ArteZigzagTest).
            // アルテ改3 has it on D's up flick, and a 123 key of its own in the left column (ArteZigzag5Test).
            val arteKeys = mode == KeyboardMode.KANA_ARTE || mode == KeyboardMode.KANA_ARTE_KAI ||
                mode == KeyboardMode.KANA_ARTE_ZIGZAG
            val want = when {
                arteKeys -> listOf("S")
                mode == KeyboardMode.KANA_ARTE_ZIGZAG5 -> listOf("123", "D")
                else -> emptyList()
            }
            assertEquals(mode.name, want, found)
        }
    }
}
