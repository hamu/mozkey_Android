package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⏎ held down (design notes commit-all-longpress-design.md §2). */
class EnterLongPressTest {

    @Test
    fun composingCommitsEverything() {
        assertEquals(EnterLongPress.Action.COMMIT_ALL, EnterLongPress.action(composing = true, engineReady = true))
    }

    @Test
    fun notComposingIsLeftToTheTap() {
        // Not taken: ⏎ fires on release, a line break or the editor action, as before.
        assertEquals(EnterLongPress.Action.NONE, EnterLongPress.action(composing = false, engineReady = true))
    }

    @Test
    fun noEngineIsLeftToTheTap() {
        // SUBMIT would not be sent; the tap path decides what ⏎ does.
        assertEquals(EnterLongPress.Action.NONE, EnterLongPress.action(composing = true, engineReady = false))
        assertEquals(EnterLongPress.Action.NONE, EnterLongPress.action(composing = false, engineReady = false))
    }
}
