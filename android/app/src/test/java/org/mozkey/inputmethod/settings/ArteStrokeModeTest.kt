package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The アルテ stroke setting (design §17, decision 1): syllable by default, word on request. */
class ArteStrokeModeTest {

    @Test
    fun storedValues() {
        // Nothing stored (every install before this setting): the syllable swipe, as before.
        assertEquals(ArteStrokeMode.SYLLABLE, ArteStrokeMode.fromStored(null))
        assertEquals(ArteStrokeMode.SYLLABLE, ArteStrokeMode.fromStored("syllable"))
        assertEquals(ArteStrokeMode.WORD, ArteStrokeMode.fromStored("word"))
        assertEquals(ArteStrokeMode.SYLLABLE, ArteStrokeMode.fromStored(""))
        assertEquals(ArteStrokeMode.SYLLABLE, ArteStrokeMode.fromStored("WORD"))
        for (mode in ArteStrokeMode.entries) assertEquals(mode, ArteStrokeMode.fromStored(mode.stored))
    }

    /** The row is active with アルテ only (greyed out like the turn flick rows otherwise). */
    @Test
    fun rowAppliesToArteOnly() {
        assertTrue(KanaLayout.ARTE.arteSettingsApply)
        assertFalse(KanaLayout.FLICK.arteSettingsApply)
        assertFalse(KanaLayout.QWERTY.arteSettingsApply)
    }
}
