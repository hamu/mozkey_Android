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
 * Nodes with [TurnNode.cellMode] (every first direction with targets and below,
 * design notes §13.2 / §14.2.1-3; not the あ段 diagonals) use
 * [stepCell] instead, which tells corners from cells 45° apart: bends are measured
 * from the actual heading of the segment, children are picked by direction from the
 * pivot, and moving back to where the turn happened returns to the parent. On a node
 * with cells (き, ぎ, ぴ) the cells are also places (design notes §13.11): the key's own
 * flick grid around the touch-down point, up = ゅ, right = ゃ, down = ょ, as the plain
 * flick quadrants; passing the middle keeps the state, only lifting there is the tap
 * (see [stepCell]). Below the corners ぎ じ ぢ び ぴ a cell is entered only on the cell
 * itself, the rectangle where こ / く / け are, not anywhere in its quadrant (design
 * notes §13.12, §13.13, [inCell]), and the cell on the corner's own side (ょ below ぎ)
 * is never taken by turning, so a short move right or down from ぎ stays ぎ. Once on
 * such a corner the finger never falls back to き on the way: き only while back in
 * き's own cell, and leaving that cell gives ぎ (or ぎゅ …) again (design notes §13.14,
 * [stepFromParent]). The 連母音 "う" of the う段 / お段 ([GuideStyle.PLACE_MARK], design
 * notes §14.10, §14.11) is a place too: the right column of that grid, from the key's
 * own row (where け is) on away from the first direction, reached from こ / く or
 * from the corners ご ぐ ぽ ぷ. The digits (Phase 5, design notes §16.2) are the mirror
 * image on the お段: the left column, from the key's own row (where き is) on up,
 * reached from こ only (not from the corners). All other nodes
 * keep the rules above unchanged.
 */
class TurnEngine(private val root: TurnNode, var thresholds: TurnEngine.Thresholds) {

