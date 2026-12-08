package org.mozkey.inputmethod.keyboard

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Turn flick recognizer for one touch on one key: splits the finger's path into
 * segments (first direction → turn → second direction → …) and walks the key's
 * [TurnNode] tree accordingly. Plain Kotlin without Android types, so it can be
 * unit tested with synthetic paths; the view feeds it every touch point
 * (historical points included) in pixels with their event times.
 *
 * Rules (design notes §3):
 *  - First segment: like the plain flick, decided by the offset from the touch-down
 *    point (box of [Thresholds.flick]), four 90° sectors; a root with diagonal
 *    children (あ段 targets such as が) also gets ±[DIAGONAL_HALF_DEG] diagonal sectors.
 *    The first segment may be re-aimed, and moving back near the touch-down point
 *    selects the tap again, until a turn happens.
 *  - Each segment keeps a pivot: its farthest point along the segment direction,
 *    advanced only while the finger keeps within [BEND_DEG] of that direction.
 *  - Turn: the offset from the pivot is at least [Thresholds.turn] long, bends at
 *    least [BEND_DEG] away from the segment direction and lies within [SNAP_DEG] of
 *    one of the current node's children (only existing targets are candidates).
 *  - Cooldown: after a turn the new segment must advance [COOLDOWN_FACTOR] ×
 *    [Thresholds.turn] before it can turn again.
 *  - Undo: moving back nearly opposite ([REVERSE_DEG]) the segment direction by
 *    [Thresholds.turn] returns to the parent node (one level per move back).
 *  - Release: turns and undos decided in the last [RELEASE_IGNORE_MS] before the
 *    finger lifts are rolled back, so a slip while lifting does not change the kana.
 *    The first direction is not rolled back, so very fast flicks still count.
 *
 * Nodes with [TurnNode.cellMode] (the い段 and below, design notes §13.2) use
 * [stepCell] instead, which tells corners from cells 45° apart: bends are measured
 * from the actual heading of the segment, children are picked by direction from the
 * pivot, and moving back to where the turn happened returns to the parent. The
 * reverse child (ゃ) is not a turn from the pivot but a place: the far side of the
 * touch-down point (see [stepCell]). All other nodes keep the rules above unchanged.
 */
class TurnEngine(private val root: TurnNode, var thresholds: TurnEngine.Thresholds) {

    /** Distances in pixels. */
    class Thresholds(val flick: Float, val turn: Float, val noise: Float)

    /** One segment of the path. Immutable, so a copy of the stack is a snapshot. */
    private class Segment(
        val node: TurnNode,
        /** Direction of this segment; null for the root (no movement yet). */
        val dir: Dir8?,
        val pivotX: Float,
        val pivotY: Float,
        /** Where the segment began (the point where its turn was recognized). */
        val startX: Float,
        val startY: Float,
        /** True until the segment has advanced far enough to allow the next turn. */
        val cooling: Boolean,
        /**
         * Cell rules only: the parent's pivot when this segment was turned into (where
         * the turn happened). NaN where unused; first segments measure from the
         * touch-down point instead.
         */
        val originX: Float = Float.NaN,
        val originY: Float = Float.NaN,
    )

    /** A turn or undo, with the state just before it (for the release rollback). */
    private class Event(val time: Long, val before: List<Segment>)

    private val stack = ArrayList<Segment>()
    private val events = ArrayList<Event>()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f

    /** The node that would be entered if the finger lifted now. */
    val node: TurnNode get() = stack.lastOrNull()?.node ?: root

    /** Number of segments so far: 0 = tap, 1 = plain flick, 2+ = after turns. */
    val depth: Int get() = (stack.size - 1).coerceAtLeast(0)

    val atRoot: Boolean get() = depth == 0

    /**
     * Cell rules: the first-direction node (き) the finger last came back to the tap
     * from, if it has a reverse child (ゃ). Going on to the far side of the touch-down
     * point then selects that child; leaving the tap any other way forgets it.
     */
    private var tapFrom: TurnNode? = null

    /** Nodes from the root to the current one. */
    fun path(): List<TurnNode> = if (stack.isEmpty()) listOf(root) else stack.map { it.node }

