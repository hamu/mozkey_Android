package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozkey.inputmethod.keyboard.KeyboardLayouts
import org.mozkey.inputmethod.keyboard.KeyboardMode

class KanaLayoutTest {

    @Test
    fun storedValues() {
        // The values stored before アルテ existed read as before.
        assertEquals(KanaLayout.FLICK, KanaLayout.fromStored(null))
        assertEquals(KanaLayout.FLICK, KanaLayout.fromStored("flick"))
        assertEquals(KanaLayout.QWERTY, KanaLayout.fromStored("qwerty"))
        assertEquals(KanaLayout.ARTE, KanaLayout.fromStored("arte"))
        // Unknown values: the old default.
        assertEquals(KanaLayout.FLICK, KanaLayout.fromStored(""))
        assertEquals(KanaLayout.FLICK, KanaLayout.fromStored("QWERTY"))
        assertEquals(KanaLayout.FLICK, KanaLayout.fromStored("godan"))
    }

    @Test
    fun roundTrip() {
        for (layout in KanaLayout.entries) assertEquals(layout, KanaLayout.fromStored(layout.stored))
        // "arte_kai" (アルテ改), then "arte_zigzag" (アルテ改2), then "arte_zigzag5" (アルテ改3) added after
        // the existing values; those are unchanged.
        assertEquals(
            listOf("flick", "qwerty", "arte", "arte_kai", "arte_zigzag", "arte_zigzag5"),
            KanaLayout.entries.map { it.stored },
        )
    }

    @Test
    fun modes() {
        assertEquals(KeyboardMode.KANA_FLICK, KanaLayout.FLICK.mode)
        assertEquals(KeyboardMode.KANA_QWERTY, KanaLayout.QWERTY.mode)
        assertEquals(KeyboardMode.KANA_ARTE, KanaLayout.ARTE.mode)
        for (layout in KanaLayout.entries) assertTrue(layout.mode.isKana)
    }

    @Test
    fun turnSettingRows() {
        assertTrue(KanaLayout.FLICK.turnSettingsApply)
        assertFalse(KanaLayout.QWERTY.turnSettingsApply)
        assertFalse(KanaLayout.ARTE.turnSettingsApply)
        assertTrue(KanaLayout.FLICK.trimSettingApplies(turnFlick = true))
        assertFalse(KanaLayout.FLICK.trimSettingApplies(turnFlick = false))
        assertFalse(KanaLayout.QWERTY.trimSettingApplies(turnFlick = true))
        assertFalse(KanaLayout.QWERTY.trimSettingApplies(turnFlick = false))
        // Phase 3: アルテ has the trim flick with the turn flick on or off (decision 8).
        assertTrue(KanaLayout.ARTE.trimSettingApplies(turnFlick = true))
        assertTrue(KanaLayout.ARTE.trimSettingApplies(turnFlick = false))
    }

    /** The setting row is active exactly where the keyboard recognizes the trim flick. */
    @Test
    fun trimRowFollowsTheKeyboard() {
        for (layout in KanaLayout.entries) {
            for (turnFlick in listOf(false, true)) {
                assertEquals(
                    "$layout turn=$turnFlick",
                    KeyboardLayouts.forMode(layout.mode).trimActive(turnFlick),
                    layout.trimSettingApplies(turnFlick),
                )
            }
        }
    }
}
