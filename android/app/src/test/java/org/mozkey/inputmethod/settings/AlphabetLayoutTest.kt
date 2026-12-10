package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozkey.inputmethod.keyboard.KeyboardMode

class AlphabetLayoutTest {

    @Test
    fun storedValues() {
        assertEquals(AlphabetLayout.QWERTY, AlphabetLayout.fromStored(null))
        assertEquals(AlphabetLayout.QWERTY, AlphabetLayout.fromStored("qwerty"))
        assertEquals(AlphabetLayout.FLICK, AlphabetLayout.fromStored("flick"))
        assertEquals(AlphabetLayout.QWERTY, AlphabetLayout.fromStored("FLICK"))
        assertEquals(AlphabetLayout.QWERTY, AlphabetLayout.fromStored(""))
        assertEquals(AlphabetLayout.QWERTY, AlphabetLayout.fromStored("t9"))
    }

    @Test
    fun roundTrip() {
        for (layout in AlphabetLayout.entries) assertEquals(layout, AlphabetLayout.fromStored(layout.stored))
    }

    @Test
    fun modes() {
        assertEquals(KeyboardMode.ALPHABET, AlphabetLayout.QWERTY.mode)
        assertEquals(KeyboardMode.ALPHABET_FLICK, AlphabetLayout.FLICK.mode)
    }
}