    fun down(x: Float, y: Float, time: Long) {
        stack.clear()
        events.clear()
        tapFrom = null
        stack.add(Segment(root, null, x, y, x, y, cooling = false))
        downX = x
        downY = y
        lastX = x
        lastY = y
    }

    /** Feeds one touch point. Returns true when the selected node changed. */
    fun move(x: Float, y: Float, time: Long): Boolean {
        if (stack.isEmpty()) return false
        // Ignore finger tremor.
        if (hypot(x - lastX, y - lastY) < thresholds.noise) return false
        lastX = x
        lastY = y
        val before = node
        if (depth == 0 && tapFrom != null && stepTapFrom(x, y, time)) return node !== before
        if (depth >= 1 && stack.last().node.cellMode) stepCell(x, y, time) else step(x, y, time)
        return node !== before
    }

    /**
     * The node to enter when the finger lifts at [time]. With a null [time] (the touch
     * is committed because another finger landed) nothing is rolled back.
     */
    fun release(time: Long?): TurnNode {
        if (time != null) {
            val limit = time - RELEASE_IGNORE_MS
            while (events.isNotEmpty() && events.last().time > limit) {
                val event = events.removeAt(events.lastIndex)
                stack.clear()
                stack.addAll(event.before)
            }
        }
        return node
    }

    private fun step(x: Float, y: Float, time: Long) {
        val t = thresholds
        val dx = x - downX
        val dy = y - downY

        // Before any turn, coming back near the touch-down point means the tap,
        // exactly as with plain flicks.
        if (depth <= 1 && abs(dx) < t.flick && abs(dy) < t.flick) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            return
        }

        if (depth == 0) {
            val dir = classifyFirst(dx, dy)
            // A direction without a target stays on the tap, as with plain flicks.
            val child = root.children[dir] ?: return
            stack.add(Segment(child, dir, x, y, x, y, cooling = false))
            return
        }

        var seg = stack.last()
        val dir = seg.dir ?: return

        // 1. Advance the pivot while the finger keeps going the segment's way.
        val wx = x - seg.pivotX
        val wy = y - seg.pivotY
        if (wx * dir.dx + wy * dir.dy > 0f && angleBetween(wx, wy, dir) < BEND_DEG) {
            val advanced = (x - seg.startX) * dir.dx + (y - seg.startY) * dir.dy
            val cooling = seg.cooling && advanced < t.turn * COOLDOWN_FACTOR
            seg = Segment(seg.node, dir, x, y, seg.startX, seg.startY, cooling)
            stack[stack.lastIndex] = seg
        }

        // 2. Turn or undo, judged on the offset from the pivot.
        val vx = x - seg.pivotX
        val vy = y - seg.pivotY
        if (hypot(vx, vy) >= t.turn) {
            val bend = angleBetween(vx, vy, dir)
            if (bend >= REVERSE_DEG && depth >= 2) {
                record(time)
                stack.removeAt(stack.lastIndex)
                val parent = stack.last()
                stack[stack.lastIndex] = Segment(parent.node, parent.dir, x, y, x, y, cooling = false)
                return
            }
            if (bend >= BEND_DEG && !seg.cooling) {
                val target = snap(seg.node, vx, vy)
                if (target != null) {
                    record(time)
                    stack.add(Segment(seg.node.children.getValue(target), target, x, y, x, y, cooling = true))
                    return
                }
            }
        }

