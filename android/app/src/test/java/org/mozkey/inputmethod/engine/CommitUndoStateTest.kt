package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitUndoStateTest {

    private fun committed(vararg texts: String): CommitUndoState {
        val state = CommitUndoState()
        for (text in texts) state.onOutput(undoAvailable = true, committedText = text)
        return state
    }

    // ------------------------------------------------------------ outputs

    @Test
    fun commitWithUndoAvailableIsRemembered() {
        val state = committed("今日は")
        assertEquals(1, state.depth)
        assertEquals("今日は", state.top?.text)
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
    }

    @Test
    fun commitWithoutUndoAvailableIsNotRemembered() {
        // Typing on during a conversion commits it, but Mozc clears its stack.
        val state = CommitUndoState()
        state.onOutput(undoAvailable = false, committedText = "今日は")
        assertEquals(0, state.depth)
        assertNull(state.top)
    }

    @Test
    fun outputWithoutUndoAvailableForgetsEverything() {
        val state = committed("今日", "は")
        state.onOutput(undoAvailable = false, committedText = null)
        assertEquals(0, state.depth)
    }

    @Test
    fun outputWithoutCommitKeepsTheStack() {
        // A live conversion callback, a candidate focus change: nothing committed.
        val state = committed("今日")
        state.onOutput(undoAvailable = true, committedText = null)
        assertEquals(1, state.depth)
    }

    @Test
    fun emptyCommitInvalidates() {
        val state = committed("今日")
        state.onOutput(undoAvailable = true, committedText = "")
        assertEquals(0, state.depth)
    }

    @Test
    fun recordedReadingIsKeptWithTheCommit() {
        val state = CommitUndoState()
        state.onOutput(undoAvailable = true, committedText = "今日は", recordedReading = "きょうは")
        assertEquals(CommitUndoState.Commit("今日は", "きょうは"), state.top)
    }

    @Test
    fun segmentByCommitsStackAndPopInReverse() {
        // Three segments committed one by one with Enter: undone last first.
        val state = committed("私は", "今日", "行く")
        assertEquals(3, state.depth)
        assertEquals("行く", state.popForUndo()?.text)
        assertEquals("今日", state.popForUndo()?.text)
        assertEquals("私は", state.top?.text)
        assertEquals("私は", state.popForUndo()?.text)
        assertNull(state.popForUndo())
        assertEquals(0, state.depth)
    }

    @Test
    fun depthIsCappedAtMozcsLimit() {
        val state = CommitUndoState()
        repeat(CommitUndoState.MAX_DEPTH + 3) { state.onOutput(true, "語$it") }
        assertEquals(CommitUndoState.MAX_DEPTH, state.depth)
        assertEquals("語${CommitUndoState.MAX_DEPTH + 2}", state.top?.text)
    }

    @Test
    fun invalidateStaysUntilTheNextCommit() {
        val state = committed("今日")
        state.invalidate()
        assertEquals(0, state.depth)
        // Nothing but a new commit makes it available again.
        state.onOutput(true, null)
        state.onCursorReport(5, 5, composing = false)
        assertEquals(0, state.depth)
        state.onOutput(true, "明日")
        assertEquals(1, state.depth)
        assertEquals("明日", state.top?.text)
    }

    // ------------------------------------------------------------ cursor reports

    @Test
    fun firstReportAfterCommitBecomesTheAnchor() {
        val state = committed("今日")
        state.onCursorReport(12, 12, composing = false)
        assertEquals(12, state.anchor)
        state.onCursorReport(12, 12, composing = false)
        assertEquals(1, state.depth)
    }

    @Test
    fun reportAtAnotherPlaceInvalidates() {
        val state = committed("今日")
        state.onCursorReport(12, 12, composing = false)
        state.onCursorReport(3, 3, composing = false)
        assertEquals(0, state.depth)
    }

    @Test
    fun selectionInvalidates() {
        val state = committed("今日")
        state.onCursorReport(12, 12, composing = false)
        state.onCursorReport(10, 12, composing = false)
        assertEquals(0, state.depth)
    }

    @Test
    fun selectionAsFirstReportInvalidates() {
        val state = committed("今日")
        state.onCursorReport(10, 12, composing = false)
        assertEquals(0, state.depth)
    }

    @Test
    fun unknownCursorInvalidates() {
        val state = committed("今日")
        state.onCursorReport(-1, -1, composing = false)
        assertEquals(0, state.depth)
    }

    @Test
    fun reportsWithACompositionAreIgnored() {
        // Late reports of the preedit before the commit, or of the part still composed.
        val state = committed("今日")
        state.onCursorReport(20, 20, composing = true)
        state.onCursorReport(10, 15, composing = true)
        assertEquals(1, state.depth)
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
        state.onCursorReport(12, 12, composing = false)
        assertEquals(12, state.anchor)
    }

    @Test
    fun aNewCommitForgetsTheOldAnchor() {
        val state = committed("今日")
        state.onCursorReport(12, 12, composing = false)
        state.onOutput(true, "は")
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
        state.onCursorReport(13, 13, composing = false)
        assertEquals(2, state.depth)
        assertEquals(13, state.anchor)
    }

    @Test
    fun undoAndOwnDeletionForgetTheAnchor() {
        val state = committed("私は", "今日")
        state.onCursorReport(14, 14, composing = false)
        state.popForUndo()
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
        // The deletion moves the cursor: the report at the new place is not foreign.
        state.onCursorReport(12, 12, composing = false)
        assertEquals(1, state.depth)
        assertEquals(12, state.anchor)
        state.expectCursorMove()
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
    }

    @Test
    fun reportsWithNothingToUndoChangeNothing() {
        val state = CommitUndoState()
        state.onCursorReport(4, 4, composing = false)
        assertEquals(CommitUndoState.UNKNOWN, state.anchor)
        assertEquals(0, state.depth)
    }

    // ------------------------------------------------------------ chip

    @Test
    fun chipNeedsEveryCondition() {
        assertTrue(CommitUndoState.shouldOfferChip(true, true, true, true, 1))
        assertFalse("setting off", CommitUndoState.shouldOfferChip(false, true, true, true, 1))
        assertFalse("alphabet / symbols", CommitUndoState.shouldOfferChip(true, false, true, true, 1))
        assertFalse("password / TYPE_NULL", CommitUndoState.shouldOfferChip(true, true, false, true, 1))
        assertFalse("Mozc has nothing", CommitUndoState.shouldOfferChip(true, true, true, false, 1))
        assertFalse("IME saw no commit", CommitUndoState.shouldOfferChip(true, true, true, true, 0))
    }

    // ------------------------------------------------------------ check before UNDO

    @Test
    fun editorEndingInTheCommitMatches() {
        assertTrue(CommitUndoState.matchesEditor("昨日と今日は", "", "今日は", ""))
        assertTrue(CommitUndoState.matchesEditor("今日は", null, "今日は", ""))
    }

    @Test
    fun editorWithOtherTextDoesNotMatch() {
        assertFalse(CommitUndoState.matchesEditor("今日は\n", null, "今日は", ""))
        assertFalse(CommitUndoState.matchesEditor("今日わ", null, "今日は", ""))
        assertFalse(CommitUndoState.matchesEditor("日は", null, "今日は", ""))
        assertFalse(CommitUndoState.matchesEditor("", null, "今日は", ""))
    }

    @Test
    fun unreadableEditorDoesNotMatch() {
        assertFalse(CommitUndoState.matchesEditor(null, null, "今日は", ""))
    }

    @Test
    fun selectionDoesNotMatch() {
        assertFalse(CommitUndoState.matchesEditor("昨日と今日は", "今日は", "今日は", ""))
    }

    @Test
    fun emptyCommitNeverMatches() {
        assertFalse(CommitUndoState.matchesEditor("今日は", null, "", ""))
    }

    @Test
    fun surrogatePairsMatchWhole() {
        assertTrue(CommitUndoState.matchesEditor("a𠮷野家", null, "𠮷野家", ""))
        assertTrue(CommitUndoState.matchesEditor("x😀", null, "😀", ""))
        // Only the low half of the pair before the cursor.
        assertFalse(CommitUndoState.matchesEditor("\uDFB7野家", null, "𠮷野家", ""))
    }

    @Test
    fun secondUndoLooksBeforeThePreedit() {
        // After the first undo, "行く" is composed again right after the commit "今日".
        assertTrue(CommitUndoState.matchesEditor("私は今日行く", null, "今日", "行く"))
        // The cursor in the middle of the preedit: only the part left of it counts.
        assertTrue(CommitUndoState.matchesEditor("私は今日行", null, "今日", "行"))
        assertFalse(CommitUndoState.matchesEditor("私は今日行く", null, "今日", ""))
        assertFalse(CommitUndoState.matchesEditor("私は今日X行く", null, "今日", "行く"))
    }

    // ------------------------------------------------------------ check of Mozc's answer

    @Test
    fun deletionOfExactlyTheCommitMatches() {
        assertTrue(CommitUndoState.deletionMatches(true, -3, 3, "今日は"))
    }

    @Test
    fun deletionIsCountedInCodePoints() {
        // "𠮷野家" is 4 UTF-16 units but 3 characters for Mozc (Util::CharsLen).
        assertTrue(CommitUndoState.deletionMatches(true, -3, 3, "𠮷野家"))
        assertFalse(CommitUndoState.deletionMatches(true, -4, 4, "𠮷野家"))
        assertTrue(CommitUndoState.deletionMatches(true, -2, 2, "😀😀"))
    }

    @Test
    fun otherDeletionsDoNotMatch() {
        assertFalse("no deletion", CommitUndoState.deletionMatches(false, 0, 0, "今日は"))
        assertFalse("other length", CommitUndoState.deletionMatches(true, -2, 2, "今日は"))
        assertFalse("cursor offset", CommitUndoState.deletionMatches(true, -4, 3, "今日は"))
        assertFalse("empty", CommitUndoState.deletionMatches(true, 0, 0, ""))
    }
}
