package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⏎ held down commits everything (design notes commit-all-longpress-design.md). The view
 * only runs the long-press timer for keys that fire on release (not the repeat keys),
 * and the service recognizes ⏎ by its action, so every keyboard must have exactly one
 * such ⏎: then the long press works the same on all of them, and a tap is never delayed.
 */
class EnterKeyLayoutTest {

    private fun enterKeys(layout: KeyboardLayout): List<Key> =
        layout.rows.flatten().filter { (it.action as? KeyAction.Function)?.key == FunctionKey.ENTER }

    @Test
    fun everyKeyboardHasOneReleaseFiredEnter() {
        for (mode in KeyboardMode.entries) {
            for (switchKey in listOf(true, false)) {
                val name = "$mode switchKey=$switchKey"
                val keys = enterKeys(KeyboardLayouts.forMode(mode, switchKey))
                assertEquals(name, 1, keys.size)
                val enter = keys.single()
                // Release-fired: the tap is sent on release, the long press at the timer.
                assertFalse(name, enter.repeatable)
                assertTrue(name, enter.functional)
                // No flicks: holding still is the only gesture, so nothing competes with it.
                assertFalse(name, enter.hasFlicks)
                assertNull(name, enter.turnRoot)
                // Not an アルテ key: no stroke engine takes the touch.
                assertNull(name, enter.arte)
            }
        }
    }
}
