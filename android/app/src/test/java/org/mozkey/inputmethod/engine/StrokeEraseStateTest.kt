package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ⌫ flick that erases the last アルテ stroke whole (design §22). */
class StrokeEraseStateTest {

    private fun written(vararg words: String) = FakeStrokeMozc().apply {
        for (word in words) strokeWord(word)
        renderAll()
    }

    // ------------------------------------------------------------ erasing

    @Test
    fun theLastStrokeGoesWhole() {
        val mozc = written("きょうと")
        assertEquals("きょうと", mozc.state.erasable()?.text)
        assertEquals(4, mozc.state.erasable()?.length)
        mozc.backspaceDown()
        mozc.renderAll()
        // The ⌫ of the touch-down took one; the flick sends the other three.
        assertEquals("きょう", mozc.composer)
        assertEquals(3, mozc.state.requestErase())
    }

    @Test
    fun aFlickErasesTheLastStrokeAndTheNextOneTheStrokeBefore() {
        val mozc = written("きょうと", "いきたい")
        mozc.committed = "昨日"
        mozc.eraseStroke()
        assertEquals("きょうと", mozc.composer)
        assertEquals("きょうと", mozc.state.erasable()?.text)
        mozc.eraseStroke()
        assertEquals("", mozc.composer)
        assertEquals("昨日", mozc.committed)
        assertEquals(0, mozc.dropped)
        // Nothing left to erase: ⌫ is a plain ⌫ again (and deletes committed text, as always).
        assertNull(mozc.state.erasable())
        mozc.eraseStroke()
        assertEquals("昨", mozc.committed)
    }

    @Test
    fun theFlickMayComeBeforeTheBackspaceIsAnswered() {
        val mozc = written("きょうと", "いきたい")
        mozc.backspaceDown()
        assertEquals(0, mozc.state.requestErase().also { repeat(it) { mozc.backspace(false) } })
        mozc.renderAll()
        mozc.renderAll()
        assertEquals("きょうと", mozc.composer)
        assertEquals(0, mozc.pending)
    }

    @Test
    fun aSingleLetterStrokeIsJustTheBackspace() {
        val mozc = written("きょうと", "に")
        assertEquals("に", mozc.state.erasable()?.text)
        mozc.eraseStroke()
        assertEquals("きょうと", mozc.composer)
        assertEquals("きょうと", mozc.state.erasable()?.text)
    }

    @Test
    fun aStrokeEndingInPendingLettersGoesWithThem() {
        // A first consonant and Y alone ("ky") stay as letters in the composition.
        val mozc = FakeStrokeMozc()
        mozc.strokeWord("あさ")
        mozc.stroke("k", "y")
        mozc.renderAll()
        assertEquals("ky", mozc.state.erasable()?.text)
        mozc.eraseStroke()
        assertEquals("あさ", mozc.composer)
    }

    @Test
    fun strokesSentWhileOutputsAreOnTheirWayAreRecordedAsMozcShowsThem() {
        val mozc = FakeStrokeMozc()
        mozc.strokeWord("きょうと")
        mozc.strokeWord("いきたい")
        // Nothing can be erased while anything is on its way.
        assertNull(mozc.state.erasable())
        mozc.render()
        assertNull(mozc.state.erasable())
        mozc.renderAll()
        assertEquals("いきたい", mozc.state.erasable()?.text)
        mozc.eraseStroke()
        assertEquals("きょうと", mozc.state.erasable()?.text)
    }

    @Test
    fun aCommandBetweenTheBackspaceAndTheFlickDoesNotStopIt() {
        // Live conversion asks for APPLY_LIVE_CONVERSION ~228 ms after an output: during the flick.
        val mozc = written("きょうと", "いきたい")
        mozc.backspaceDown()
        mozc.renderAll()
        mozc.command()
        mozc.flick()
        mozc.renderAll()
        assertEquals("きょうと", mozc.composer)
    }

    // ------------------------------------------------------------ safety

    @Test
    fun aKeyTypedAfterTheStrokeStopsTheErase() {
        val mozc = written("きょうと")
        mozc.key("ね")
        mozc.renderAll()
        assertNull(mozc.state.erasable())
        // The flick is a plain ⌫: only "ね" goes.
        mozc.eraseStroke()
        assertEquals("きょうと", mozc.composer)
        // The composition is again what the stroke left: the next flick erases it.
        assertEquals("きょうと", mozc.state.erasable()?.text)
    }

    @Test
    fun aKeyBetweenTheBackspaceAndTheFlickStopsTheErase() {
        val mozc = written("きょうと")
        mozc.backspaceDown()
        mozc.key("ね")
        mozc.flick()
        mozc.renderAll()
        assertEquals("きょうね", mozc.composer)
    }