        // 3. Until a turn, the first segment may be re-aimed (as plain flicks may),
        //    once the finger is farther out than the pivot in another sector.
        if (depth == 1) {
            val newDir = classifyFirst(dx, dy)
            if (newDir != dir && hypot(dx, dy) > hypot(seg.pivotX - downX, seg.pivotY - downY)) {
                val child = root.children[newDir]
                if (child == null) stack.removeAt(1) else stack[1] = Segment(child, newDir, x, y, x, y, cooling = false)
            }
        }
    }

    /**
     * The cell rules (design notes §13.2.3, §13.10) for a segment whose node has
     * [TurnNode.cellMode]. Checked in this order, the first that applies wins:
     *  0. on the reverse child (ゃ) of the first segment: see [stepReverseCell],
     *  1. first segment: back near the touch-down point = tap,
     *  2. first segment: on the far side of the touch-down point (beyond the tap box,
     *     where the opposite flick would be) = the reverse child (ゃ), if any,
     *  3. advance the pivot (within [CELL_BEND_DEG] of the heading and [BEND_DEG] of
     *     the segment direction),
     *  4. deeper segments: back within [BACK_FACTOR] × turn of where the turn happened
     *     = parent,
     *  5. select a child: the offset from the pivot is at least the turn distance,
     *     bends at least [CELL_BEND_DEG] from the heading and lies in the child's
     *     sector (on the first segment, not the reverse child: that one is rule 2),
     *  6. deeper segments: moving back nearly opposite = parent (as the plain rules),
     *  7. first segment: re-aim the first direction (as the plain rules).
     *
     * So along the first direction's line the finger chooses by position: き on the
     * near side, the tap in the box, ゃ on the far side. There is no lock: moving
     * back a little, or drifting while heading for ゅ / ょ, never selects ゃ.
     */
    private fun stepCell(x: Float, y: Float, time: Long) {
        val t = thresholds
        val dx = x - downX
        val dy = y - downY
        val first = depth == 1
        var seg = stack.last()
        val dir = seg.dir ?: return

        // 0. The reverse child of the first segment is chosen by position, not by turns.
        if (depth == 2 && isReverse(dir, stack[1].dir ?: return)) {
            stepReverseCell(x, y, time)
            return
        }

        // 1. Tap, as with plain flicks.
        if (first && inTapBox(dx, dy)) {
            tapFrom = if (reverseChildKey(seg.node, dir) != null) seg.node else null
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            return
        }

        // 2. ゃ: the finger got to the far side of the touch-down point.
        if (first) {
            val reverse = reverseChildKey(seg.node, dir)
            if (reverse != null && onFarSide(dx, dy, dir)) {
                record(time)
                enterReverseCell(reverse, x, y)
                return
            }
        }

        // 3. Advance the pivot while the finger keeps going the way it has been going.
        val ox = if (first) downX else seg.originX
        val oy = if (first) downY else seg.originY
        val wx = x - seg.pivotX
        val wy = y - seg.pivotY
        if (wx * dir.dx + wy * dir.dy > 0f && angleBetween(wx, wy, dir) < BEND_DEG &&
            angleDiff(angleOf(wx, wy), heading(seg, ox, oy)) < CELL_BEND_DEG
        ) {
            val advanced = (x - seg.startX) * dir.dx + (y - seg.startY) * dir.dy
            val cooling = seg.cooling && advanced < t.turn * COOLDOWN_FACTOR
            seg = Segment(seg.node, dir, x, y, seg.startX, seg.startY, cooling, seg.originX, seg.originY)
            stack[stack.lastIndex] = seg
        }

        // 4. Back to the parent by returning to where the turn happened.
        if (!first && hypot(x - ox, y - oy) < BACK_FACTOR * t.turn) {
            popToParent(x, y, time)
            return
        }

        // 5. Select a child, judged on the offset from the pivot.
        val vx = x - seg.pivotX
        val vy = y - seg.pivotY
        if (hypot(vx, vy) >= t.turn) {
            val h = heading(seg, ox, oy)
            if (angleDiff(angleOf(vx, vy), h) >= CELL_BEND_DEG && !seg.cooling) {
                val target = pickCell(seg.node, dir, vx, vy, allowReverse = !first)
                if (target != null) {
                    record(time)
                    stack.add(
                        Segment(
                            seg.node.children.getValue(target), target, x, y, x, y, cooling = true,
                            originX = seg.pivotX, originY = seg.pivotY,
                        )
                    )
                    return
                }
            }
            // 6. Undo by moving back nearly opposite, as with the plain rules.
            if (!first && angleBetween(vx, vy, dir) >= REVERSE_DEG) {
                popToParent(x, y, time)
                return
            }
        }

        // 7. Re-aim the first direction, as with the plain rules.
        if (first) {
            val newDir = classifyFirst(dx, dy)
            if (newDir != dir && hypot(dx, dy) > hypot(seg.pivotX - downX, seg.pivotY - downY)) {
                val child = root.children[newDir]
                if (child == null) stack.removeAt(1) else stack[1] = Segment(child, newDir, x, y, x, y, cooling = false)
            }
        }
    }

    /**
     * On the reverse child (ゃ) of the first segment, which is held only while the
     * finger stays on the far side (ゃ has no children). Back in the tap box = tap
     * (from where ゃ is again one move away); anywhere else outside the box the first
     * direction is chosen afresh as with the plain rules (back left = き, up = く, …).
     */
    private fun stepReverseCell(x: Float, y: Float, time: Long) {
        val dx = x - downX
        val dy = y - downY
        val firstSeg = stack[1]
        val firstDir = firstSeg.dir ?: return
        if (inTapBox(dx, dy)) {
            // Not recorded, as coming back to the tap is not with the plain rules.
            tapFrom = firstSeg.node
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            return
        }
        if (!onFarSide(dx, dy, firstDir)) {
            record(time)
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            step(x, y, time) // at the root: classifies the first direction only
        }
    }

    /**
     * At the tap after coming back from [tapFrom]: going on to its far side = ゃ
     * (returns true). Leaving the tap box any other way forgets [tapFrom] and leaves
     * the point to the plain rules (returns false).
     */
    private fun stepTapFrom(x: Float, y: Float, time: Long): Boolean {
        val dx = x - downX
        val dy = y - downY
        if (inTapBox(dx, dy)) return false
        val node = tapFrom ?: return false
        tapFrom = null
        val dir = root.children.entries.firstOrNull { it.value === node }?.key ?: return false
        val reverse = reverseChildKey(node, dir) ?: return false
        if (!onFarSide(dx, dy, dir)) return false
        record(time) // rolled back, this is the tap again
        stack.add(Segment(node, dir, downX, downY, downX, downY, cooling = false))
        enterReverseCell(reverse, x, y)
        return true
    }

    /** Pushes the reverse child [key] of the first-segment node (the stack is root + that node). */
    private fun enterReverseCell(key: Dir8, x: Float, y: Float) {
        val seg = stack[1]
        stack.add(
            Segment(
                seg.node.children.getValue(key), key, x, y, x, y, cooling = true,
                originX = seg.pivotX, originY = seg.pivotY,
            )
        )
    }

    private fun inTapBox(dx: Float, dy: Float): Boolean = abs(dx) < thresholds.flick && abs(dy) < thresholds.flick

    /**
     * The offset (dx, dy) from the touch-down point lies on the far side from the
     * first direction [dir]: outside the tap box and within [FAR_SIDE_HALF_DEG] of the
     * opposite direction (where the opposite plain flick would be).
     */
    private fun onFarSide(dx: Float, dy: Float, dir: Dir8): Boolean =
        !inTapBox(dx, dy) && angleDiff(angleOf(dx, dy), dir.angle + 180f) <= FAR_SIDE_HALF_DEG

    /** Leaves the current segment; the parent starts over from (x, y). */
    private fun popToParent(x: Float, y: Float, time: Long) {
        record(time)
        stack.removeAt(stack.lastIndex)
        val parent = stack.last()
        stack[stack.lastIndex] =
            Segment(
                parent.node, parent.dir, x, y, x, y, cooling = false,
                originX = parent.originX, originY = parent.originY,
            )
    }

    /** Direction the segment actually went: from its origin to its pivot (its own direction if too short). */
    private fun heading(seg: Segment, ox: Float, oy: Float): Float {
        val hx = seg.pivotX - ox
        val hy = seg.pivotY - oy
        if (hx.isNaN() || hy.isNaN() || hypot(hx, hy) < 1e-3f) return seg.dir?.angle ?: 0f
        return angleOf(hx, hy)
    }

    /** The child direction of [node] opposite to [dir] (ゃ after a left flick), if any. */
    private fun reverseChildKey(node: TurnNode, dir: Dir8): Dir8? = node.children.keys.firstOrNull { isReverse(it, dir) }

    /**
     * The cell-mode child of [node] whose sector contains the direction of (vx, vy),
     * closest to its center; the reverse child only with [allowReverse].
     */
    private fun pickCell(node: TurnNode, dir: Dir8, vx: Float, vy: Float, allowReverse: Boolean): Dir8? {
        val angle = angleOf(vx, vy)
        var best: Dir8? = null
        var bestDiff = Float.MAX_VALUE
        for ((key, child) in node.children) {
            if (!allowReverse && isReverse(key, dir)) continue
            val center = child.accept?.centerDeg ?: key.angle
            val half = child.accept?.halfDeg ?: SNAP_DEG
            val diff = angleDiff(angle, center)
            if (diff <= half && diff < bestDiff) {
                best = key
                bestDiff = diff
            }
        }
        return best
    }

    private fun record(time: Long) {
        events.add(Event(time, ArrayList(stack)))
    }

    /** First-segment direction of an offset from the touch-down point (outside the tap box). */
    private fun classifyFirst(dx: Float, dy: Float): Dir8 {
        val angle = angleOf(dx, dy)
        for (dir in root.children.keys) {
            if (dir.isDiagonal && angleDiff(angle, dir.angle) <= DIAGONAL_HALF_DEG) return dir
        }
        // Same rule as the plain flick (ties go horizontal).
        return if (abs(dx) >= abs(dy)) {
            if (dx < 0) Dir8.W else Dir8.E
        } else {
            if (dy < 0) Dir8.N else Dir8.S
        }
    }

    /** The child of [node] closest to the direction of (vx, vy), if within [SNAP_DEG]. */
    private fun snap(node: TurnNode, vx: Float, vy: Float): Dir8? {
        val angle = angleOf(vx, vy)
        val best = node.children.keys.minByOrNull { angleDiff(angle, it.angle) } ?: return null
        return if (angleDiff(angle, best.angle) <= SNAP_DEG) best else null
    }

    companion object {
        /** Turn distance = this × flick threshold (then clamped). The one knob for turn sensitivity. */
        const val TURN_FACTOR = 0.8f
        const val MIN_TURN_DP = 12f
        const val MAX_TURN_DP = 28f

        /** Smaller direction changes are wobble within a segment. */
        const val BEND_DEG = 45f

        /** How far a turn may miss a target's direction and still reach it. */
        const val SNAP_DEG = 40f

        /** Moving back at least this far from the segment direction undoes the last turn. */
        const val REVERSE_DEG = 150f

        /** Half width of the diagonal first-segment sectors (only where the root has a diagonal target). */
        const val DIAGONAL_HALF_DEG = 15f

        /** Share of the turn distance a new segment must advance before the next turn. */
        const val COOLDOWN_FACTOR = 0.5f

        /** Turns decided this shortly before the finger lifts are ignored. */
        const val RELEASE_IGNORE_MS = 40L

        /** Movements shorter than this are tremor, in dp. */
        const val NOISE_DP = 1.5f

        /**
         * Cell rules: within this angle of the actual heading the finger is going
         * straight on; it is also the least bend that selects a cell or corner.
         */
        const val CELL_BEND_DEG = 25f

        /**
         * Cell rules: half width of the far side (around the direction opposite to the
         * first one) where the reverse child (ゃ) is, as the plain flick's quadrants.
         */
        const val FAR_SIDE_HALF_DEG = 45f

        /** Cell rules: back within this × turn distance of where the turn happened = parent. */
        const val BACK_FACTOR = 0.5f

        /** Half width of the sector that accepts "う" after a small ゅ/ょ. */
        const val LONG_VOWEL_HALF_DEG = 50f

        /** A child direction opposite to the segment direction (ゃ after a left flick). */
        private fun isReverse(child: Dir8, dir: Dir8): Boolean = angleDiff(child.angle, dir.angle) >= REVERSE_DEG

        /** Turn distance in dp for a flick threshold in dp: clamp(0.8 × flick, 12, 28). */
        fun turnThresholdDp(flickThresholdDp: Float): Float =
            (TURN_FACTOR * flickThresholdDp).coerceIn(MIN_TURN_DP, MAX_TURN_DP)

        /** Angle of a screen-space vector in degrees, counterclockwise from east, in [0, 360). */
        fun angleOf(dx: Float, dy: Float): Float {
            val degrees = Math.toDegrees(atan2(-dy, dx).toDouble()).toFloat()
            return if (degrees < 0f) degrees + 360f else degrees
        }

        /** Unsigned difference of two angles in degrees, in [0, 180]. */
        fun angleDiff(a: Float, b: Float): Float {
            val d = abs(a - b) % 360f
            return if (d > 180f) 360f - d else d
        }

        private fun angleBetween(vx: Float, vy: Float, dir: Dir8): Float = angleDiff(angleOf(vx, vy), dir.angle)
    }
}
