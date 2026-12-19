package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozkey.inputmethod.engine.FakeStrokeMozc

/**
 * The ⌫ flick animation of the help (design §22.5) shows what the keyboard does: its
 * strokes are written into [FakeStrokeMozc] and erased with [StrokeEraseState] as the
 * service does, and every moment of the script matches.
 */
class ArteEraseDemoTest {

    private val demo = ArteEraseDemo.KYOUTO_IKITAI

    @Test
    fun theScriptErasesAsTheKeyboardDoes() {
        val mozc = FakeStrokeMozc()
        for (stroke in demo.strokes) mozc.strokeWord(stroke)
        mozc.renderAll()
        for (k in demo.strokes.indices) {
            val before = demo.frame(demo.downTime(k) - 1)
            assertEquals(mozc.composer, before.segments.joinToString(""))
            assertFalse(before.down)
            assertNull(before.bubble)
            // On ⌫, not moving yet: no bubble (as a plain tap).
            val held = demo.frame(demo.downTime(k) + 1)
            assertNull(held.bubble)
            // Started to the left: the bubble names what the keyboard would erase.
            val erasable = mozc.state.erasable()?.text
            val starting = demo.frame(demo.downTime(k) + ArteEraseDemo.HOLD_MS + 60)
            assertEquals(erasable, starting.bubble?.text)
            assertFalse(starting.bubble!!.armed)

            // On ⌫ the last letter goes at once, as on the keyboard.
            mozc.backspaceDown()
            mozc.renderAll()
            assertEquals(mozc.composer, held.segments.joinToString(""))
            assertEquals(demo.strokes.size - 1 - k, held.target)

            val flicked = demo.frame(demo.liftTime(k) - 1)
            assertTrue(flicked.bubble!!.armed)
            mozc.flick()
            mozc.renderAll()
            val after = demo.frame(demo.liftTime(k) + 1)
            assertEquals(mozc.composer, after.segments.joinToString(""))
            assertFalse(after.down)
        }
        assertEquals("", mozc.composer)
        assertTrue(demo.frame(demo.duration - 1).segments.isEmpty())
    }

    @Test
    fun theFlickCountsBeforeTheRepeatStarts() {
        // KeyboardView starts the repeat 400 ms after the press (REPEAT_START_MS).
        val armedAt = (demo.downTime(0)..demo.liftTime(0)).first { demo.frame(it).bubble?.armed == true }
        assertTrue(armedAt - demo.downTime(0) < 400)
        // And the finger shows on ⌫ a while before it moves (the hint bubble can be read).
        assertEquals(0f, demo.frame(demo.downTime(0) + ArteEraseDemo.HOLD_MS).offset)
    }

    @Test
    fun theFingerGoesLeftAndStays() {
        var last = 0f
        for (t in demo.downTime(0) until demo.liftTime(0)) {
            val offset = demo.frame(t).offset
            assertTrue(offset >= last)
            last = offset
        }
        assertEquals(ArteEraseDemo.FLICK_OFFSET, last)
    }

    @Test
    fun thePausedPictureIsTheArmedFlick() {
        // ArteEraseDemoView with the animations off stops here.
        val frame = demo.frame(demo.downTime(0) + ArteEraseDemo.LIFT_MS - 1)
        assertTrue(frame.down)
        assertTrue(frame.bubble!!.armed)
        assertEquals("いきたい", frame.bubble!!.text)
    }

    @Test
    fun itLoopsFromTheWrittenWords() {
        assertEquals(demo.strokes, demo.frame(0).segments)
        // Every stroke is erased, then it rests empty a while before starting over.
        assertTrue(demo.liftTime(demo.strokes.size - 1) + 1000 < demo.duration)
        assertTrue(demo.frame(demo.duration - 1).segments.isEmpty())
    }
}
