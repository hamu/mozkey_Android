package org.mozkey.inputmethod.keyboard

import kotlin.math.hypot

/**
 * Trim flick recognizer for one touch that starts on the keyboard's outer edge
 * (a function key or the candidate bar) and moves into the character key area
 * (design notes §12.2.2). Plain Kotlin without Android types, so it can be unit
 * tested; the view feeds it every touch point (historical points included) in
 * pixels, in the same coordinates as [area].
 *
 * The touch is "armed" (a release types "っ") while both hold:
 *  1. the finger is inside [area] at least [Thresholds.depth] away from its border;
 *  2. the finger is at least [Thresholds.flick] away from the touch-down point.
 * Once armed, condition 1 only needs [HYSTERESIS_FACTOR] × depth, so the state
 * does not flicker on the border. There is no direction rule: entering the area
 * from the edge is inward by itself.
 */
class TrimTracker(
    private val area: Area,
    private val thresholds: Thresholds,
    private val downX: Float,
    private val downY: Float,
) {

    /** A rectangle as four floats (android.graphics.RectF does not work in host tests). */
    class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val isEmpty: Boolean get() = right <= left || bottom <= top

        /** Distance from (x, y) to the nearest border; negative outside. */
        fun inset(x: Float, y: Float): Float = minOf(x - left, right - x, y - top, bottom - y)
    }

    /** Distances in pixels. */
    class Thresholds(val flick: Float, val depth: Float)

    /** True when a release now would type "っ". */
    var armed = false
        private set

    /** The last point fed to [move]. */
    var x = downX
        private set
    var y = downY
        private set

    /** Feeds one touch point. Returns true when [armed] changed. */
    fun move(x: Float, y: Float): Boolean {
        this.x = x
        this.y = y
        val depth = if (armed) thresholds.depth * HYSTERESIS_FACTOR else thresholds.depth
        val now = area.inset(x, y) >= depth && hypot(x - downX, y - downY) >= thresholds.flick
        if (now == armed) return false
        armed = now
        return true
    }

    companion object {
        /** Depth into the character area = this × flick threshold (then clamped). */
        const val DEPTH_FACTOR = 0.5f
        const val MIN_DEPTH_DP = 6f
        const val MAX_DEPTH_DP = 14f

        /** Share of the depth an armed touch may keep while backing out toward the border. */
        const val HYSTERESIS_FACTOR = 0.5f

        /** Depth in dp for a flick threshold in dp: clamp(0.5 × flick, 6, 14). */
        fun depthDp(flickThresholdDp: Float): Float =
            (DEPTH_FACTOR * flickThresholdDp).coerceIn(MIN_DEPTH_DP, MAX_DEPTH_DP)
    }
}
