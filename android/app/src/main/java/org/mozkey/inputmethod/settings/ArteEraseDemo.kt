package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.engine.StrokeEraseState

/**
 * The script of the ⌫ flick animation on the help screen (design §22.5, [ArteEraseDemoView]):
 * the words written by [strokes] stand in the composition; the finger presses ⌫ (the
 * last character goes at once, as on the keyboard), flicks to the left (the bubble
 * turns to "… をまるごと消す"), and lifts: the rest of that stroke goes. Then the stroke
 * before it, the same way, until nothing is left; after a pause it starts over.
 *
 * Plain Kotlin: [frame] gives everything to draw at a time, so the test can check
 * the script against [StrokeEraseState] (what the keyboard really erases).
 */
class ArteEraseDemo(val strokes: List<String>) {

    /** The bubble above ⌫: the stroke a flick erases, [armed] once the flick is far enough. */
    class Bubble(val text: String, val armed: Boolean)

    /**
     * One moment: [segments] are what each stroke still has in the composition (one
     * underline each; an erased stroke is gone from the list), [target] the segment the
     * finger is erasing (-1 = none), [offset] how far the finger has moved left from the
     * middle of ⌫, in key widths.
     */
    class Frame(
        val segments: List<String>,
        val target: Int,
        val down: Boolean,
        val offset: Float,
        val bubble: Bubble?,
    )

    /** One loop, ms. */
    val duration: Long = IDLE_MS + (strokes.size - 1) * CYCLE_MS + LIFT_MS + END_MS

    /** When the finger lands on ⌫ for the [k]-th erase (0 = the last stroke). */
    fun downTime(k: Int): Long = IDLE_MS + k * CYCLE_MS

    fun liftTime(k: Int): Long = downTime(k) + LIFT_MS

    fun frame(now: Long): Frame {
        val t = now.coerceIn(0, duration - 1)
        for (k in strokes.indices) {
            val down = downTime(k)
            if (t < down) return idle(k)
            if (t < liftTime(k)) {
                val index = strokes.size - 1 - k
                val segments = strokes.subList(0, index) + StrokeEraseState.dropLast(strokes[index])
                val offset = offsetAt(t - down)
                // As on the keyboard: the bubble once the finger has started to the left.
                val bubble = if (offset >= HINT_OFFSET) Bubble(strokes[index], offset >= ARM_OFFSET) else null
                return Frame(segments, index, true, offset, bubble)
            }
        }
        return idle(strokes.size)
    }

    /** Before the [k]-th erase: the strokes not erased yet, untouched. */
    private fun idle(k: Int) = Frame(strokes.subList(0, strokes.size - k), -1, false, 0f, null)

    /** Still on ⌫, then a straight move to the left, then still until it lifts. */
    private fun offsetAt(sinceDown: Long): Float = when {
        sinceDown <= HOLD_MS -> 0f
        sinceDown >= HOLD_MS + MOVE_MS -> FLICK_OFFSET
        else -> FLICK_OFFSET * (sinceDown - HOLD_MS) / MOVE_MS
    }

    companion object {
        /** The example: two words, each written in one stroke. */
        val KYOUTO_IKITAI = ArteEraseDemo(listOf("きょうと", "いきたい"))

        /** The words stand before the first press. */
        const val IDLE_MS = 900L

        /** From one press to the next. */
        const val CYCLE_MS = 1500L

        /** On ⌫ before moving (the last letter is gone), then the move (well before the repeat, 400 ms). */
        const val HOLD_MS = 200L
        const val MOVE_MS = 240L

        /** Press to lift. */
        const val LIFT_MS = 700L

        /** Empty at the end, before it starts over. */
        const val END_MS = 1400L

        /** How far left the finger goes, and where the flick counts (the keyboard: 18 dp of a ~70 dp key). */
        const val FLICK_OFFSET = 0.8f
        const val ARM_OFFSET = 0.3f

        /** Where the bubble shows: a third of the flick distance (StrokeEraseState.HINT_FRACTION). */
        const val HINT_OFFSET = ARM_OFFSET * StrokeEraseState.HINT_FRACTION
    }
}