    @Test
    fun aStrokeJoiningALetterLeftPendingIsNotRecorded() {
        // "k" (a tap) + a stroke starting with "a": か, not "k" + "a…".
        val mozc = FakeStrokeMozc()
        mozc.key("k")
        mozc.renderAll()
        mozc.stroke("a", "さ")
        mozc.renderAll()
        assertEquals("かさ", mozc.composer)
        assertNull(mozc.state.erasable())
        assertEquals(0, mozc.state.size)
    }

    @Test
    fun noEraseDuringAConversion() {
        val mozc = written("きょうと")
        mozc.converting = true
        mozc.command()
        mozc.renderAll()
        assertNull(mozc.state.erasable())
        mozc.state.beforeBackspace()
        assertEquals(0, mozc.state.requestErase())
    }

    @Test
    fun noEraseWithTheCaretMovedIntoTheComposition() {
        val mozc = written("きょうと")
        mozc.caretMoved = true
        mozc.key("")
        mozc.renderAll()
        assertNull(mozc.state.erasable())
        // Back at the end, the composition is still the stroke's.
        mozc.caretMoved = false
        mozc.command()
        mozc.renderAll()
        assertEquals("きょうと", mozc.state.erasable()?.text)
    }

    @Test
    fun aStrokeMadeDuringAConversionIsNotRecorded() {
        val mozc = written("きょうと")
        mozc.converting = true
        mozc.command()
        mozc.renderAll()
        mozc.strokeWord("に")
        mozc.renderAll()
        assertEquals(1, mozc.state.size)
    }

    @Test
    fun theCommittedTextIsNeverReached() {
        // The composition is committed (a candidate) between the ⌫ and the flick.
        val mozc = written("きょうと")
        mozc.backspaceDown()
        mozc.commitCommand()
        mozc.flick()
        mozc.renderAll()
        assertEquals("きょう", mozc.committed)
        assertEquals(0, mozc.dropped)
        assertEquals(0, mozc.pending)
    }

    @Test
    fun theEndOfTheCompositionForgetsTheStrokes() {
        val mozc = written("きょうと", "いきたい")
        mozc.commitCommand()
        mozc.renderAll()
        assertEquals(0, mozc.state.size)
        mozc.strokeWord("に")
        mozc.renderAll()
        mozc.eraseStroke()
        mozc.eraseStroke()
        // The second flick is a plain ⌫ on the committed text, as without the feature.
        assertEquals("きょうといきた", mozc.committed)
        assertEquals(0, mozc.dropped)
    }

    @Test
    fun resetForgetsEverything() {
        val mozc = written("きょうと")
        mozc.abandon()
        assertNull(mozc.state.erasable())
        assertEquals(0, mozc.state.size)
        mozc.strokeWord("いく")
        mozc.renderAll()
        assertEquals("いく", mozc.state.erasable()?.text)
    }

    @Test
    fun onlyTheNewestStrokesAreKept() {
        val mozc = FakeStrokeMozc(StrokeEraseState(capacity = 3))
        for (word in listOf("あ", "い", "う", "え", "お")) mozc.strokeWord(word)
        mozc.renderAll()
        assertEquals(3, mozc.state.size)
        repeat(3) { mozc.eraseStroke() }
        assertEquals("あい", mozc.composer)
        assertNull(mozc.state.erasable())
    }

    @Test
    fun aStrokeWithNothingSentLeavesNoTrace() {
        val state = StrokeEraseState()
        state.stroke { }
        assertNull(state.erasable())
        assertEquals(0, state.size)
    }

    // ------------------------------------------------------------ helpers

    @Test
    fun dropLastTakesOneCodePoint() {
        assertEquals("きょう", StrokeEraseState.dropLast("きょうと"))
        assertEquals("あ", StrokeEraseState.dropLast("あ𠮷"))
        assertEquals("", StrokeEraseState.dropLast(""))
        assertEquals(2, StrokeEraseState.Entry("あ", "あ𠮷か").length)
    }

    @Test
    fun theFlickIsToTheLeft() {
        val threshold = 18f
        assertTrue(StrokeEraseState.isEraseFlick(-18f, 0f, threshold))
        assertTrue(StrokeEraseState.isEraseFlick(-30f, 25f, threshold))
        assertFalse(StrokeEraseState.isEraseFlick(-17f, 0f, threshold))
        assertFalse(StrokeEraseState.isEraseFlick(-20f, -30f, threshold))
        assertFalse(StrokeEraseState.isEraseFlick(30f, 0f, threshold))
        assertFalse(StrokeEraseState.isEraseFlick(0f, 40f, threshold))
    }
}
