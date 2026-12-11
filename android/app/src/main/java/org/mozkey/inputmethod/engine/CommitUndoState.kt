package org.mozkey.inputmethod.engine

/**
 * IME-side bookkeeping for the commit undo (確定アンドゥ, design notes
 * commit-undo-design.md §6), which itself is Mozc's `SessionCommand.UNDO`.
 *
 * Mozc keeps its undo stack across operations it never sees (Enter and the arrow
 * keys sent straight to the editor, a tap in the text, the app rewriting it). An
 * UNDO sent after one of those would delete whatever now precedes the cursor. So
 * the IME keeps its own record of the commits Mozc can take back, drops it on
 * anything Mozc does not see, and checks the editor before every UNDO:
 *
 * - [onOutput] follows every rendered output: a commit pushes its text; an output
 *   without `undo_available` empties the record.
 * - [onCursorReport] drops the record when the cursor moves away from where the
 *   last commit left it (the first report after a commit becomes the anchor).
 * - [invalidate] is called for every operation that bypasses Mozc.
 * - [matchesEditor] / [deletionMatches] are the checks before and after an UNDO.
 *
 * Plain Kotlin, no Android dependencies, so it is unit-tested on the JVM
 * (like `LatinWordTracker` and `CursorExpectation`).
 */
class CommitUndoState {

    /** One commit Mozc can take back: its text, and the phrase-history reading recorded for it. */
    data class Commit(val text: String, val recordedReading: String?)

    private val commits = ArrayDeque<Commit>()

    /** Cursor position after the last commit, from the first report that followed it; -1 = unknown. */
    var anchor = UNKNOWN
        private set

    /** The commit the next UNDO takes back, or null when nothing can be undone. */
    val top: Commit?
        get() = commits.lastOrNull()

    /** How many commits the IME can still take back (at most what Mozc reports). */
    val depth: Int
        get() = commits.size

    /**
     * A rendered output. [undoAvailable] is Mozc's `status.undo_available`;
     * [committedText] the text of `result` when the output commits, else null.
     * [recordedReading] is what phrase history recorded for that commit, if anything.
     */
    fun onOutput(undoAvailable: Boolean, committedText: String?, recordedReading: String? = null) {
        if (!undoAvailable) {
            invalidate()
            return
        }
        if (committedText != null) {
            if (committedText.isEmpty()) {
                invalidate()
                return
            }
            commits.addLast(Commit(committedText, recordedReading))
            while (commits.size > MAX_DEPTH) commits.removeFirst()
            // The cursor moves with the commit; the next report says where it ends up.
            anchor = UNKNOWN
        }
    }

    /**
     * A cursor report from the editor. [composing] is true when the report has a
     * composing region (those are watched by the composition itself and ignored here).
     */
    fun onCursorReport(selStart: Int, selEnd: Int, composing: Boolean) {
        if (commits.isEmpty() || composing) return
        if (selStart < 0 || selStart != selEnd) {
            invalidate()
            return
        }
        if (anchor == UNKNOWN) {
            anchor = selStart
        } else if (selStart != anchor) {
            invalidate()
        }
    }

    /** UNDO was sent for [top]: it is no longer on the stack whatever the answer. */
    fun popForUndo(): Commit? {
        anchor = UNKNOWN
        return commits.removeLastOrNull()
    }

    /** The IME itself moves the cursor (an UNDO deletes text): the next report is the new anchor. */
    fun expectCursorMove() {
        anchor = UNKNOWN
    }

    /** Forgets every commit: nothing can be undone until the next commit. */
    fun invalidate() {
        commits.clear()
        anchor = UNKNOWN
    }

    companion object {
        const val UNKNOWN = -1

        /** Mozc's own limit (`kMultipleUndoMaxSize` in session.cc). */
        const val MAX_DEPTH = 10

        /**
         * The chip is offered only when every condition holds: the setting, a kana
         * keyboard in a field where text may be rewritten, Mozc's `undo_available`,
         * and a commit the IME itself saw and still trusts.
         */
        fun shouldOfferChip(
            enabled: Boolean,
            kanaMode: Boolean,
            fieldAllowsRewrite: Boolean,
            undoAvailable: Boolean,
            depth: Int,
        ): Boolean = enabled && kanaMode && fieldAllowsRewrite && undoAvailable && depth > 0

        /**
         * Check before an UNDO: the editor has no selection, and the text right
         * before the cursor is [committed] followed by [preeditBeforeCursor] (the
         * part of the composition left of the cursor; empty when nothing is composed).
         * [before] is `getTextBeforeCursor(committed.length + preeditBeforeCursor.length + 1)`;
         * [selected] is `getSelectedText(0)`.
         */
        fun matchesEditor(
            before: CharSequence?,
            selected: CharSequence?,
            committed: String,
            preeditBeforeCursor: String,
        ): Boolean {
            if (committed.isEmpty()) return false
            if (!selected.isNullOrEmpty()) return false
            if (before == null) return false
            return before.endsWith(committed + preeditBeforeCursor)
        }

        /**
         * Check of Mozc's answer to an UNDO: it deletes exactly [committed], counted
         * in code points as Mozc does, ending at the start of the composition.
         * Otherwise Mozc's stack did not hold the commit the IME checked, and the
         * deletion must not be applied.
         */
        fun deletionMatches(hasDeletion: Boolean, offset: Int, length: Int, committed: String): Boolean {
            if (!hasDeletion) return false
            val codePoints = committed.codePointCount(0, committed.length)
            return codePoints > 0 && length == codePoints && offset == -codePoints
        }
    }
}
