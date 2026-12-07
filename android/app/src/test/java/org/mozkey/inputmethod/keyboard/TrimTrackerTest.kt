package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic paths in "pixels" with 1 px = 1 dp and the default flick threshold (18 dp). */
class TrimTrackerTest {

    /** The character key area: x 100..400, y 0..300 (function key columns on both sides). */
    private val area = TrimTracker.Area(100f, 0f, 400f, 300f)
    private val thresholds = TrimTracker.Thresholds(flick = 18f, depth = TrimTracker.depthDp(18f)) // depth 9

    private fun tracker(downX: Float, downY: Float) = TrimTracker(area, thresholds, downX, downY)

    /** Moves in 1 px steps along a straight line, as the view would with batched points. */
    private fun TrimTracker.line(fromX: Float, fromY: Float, toX: Float, toY: Float): TrimTracker {
        val steps = maxOf(kotlin.math.abs(toX - fromX), kotlin.math.abs(toY - fromY)).toInt().coerceAtLeast(1)
        for (i in 1..steps) move(fromX + (toX - fromX) * i / steps, fromY + (toY - fromY) * i / steps)
        return this
    }

    @Test
    fun depthFollowsFlickThresholdWithinBounds() {
        assertEquals(9f, TrimTracker.depthDp(18f), 0.001f)
        assertEquals(6f, TrimTracker.depthDp(6f), 0.001f)
        assertEquals(6f, TrimTracker.depthDp(10f), 0.001f)
        assertEquals(11f, TrimTracker.depthDp(22f), 0.001f)
        assertEquals(14f, TrimTracker.depthDp(40f), 0.001f)
    }

    @Test
    fun tapStaysUnarmed() {
        val t = tracker(80f, 150f).line(80f, 150f, 84f, 152f)
        assertFalse(t.armed)
    }

    @Test
    fun moveFromLeftFunctionKeyIntoAreaArms() {
        val t = tracker(80f, 150f)
        t.line(80f, 150f, 108f, 150f) // 8 px inside: not deep enough
        assertFalse(t.armed)
        t.line(108f, 150f, 110f, 150f) // 10 px inside, 30 px moved
        assertTrue(t.armed)
    }

    @Test
    fun moveFromRightFunctionKeyIntoAreaArms() {
        val t = tracker(420f, 200f).line(420f, 200f, 380f, 200f)
        assertTrue(t.armed)
    }

    @Test
    fun depthAloneIsNotEnoughWhenTheFingerMovedLessThanTheFlickThreshold() {
        // Touch-down close to the border (in the gap); 12 px inside after only 14 px.
        val t = tracker(98f, 150f).line(98f, 150f, 112f, 150f)
        assertFalse(t.armed)
        t.line(112f, 150f, 117f, 150f) // now 19 px moved
        assertTrue(t.armed)
    }

    @Test
    fun movingAlongTheFunctionColumnNeverArms() {
        val t = tracker(50f, 20f).line(50f, 20f, 50f, 280f)
        assertFalse(t.armed)
    }

    @Test
    fun hysteresisKeepsArmedNearTheBorder() {
        val t = tracker(60f, 150f).line(60f, 150f, 130f, 150f)
        assertTrue(t.armed)
        t.line(130f, 150f, 105f, 150f) // 5 px inside: above depth × 0.5 = 4.5
        assertTrue(t.armed)
        t.line(105f, 150f, 104f, 150f) // 4 px inside: released
        assertFalse(t.armed)
        t.line(104f, 150f, 108f, 150f) // 8 px: below the full depth again
        assertFalse(t.armed)
        t.line(108f, 150f, 109f, 150f)
        assertTrue(t.armed)
    }

    @Test
    fun leavingTheAreaDisarms() {
        val t = tracker(60f, 150f).line(60f, 150f, 200f, 150f)
        assertTrue(t.armed)
        t.line(200f, 150f, 60f, 150f)
        assertFalse(t.armed)
    }

    @Test
    fun fromTheCandidateBarAboveTheKeyboard() {
        // The candidate bar is above the view: negative y.
        val t = tracker(250f, -22f)
        t.line(250f, -22f, 250f, 5f) // 5 px into the area
        assertFalse(t.armed)
        t.line(250f, 5f, 250f, 9f)
        assertTrue(t.armed)
    }

    @Test
    fun moveReportsOnlyChanges() {
        val t = tracker(60f, 150f)
        assertFalse(t.move(70f, 150f))
        assertTrue(t.move(150f, 150f))
        assertFalse(t.move(160f, 150f))
        assertTrue(t.move(60f, 150f))
        assertEquals(60f, t.x, 0f)
        assertEquals(150f, t.y, 0f)
    }

    @Test
    fun emptyAreaNeverArms() {
        val empty = TrimTracker.Area(0f, 0f, 0f, 0f)
        assertTrue(empty.isEmpty)
        val t = TrimTracker(empty, thresholds, 0f, 0f)
        assertFalse(t.move(100f, 100f))
        assertFalse(t.armed)
    }

    @Test
    fun trimActionTypesSmallTsu() {
        assertEquals(KeyAction.MozcSequence(intArrayOf('h'.code, '`'.code)), TurnTables.TRIM_ACTION)
    }
}
