package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlickCodesTest {

    private fun codes(text: String): String? = FlickCodes.encode(text)?.let { a -> String(CharArray(a.size) { a[it].toChar() }) }

    @Test
    fun plainKanaMatchTheLayout() {
        val layout = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK)
        var checked = 0
        for (key in layout.rows.flatten()) {
            if (!key.hasFlicks) continue
            assertEquals(key.label, listOf((key.action as KeyAction.MozcChar).code), FlickCodes.encode(key.label)?.toList())
            for (flick in key.flicks.filterNotNull()) {
                val code = (flick.action as KeyAction.MozcChar).code
                assertEquals(flick.label, listOf(code), FlickCodes.encode(flick.label)?.toList())
                checked++
            }
        }
        assertEquals(44, checked) // 11 flick keys × 4 flicks
    }

    @Test
    fun modifiedKana() {
        assertEquals("a[", codes("ぎ"))
        assertEquals("6]", codes("ぱ"))
        assertEquals("o]", codes("ぺ"))
        assertEquals("1`", codes("ぁ"))
        assertEquals(";[", codes("ゔ"))
        assertEquals("8`", codes("ゃ"))
        assertEquals("h`", codes("っ"))
        assertEquals("h[", codes("づ"))
        assertEquals("a^`;", codes("きょう"))
    }

    @Test
    fun unknownCharacters() {
        assertNull(FlickCodes.encode("A"))
        assertNull(FlickCodes.encode("き1"))
        assertNull(FlickCodes.encode(""))
    }
}