    /**
     * Distances in pixels. [keyHeight] bounds the place of a [GuideStyle.PLACE_MARK]
     * (see [inPlace]); unknown (infinite) means the whole flick quadrant.
     */
    class Thresholds(
        val flick: Float,
        val turn: Float,
        val noise: Float,
        val keyHeight: Float = Float.POSITIVE_INFINITY,
    )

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
        /**
         * A cell entered by place (the flick grid, §13.11), held while the finger stays
         * in its quadrant; see [stepPositionCell]. Its origin is the point before it was
         * entered, so its heading is the way the finger came in.
         */
        val byPosition: Boolean = false,
        /**
         * The heading in degrees when it is not from the origin to the pivot: a corner
         * with cells taken back from its parent's cell (§13.14) keeps the way it was
         * turned into, though its pivot starts over where the finger left that cell.
         * NaN where unused.
         */
        val fixedHeading: Float = Float.NaN,
    )

    /** A turn or undo, with the state just before it (for the release rollback). */
    private class Event(val time: Long, val before: List<Segment>)

    private val stack = ArrayList<Segment>()
    private val events = ArrayList<Event>()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var prevX = 0f
    private var prevY = 0f

    /** The node that would be entered if the finger lifted now. */
    val node: TurnNode get() = stack.lastOrNull()?.node ?: root

    /** Number of segments so far: 0 = tap, 1 = plain flick, 2+ = after turns. */
    val depth: Int get() = (stack.size - 1).coerceAtLeast(0)

    val atRoot: Boolean get() = depth == 0

    /**
     * Cell rules: the stack up to the node with cells (き, ぎ) the finger came back to
     * the tap from. While in the tap box the tap is selected (lifting there = か), but
     * leaving it toward a cell selects that cell, and back the first direction's way
     * returns to that node (§13.11). Leaving any other way forgets it.
     */
    private var tapAnchor: List<Segment>? = null

    /**
     * The stack just before an undo from a corner with a place "う" (ご ぐ ぽ ぷ). The
     * way from ぐ / ぽ over to the place of "う" crosses where the turn happened (and
     * runs opposite to the corner), so it undoes the corner on the way; reaching the
     * place before anything else happens takes the corner's "う" after all (ぐう, not
     * くう), while lifting first keeps the undo (く). Forgotten on any other turn, on
     * advancing the parent's own way, and on leaving the tap box another way.
     */
    private var passAnchor: List<Segment>? = null

    /**
     * The stack of a corner with cells (ぎ じ ぢ び ぴ) while the finger is back in its
     * parent's cell (design notes §13.14, [inParentCell]): the parent (き) is selected,
     * so lifting there gives き, but leaving the cell again gives the corner back (or
     * its cell, where the finger is on one), never the parent's own cells (きゅ).
     */
    private var parentAnchor: List<Segment>? = null

    /** Nodes from the root to the current one. */
    fun path(): List<TurnNode> = if (stack.isEmpty()) listOf(root) else stack.map { it.node }

    fun down(x: Float, y: Float, time: Long) {
        stack.clear()
        events.clear()
        tapAnchor = null
        passAnchor = null
        parentAnchor = null
        stack.add(Segment(root, null, x, y, x, y, cooling = false))
        downX = x
        downY = y
        lastX = x
        lastY = y
        prevX = x
        prevY = y
    }

    /** Feeds one touch point. Returns true when the selected node changed. */
    fun move(x: Float, y: Float, time: Long): Boolean {
        if (stack.isEmpty()) return false
        // Ignore finger tremor.
        if (hypot(x - lastX, y - lastY) < thresholds.noise) return false
        prevX = lastX
        prevY = lastY
        lastX = x
        lastY = y
        val before = node
        if (parentAnchor != null && stepFromParent(x, y, time)) return node !== before
        if (depth == 0 && tapAnchor != null && stepFromTap(x, y, time)) return node !== before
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
     * The cell rules (design notes §13.2.3, §13.10, §13.11) for a segment whose node
     * has [TurnNode.cellMode]. Checked in this order, the first that applies wins:
     *  0. a cell entered by place: see [stepPositionCell],
     *  1. on a node with cells (き, ぎ, ぴ): back in the tap box = tap, remembering the
     *     node ([tapAnchor]; see [stepFromTap]),
     *  2. on a node with cells: in another quadrant of the key's flick grid (as the
     *     plain flick: up, right, down) that holds a cell = that cell (ゅ, ゃ, ょ),
     *     other first segments: back near the touch-down point = tap,
     *  2b. on a corner with cells (ぎ): back in the parent's cell = parent, while there
     *     only ([inParentCell], [stepFromParent], §13.14),
     *  3. advance the pivot (within [CELL_BEND_DEG] of the heading and [BEND_DEG] of
     *     the segment direction),
     *  4. deeper segments: back within [BACK_FACTOR] × turn of where the turn happened
     *     = parent (not on a corner with cells: rule 2b instead),
     *  5. select a child: the offset from the pivot is at least the turn distance,
     *     bends at least [CELL_BEND_DEG] from the heading and lies in the child's
     *     sector (on a node with cells not the cell opposite the first direction, ゃ:
     *     that one is only a place, rule 2; below a corner not the cell on the
     *     corner's own side either, ょ below ぎ, §13.13),
     *  6. deeper segments: moving back nearly opposite = parent (as the plain rules; not
     *     on a corner with cells, whose way to ゅ / ょ runs opposite to it),
     *  7. first segment: re-aim the first direction (as the plain rules).
     *
     * So after a left flick the key's own flick grid stands for the cells: the finger
     * may slant from き straight to where こ is and gets きょ, swipe all the way right
     * for きゃ, and pass the middle on the way without losing き. Rule 5 still takes
     * ゅ / ょ (and ゛ ゜) by turning from where the left flick ended.
     *
     * The 連母音 "う" ([GuideStyle.PLACE_MARK], §14.10) is such a place on こ / く and on
     * the corners ご ぐ ぽ ぷ (rules 1–2; it is never taken by turning, rule 5): the
     * right cell in the key's own row, where け is, and on past it away from the first
     * direction (§14.11, [inPlace]). こう = down, then slanting up-right to there;
     * ごう = down, the down-right corner, then up the right side; ぐう = up,
     * the up-left corner, then across to the right. Undoing such a corner on the way
     * is held in [passAnchor] (rules 4 and 6, rule 0b).
     *
     * The digits (§16.2) are places on the left of the お段 in the same way: 2 = down,
     * then slanting up-left to where き is. So after a down flick, moving left is the
     * digit or stays こ, never a re-aimed き (rule 7).
     */
    private fun stepCell(x: Float, y: Float, time: Long) {
        val t = thresholds
        val dx = x - downX
        val dy = y - downY
        val first = depth == 1
        var seg = stack.last()
        val dir = seg.dir ?: return
        val firstDir = stack[1].dir ?: return

        // 0. A cell entered by place.
        if (seg.byPosition) {
            stepPositionCell(x, y, time)
            return
        }

        // 0b. Just undone from a corner on the way to its "う": reaching the place takes it.
        val crossed = passAnchor
        if (crossed != null && !inTapBox(dx, dy)) {
            val place = placeAt(crossed.last().node, firstDir, dx, dy)
            if (place != null) {
                // Recorded from the corner, so a slip while lifting gives the corner (ぐ).
                stack.clear()
                stack.addAll(crossed)
                record(time)
                pushPositionCell(place, x, y)
                return
            }
        }

        // 1–2. The tap and the cells of the flick grid, by place.
        val anchor = hasPlaces(seg.node, firstDir)
        if (anchor) {
            if (inTapBox(dx, dy)) {
                toTap()
                return
            }
            val cell = placeAt(seg.node, firstDir, dx, dy)
            if (cell != null) {
                record(time)
                pushPositionCell(cell, x, y)
                return
            }
        } else if (first && inTapBox(dx, dy)) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            return
        }

        // 2b. A corner with cells (ぎ) is left for its parent (き) only in the parent's
        //     cell, and only while the finger is there (§13.14); not by coming near
        //     where the turn happened (rules 4 and 6 do not apply to it).
        val cellCorner = !first && isCellCorner(seg.node)
        if (cellCorner && inParentCell(seg, firstDir, dx, dy, y, entering = true)) {
            toParent(x, y, time)
            return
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
            seg = Segment(
                seg.node, dir, x, y, seg.startX, seg.startY, cooling, seg.originX, seg.originY,
                fixedHeading = seg.fixedHeading,
            )
            stack[stack.lastIndex] = seg
            // Going on the parent's own way after an undo: the corner is left for good.
            passAnchor = null
        }

        // 4. Back to the parent by returning to where the turn happened.
        if (!first && !cellCorner && hypot(x - ox, y - oy) < BACK_FACTOR * t.turn) {
            undo(x, y, time)
            return
        }

        // 5. Select a child, judged on the offset from the pivot. Right after an undo on
        //    the way to "う" only the undone corner itself may be chosen again.
        val vx = x - seg.pivotX
        val vy = y - seg.pivotY
        if (hypot(vx, vy) >= t.turn) {
            val h = heading(seg, ox, oy)
            if (angleDiff(angleOf(vx, vy), h) >= CELL_BEND_DEG && !seg.cooling) {
                val picked = if (anchor) {
                    pickCell(seg.node, firstDir, vx, vy, allowReverse = false)
                        ?.takeUnless { isCornerSideCell(seg.node, dir, it) }
                } else {
                    pickCell(seg.node, dir, vx, vy, allowReverse = !first)
                }
                val target = if (crossed != null && picked != crossed.last().dir) null else picked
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
            if (!first && !cellCorner && angleBetween(vx, vy, dir) >= REVERSE_DEG) {
                undo(x, y, time)
                return
            }
        }

        // 7. Re-aim the first direction, as with the plain rules; not toward the side of
        //    a place "う" (after a down flick, far right below the け cell stays こ).
        if (first) {
            val newDir = classifyFirst(dx, dy)
            if (newDir != dir && hypot(dx, dy) > hypot(seg.pivotX - downX, seg.pivotY - downY) &&
                seg.node.children[newDir]?.style != GuideStyle.PLACE_MARK
            ) {
                val child = root.children[newDir]
                if (child == null) stack.removeAt(1) else stack[1] = Segment(child, newDir, x, y, x, y, cooling = false)
                passAnchor = null
            }
        }
    }

    /**
     * Rules 4 and 6 of [stepCell]: back to the parent. From a corner with a place "う"
     * (ご ぐ ぽ ぷ) the corner is kept in [passAnchor] in case the finger is on its way
     * to that place.
     */
    private fun undo(x: Float, y: Float, time: Long) {
        val from = ArrayList(stack)
        popToParent(x, y, time)
        if (from.last().node.children.values.any { it.style == GuideStyle.PLACE_MARK }) passAnchor = from
    }

    /**
     * On a cell entered by place (the stack is …, its parent with cells, the cell),
     * held while the finger stays in its quadrant of the flick grid:
     *  - back in the tap box = tap, remembering the parent ([tapAnchor]),
     *  - out of its place: the parent's place there (another quadrant's cell), or back
     *    to the parent (e.g. left = き; for "う" anywhere off its column = こ / ご),
     *  - otherwise its own children ("う" after ゅ / ょ): a bend of at least
     *    [CELL_BEND_DEG] from the way the finger came in, at least the turn distance
     *    long and in the child's sector. The pivot follows the finger while it goes
     *    straight on or moves away from every child's sector, so the approach (e.g.
     *    from ゃ up-left into ゅ) is never taken for "う".
     */
    private fun stepPositionCell(x: Float, y: Float, time: Long) {
        val dx = x - downX
        val dy = y - downY
        val seg = stack.last()
        val dir = seg.dir ?: return
        val parent = stack[stack.lastIndex - 1]
        val firstDir = stack[1].dir ?: return
        if (inTapBox(dx, dy)) {
            // Not recorded, as coming back to the tap is not with the plain rules.
            stack.removeAt(stack.lastIndex)
            toTap()
            return
        }
        val here = placeAt(parent.node, firstDir, dx, dy, hold = dir)
        if (here != dir) {
            record(time)
            stack.removeAt(stack.lastIndex)
            if (here != null) pushPositionCell(here, x, y) else stack[stack.lastIndex] = restart(parent, x, y)
            return
        }
        val vx = x - seg.pivotX
        val vy = y - seg.pivotY
        if (hypot(vx, vy) < 1e-3f) return
        if (angleDiff(angleOf(vx, vy), heading(seg, seg.originX, seg.originY)) < CELL_BEND_DEG) {
            stack[stack.lastIndex] =
                Segment(seg.node, dir, x, y, x, y, cooling = false, seg.originX, seg.originY, byPosition = true)
            return
        }
        if (hypot(vx, vy) >= thresholds.turn) {
            val target = pickCell(seg.node, dir, vx, vy, allowReverse = true)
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
        if (!inAnySector(seg.node, vx, vy)) {
            stack[stack.lastIndex] =
                Segment(seg.node, dir, x, y, x, y, cooling = false, seg.pivotX, seg.pivotY, byPosition = true)
        }
    }

    /**
     * At the tap after coming back from [tapAnchor]: leaving the tap box toward one of
     * its cells selects that cell, back the first direction's way returns to it
     * (returns true). Leaving any other way forgets [tapAnchor] and leaves the point to
     * the plain rules (returns false); for き the left way is also the plain rules.
     * A corner undone on the way to "う" ([passAnchor]) still takes its "う" here.
     */
    private fun stepFromTap(x: Float, y: Float, time: Long): Boolean {
        val dx = x - downX
        val dy = y - downY
        if (inTapBox(dx, dy)) return false
        val saved = tapAnchor ?: return false
        tapAnchor = null
        val crossed = passAnchor
        passAnchor = null
        val firstDir = saved[1].dir ?: return false
        val q = quadrant(dx, dy)
        val corner = crossed?.let { placeAt(it.last().node, firstDir, dx, dy) }
        if (crossed != null && corner != null) {
            stack.clear()
            stack.addAll(crossed)
            record(time) // rolled back, this is the corner again
            pushPositionCell(corner, x, y)
            return true
        }
        val cell = placeAt(saved.last().node, firstDir, dx, dy)
        if (cell != null) {
            record(time) // rolled back, this is the tap again
            stack.clear()
            stack.addAll(saved)
            pushPositionCell(cell, x, y)
            return true
        }
        val from = saved.last().node
        if (q != firstDir && isCorner(from) && from.children[q]?.style == GuideStyle.CELL) {
            // From a corner on the way to one of its cells (§13.12), not there yet: the tap
            // stays selected and the corner remembered until the cell itself is reached.
            tapAnchor = saved
            return true
        }
        if (q == firstDir && saved.size > 2) {
            record(time)
            stack.clear()
            stack.addAll(saved)
            stack[stack.lastIndex] = restart(saved.last(), x, y)
            return true
        }
        return false
    }

    /**
     * In the parent's cell after a corner with cells ([parentAnchor], §13.14): staying
     * there keeps the parent (true). Leaving it gives the corner back: on one of the
     * corner's cells that cell, in the tap box the tap (remembering the corner, as
     * from the corner itself), anywhere else the corner. The parent's own cells are
     * never chosen from here ("once ぎ, no need to go back to き").
     */
    private fun stepFromParent(x: Float, y: Float, time: Long): Boolean {
        val saved = parentAnchor ?: return false
        if (depth != 1) {
            parentAnchor = null
            return false
        }
        val dx = x - downX
        val dy = y - downY
        val corner = saved.last()
        val firstDir = saved[1].dir ?: return false
        if (inParentCell(corner, firstDir, dx, dy, y, entering = false)) return true
        parentAnchor = null
        stack.clear()
        stack.addAll(saved)
        if (inTapBox(dx, dy)) {
            toTap() // not recorded, as coming back to the tap is not
            return true
        }
        record(time) // rolled back, this is the parent again
        val cell = placeAt(corner.node, firstDir, dx, dy)
        if (cell != null) {
            pushPositionCell(cell, x, y)
        } else {
            // Starting over here, so the way out is not a turn yet (ぎ, then a little
            // up-right past き's cell stays ぎ), but bends still measured from the corner's way.
            stack[stack.lastIndex] = Segment(
                corner.node, corner.dir, x, y, x, y, cooling = false, corner.originX, corner.originY,
                fixedHeading = heading(corner, corner.originX, corner.originY),
            )
        }
        return true
    }

    /** Leaves the corner with cells for its parent, remembering it in [parentAnchor]. */
    private fun toParent(x: Float, y: Float, time: Long) {
        record(time)
        parentAnchor = ArrayList(stack)
        stack.removeAt(stack.lastIndex)
        stack[stack.lastIndex] = restart(stack.last(), x, y)
    }

    /** A corner with cells below it (ぎ じ ぢ び ぴ under the い段, §13.14). */
    private fun isCellCorner(node: TurnNode): Boolean =
        isCorner(node) && node.children.values.any { it.style == GuideStyle.CELL }

    /**
     * Back in the parent's cell from the corner [corner] (§13.14): the parent's
     * quadrant of the flick grid outside the tap box, on the cell itself ([inCell]: left
     * of the key, in its row, where き is), and back up to the row where the turn
     * happened (down to it for ぴ above): within [PARENT_ROW_FACTOR] × turn of that row
     * on the corner's side when [entering], [BACK_FACTOR] × turn when staying, so the
     * corner itself, farther beyond the row, is not in it.
     */
    private fun inParentCell(corner: Segment, firstDir: Dir8, dx: Float, dy: Float, y: Float, entering: Boolean): Boolean {
        val dir = corner.dir ?: return false
        if (inTapBox(dx, dy) || quadrant(dx, dy) != firstDir || !inCell(firstDir, dx, dy)) return false
        val side = if (dir.dy > 0f) 1f else -1f
        val limit = (if (entering) PARENT_ROW_FACTOR else BACK_FACTOR) * thresholds.turn
        return (y - corner.originY) * side <= limit
    }

    /** Selects the tap, remembering the current stack for [stepFromTap]. */
    private fun toTap() {
        tapAnchor = ArrayList(stack)
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Pushes the cell [key] of the current node, entered by place from the previous point. */
    private fun pushPositionCell(key: Dir8, x: Float, y: Float) {
        val seg = stack.last()
        stack.add(
            Segment(
                seg.node.children.getValue(key), key, x, y, x, y, cooling = false,
                originX = prevX, originY = prevY, byPosition = true,
            )
        )
    }

    /** [seg] starting over from (x, y), as after an undo. */
    private fun restart(seg: Segment, x: Float, y: Float) =
        Segment(seg.node, seg.dir, x, y, x, y, cooling = false, seg.originX, seg.originY, seg.byPosition, seg.fixedHeading)

    private fun inTapBox(dx: Float, dy: Float): Boolean = abs(dx) < thresholds.flick && abs(dy) < thresholds.flick

    /** The plain flick quadrant of an offset from the touch-down point (ties go horizontal). */
    private fun quadrant(dx: Float, dy: Float): Dir8 =
        if (abs(dx) >= abs(dy)) {
            if (dx < 0) Dir8.W else Dir8.E
        } else {
            if (dy < 0) Dir8.N else Dir8.S
        }

    /** A child chosen by place: a cell (ゃ ゅ ょ) or a place mark (連母音 "う"). */
    private fun isPlace(child: TurnNode): Boolean =
        child.style == GuideStyle.CELL || child.style == GuideStyle.PLACE_MARK

    /**
     * The child of [node] chosen by place at the offset ([dx], [dy]) from the
     * touch-down point, if any; never in the first direction's quadrant [firstDir]
     * (that one is the node itself). A cell (ゃ ゅ ょ) takes its whole flick quadrant;
     * a place mark its column on its side ([inPlace]): "う" on the right (§14.11), the
     * digit on the left (§16.2).
     *
     * Below a corner (ぎ じ ぢ び ぴ, design notes §13.12) a cell is entered only on the
     * cell itself ([inCell]): the corner lies at the edge of the left flick's quadrant,
     * so a short move right from ぎ would already be in the quadrant of ょ. Once in,
     * the cell [hold] keeps its whole quadrant, as below き.
     */
    private fun placeAt(node: TurnNode, firstDir: Dir8, dx: Float, dy: Float, hold: Dir8? = null): Dir8? {
        for ((key, child) in node.children) {
            if (child.style == GuideStyle.PLACE_MARK && inPlace(key, firstDir, dx, dy)) return key
        }
        val q = quadrant(dx, dy)
        if (q == firstDir) return null
        val child = node.children[q] ?: return null
        if (child.style != GuideStyle.CELL) return null
        return if (q == hold || !isCorner(node) || inCell(q, dx, dy)) q else null
    }

    /** A corner node (ぎ じ ぢ び ぴ under the い段), whose cells need [inCell]. */
    private fun isCorner(node: TurnNode): Boolean = node.style == GuideStyle.CORNER_MARK

    /**
     * On the cell of the key's flick grid on [side] (design notes §13.12, §13.13): the
     * cell's rectangle, past the key's edge on that side (half a key height from the
     * touch-down point) and within the band of the key's own column / row
     * ([CELL_BAND_FACTOR] × the key height either way). So ぎょ needs the finger below
     * the key itself, where こ is: from the corner straight down stays in the left
     * column (ぎ), only going right to below the key gives ぎょ. Likewise ぎゅ up where
     * く is and ぎゃ out where け is. With the key size unknown, the whole quadrant.
     */
    private fun inCell(side: Dir8, dx: Float, dy: Float): Boolean {
        val half = thresholds.keyHeight / 2f
        if (!half.isFinite()) return true
        val along = dx * side.dx + dy * side.dy
        val across = abs(dx * side.dy - dy * side.dx)
        return along >= half && across < thresholds.keyHeight * CELL_BAND_FACTOR
    }

    /**
     * Below a corner (§13.13) the cell on the corner's own side (ょ below ぎ, ゅ below
     * ぴ) is a place only, never taken by turning: the corner already lies on that
     * side, so a short move that way from it would be a turn toward the cell.
     */
    private fun isCornerSideCell(node: TurnNode, cornerDir: Dir8, key: Dir8): Boolean =
        isCorner(node) && node.children[key]?.style == GuideStyle.CELL &&
            key.dx == 0f && key.dy * cornerDir.dy > 0f

    /**
     * The place of a 連母音 "う" on [side] (the right; the left for a digit, §16.2.1)
     * after a first movement toward
     * [firstDir] (down for the お段, up for the う段), at the offset ([dx], [dy]) from
     * the touch-down point (design notes §14.10, §14.11): the column on that side from
     * the key's own row (the け cell) on away from the first direction, overshooting
     * included. So ごう / こう stay ごう / こう when the finger goes on up past the
     * key's row, and くう / ぐう / ぷう when it goes on down. Toward the first direction
     * it ends half a key height from the key's middle, where the corner on that side
     * (ご below, ぷ above) is chosen by turning as before.
     *
     * Within the key's row this is the side's quadrant of the flick grid, as before;
     * beyond it, at least half a key height out to the side. Written for any side, so
     * the digit on the left of the お段 is the mirror image: it is kept when the finger
     * goes on up, and below the key's row the corner ぽ (は only) is chosen by turning
     * as before (§16.2.3).
     */
    private fun inPlace(side: Dir8, firstDir: Dir8, dx: Float, dy: Float): Boolean {
        val half = thresholds.keyHeight / 2f
        val along = dx * side.dx + dy * side.dy
        val across = dx * firstDir.dx + dy * firstDir.dy
        if (along <= 0f || across >= half) return false
        return along >= minOf(abs(across), half)
    }

    /**
     * True for a cell-mode node with places on the flick grid: cells (き, ぎ, ぴ; not い
     * or きょ), the 連母音 "う" (こ, く, ご, ぐ, ぽ, ぷ …) or a digit (こ, わ's 〜).
     */
    private fun hasPlaces(node: TurnNode, firstDir: Dir8): Boolean =
        node.cellMode && node.children.any { (key, child) -> key != firstDir && !key.isDiagonal && isPlace(child) }

    /** The direction of (vx, vy) lies in the sector of one of [node]'s children. */
    private fun inAnySector(node: TurnNode, vx: Float, vy: Float): Boolean {
        val angle = angleOf(vx, vy)
        return node.children.any { (key, child) ->
            child.style != GuideStyle.PLACE_MARK &&
                angleDiff(angle, child.accept?.centerDeg ?: key.angle) <= (child.accept?.halfDeg ?: SNAP_DEG)
        }
    }

    /** Leaves the current segment; the parent starts over from (x, y). */
    private fun popToParent(x: Float, y: Float, time: Long) {
        record(time)
        stack.removeAt(stack.lastIndex)
        stack[stack.lastIndex] = restart(stack.last(), x, y)
    }

    /** Direction the segment actually went: from its origin to its pivot (its own direction if too short). */
    private fun heading(seg: Segment, ox: Float, oy: Float): Float {
        if (!seg.fixedHeading.isNaN()) return seg.fixedHeading
        val hx = seg.pivotX - ox
        val hy = seg.pivotY - oy
        if (hx.isNaN() || hy.isNaN() || hypot(hx, hy) < 1e-3f) return seg.dir?.angle ?: 0f
        return angleOf(hx, hy)
    }

    /**
     * The cell-mode child of [node] whose sector contains the direction of (vx, vy),
     * closest to its center; the reverse child only with [allowReverse]. Place marks
     * ("う" of 連母音) are only places, never turned to.
     */
    private fun pickCell(node: TurnNode, dir: Dir8, vx: Float, vy: Float, allowReverse: Boolean): Dir8? {
        val angle = angleOf(vx, vy)
        var best: Dir8? = null
        var bestDiff = Float.MAX_VALUE
        for ((key, child) in node.children) {
            if (child.style == GuideStyle.PLACE_MARK) continue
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

    /** Records a turn or undo; any of them also forgets [passAnchor]. */
    private fun record(time: Long) {
        events.add(Event(time, ArrayList(stack)))
        passAnchor = null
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
         * Below a corner (§13.13): half the width of the band of the key's own column
         * (row for ゃ) a cell is entered in, × the key height. The guide draws the cell
         * 0.6 × the key height wide; a little more is accepted, but not as far out as
         * the corner (ぎ, then a short move right or down stays ぎ).
         */
        const val CELL_BAND_FACTOR = 0.4f

        /** Cell rules: back within this × turn distance of where the turn happened = parent. */
        const val BACK_FACTOR = 0.5f

        /**
         * Below a corner with cells (§13.14): the parent's cell is entered within this ×
         * turn distance of the row where the turn happened, toward the corner (left
         * again beyond [BACK_FACTOR] × turn). Less than the corner lies off that row
         * after a level left flick (at least turn × sin [CELL_BEND_DEG] ≈ 0.42 × turn).
         */
        const val PARENT_ROW_FACTOR = 0.25f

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
