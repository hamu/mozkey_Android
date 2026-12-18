package org.mozkey.inputmethod.keyboard

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * アルテ stroke recognizer for one touch that starts on a consonant key or Y (design
 * §3, Phase 1: consonant → vowel, consonant → Y). Plain Kotlin without Android types,
 * so it can be unit tested with synthetic paths; the view feeds it every touch point
 * (historical points included) in pixels, in the coordinates of the [cells].
 *
 * Rules:
 *  - Tap zone: within [Thresholds.flick] of the touch-down point on both axes (the
 *    plain flick rule). Released there = the tap consonant ("k"), whatever happened
 *    before (decision 5 (b)).
 *  - Flick consonant: leaving the tap zone in a direction of one of the key's flicks
 *    latches it (K → right = G). The direction must lie in that flick's plain 4-way
 *    sector **and** be nearer to it than to the direction of any target cell seen
 *    from the touch-down point: a straight stroke toward a vowel is never taken for a
 *    flick, on any key size (§2.3; the plain 4-way rule alone fails for N → O on
 *    wide keys and R → A on narrow ones). While the finger is still on the key a
 *    turn toward another flick direction moves the latch (G → F); moving toward a
 *    vowel never removes it. Only resting [UNLATCH_DWELL_MS] in the tap zone, or a
 *    release there, does (decision 5). After the finger has left the key the latch
 *    is fixed.
 *  - Target: a vowel cell, or the Y cell when the stroke did not start on Y. It is
 *    selected when the finger enters its core (the cell shrunk by [enterInset]) and
 *    kept until the finger leaves the cell grown by [exitMargin], or enters another
 *    target's core. Consonant cells are never targets. Back in the key's own core =
 *    no target (cancel). Inside the tap zone there is no target either.
 *  - Release: tap zone → tap consonant; on a target → consonant + its letter ("ki",
 *    "gi", "ky"); anywhere else → the consonant alone (decision 4). Target changes in
 *    the last [RELEASE_IGNORE_MS] are undone when they moved the finger away from a
 *    target by less than the flick distance (a slip while lifting); a target reached
 *    from nowhere, or a fast stroke that just arrived, is kept.
 *  - Dwell registration ([Thresholds.dwellRegister], off by default, decision 10):
 *    resting [DWELL_MS] in a target's core registers it, so a release that then slips
 *    off to a place without a target still enters it.
 *
 * Nothing is sent while the finger moves; the view fires [release]'s action once
 * (decision 1).
 */
class StrokeEngine(
    private val cells: List<Cell>,
    private val origin: Int,
    private val thresholds: Thresholds,
) {

    /** One key of the アルテ 12-key area, placed on screen. */
    class Cell(
        val area: TrimTracker.Area,
        val role: ArteRole,
        /** The lower-case letter of the key ('k', 'y', 'a' …), also its suffix as a target. */
        val letter: Char,
        /** Consonants latched by a flick (left, up, right, down); null where none. */
        val flicks: List<Char?> = NO_FLICKS,
        /** Whether a latched flick consonant goes on to a target (false for Y's L, decision 6). */
        val flicksStroke: Boolean = true,
    ) {
        val centerX: Float get() = (area.left + area.right) / 2f
        val centerY: Float get() = (area.top + area.bottom) / 2f
        val width: Float get() = area.right - area.left
        val height: Float get() = area.bottom - area.top
    }

    /** [flick] in pixels; [density] = pixels per dp (for the dp limits of the insets). */
    class Thresholds(
        val flick: Float,
        val density: Float,
        val dwellRegister: Boolean = false,
    )

    /** What a release enters: [romaji] as sent to Mozc, and the action that sends it. */
    class Result(val romaji: String, val action: KeyAction)

    private class Change(val time: Long, val previous: Int)

    private class Point(val time: Long, val x: Float, val y: Float)

    private val start = cells[origin]

    private var downX = 0f
    private var downY = 0f

    /** The last position fed. */
    var x = 0f
        private set
    var y = 0f
        private set

    /** The latched flick (Key.LEFT..Key.DOWN), or -1. */
    var latchedFlick = -1
        private set

    /** True while the finger is in the tap zone. */
    var inTapZone = true
        private set
    private var tapZoneSince = 0L

    /** True once the finger has left the key it started on (the guide switches to the stroke guide). */
    var leftOrigin = false
        private set

    /** The selected target cell, or -1. */
    var target = -1
        private set

    /** Where and since when the finger rests (moved less than [REST_RADIUS_DP]). */
    private var restSince = 0L
    private var restX = 0f
    private var restY = 0f

    /** A target registered by dwelling ([Thresholds.dwellRegister]), or -1. */
    var registered = -1
        private set

    private val changes = ArrayList<Change>()
    private val recent = ArrayDeque<Point>()

    /** The consonant a release would send: the latched flick consonant, else the key's own. */
    val consonant: Char get() = (if (latchedFlick >= 0) start.flicks[latchedFlick] else null) ?: start.letter

    /** False while a flick consonant that does not go on to a vowel (Y's L) is latched. */
    val canStroke: Boolean get() = latchedFlick < 0 || start.flicksStroke

    /** True while nothing has happened yet (a release now is the tap consonant). */
    val atRest: Boolean get() = inTapZone && latchedFlick < 0 && !leftOrigin

    /** Whether [index] is a target of this stroke. */
    fun isTarget(index: Int): Boolean {
        if (index == origin) return false
        return when (cells[index].role) {
            ArteRole.VOWEL -> true
            ArteRole.Y -> start.role != ArteRole.Y
            ArteRole.CONSONANT -> false
        }
    }

    /** The targets of this stroke (for the guide), in cell order. */
    fun targets(): List<Int> = if (canStroke) cells.indices.filter(::isTarget) else emptyList()

    /**
     * The romaji a release at [index] would send (also what the guide shows). Y → I
     * sends a plain "i" (い), not "yi" (yい: the table has no "yi"; owner's check of
     * 2026-12-18). Only a stroke that starts on Y sends y + vowel, so K → Y = "ky" and
     * the Y tap "y" are not affected.
     */
    fun romajiAt(index: Int): String {
        val vowel = cells[index].letter
        return if (consonant == 'y' && vowel == 'i') "i" else "$consonant$vowel"
    }

    /** The romaji a release now would send (without the release-time undo). */
    fun romaji(): String {
        if (inTapZone) return start.letter.toString()
        val effective = effectiveTarget(target)
        return if (effective >= 0) romajiAt(effective) else consonant.toString()
    }

    fun down(x: Float, y: Float, time: Long) {
        downX = x
        downY = y
        this.x = x
        this.y = y
        tapZoneSince = time
        restX = x
        restY = y
        restSince = time
        recent.addLast(Point(time, x, y))
    }

    /** Returns true when the state shown by the guide changed. */
    fun move(x: Float, y: Float, time: Long): Boolean {
        val before = snapshot()
        checkTimeouts(time)
        this.x = x
        this.y = y
        recent.addLast(Point(time, x, y))
        while (recent.size > 2 && recent[1].time < time - HISTORY_MS) recent.removeFirst()

        val dx = x - downX
        val dy = y - downY
        val inZone = abs(dx) < thresholds.flick && abs(dy) < thresholds.flick
        if (inZone && !inTapZone) tapZoneSince = time
        inTapZone = inZone
        // Classified before leftOrigin is updated: a fast flick whose first point is
        // already past the key's edge still latches.
        if (!inZone && !leftOrigin) classify(dx, dy)
        if (!leftOrigin && !inHold(origin, x, y)) leftOrigin = true
        updateTarget(time)
        if (hypot(x - restX, y - restY) > REST_RADIUS_DP * thresholds.density) {
            restX = x
            restY = y
            restSince = time
        }
        return snapshot() != before
    }

    /**
     * Applies the timeouts (unlatch by resting, dwell registration) while the finger
     * does not move. Returns true when the state shown by the guide changed.
     */
    fun tick(time: Long): Boolean {
        val before = snapshot()
        checkTimeouts(time)
        return snapshot() != before
    }

    /** When [tick] could next change something, or null. */
    fun nextDeadline(): Long? {
        var deadline: Long? = null
        if (latchedFlick >= 0 && inTapZone) deadline = maxOf(restSince, tapZoneSince) + UNLATCH_DWELL_MS
        if (thresholds.dwellRegister && target >= 0 && registered != target && inCore(target, x, y)) {
            val d = restSince + DWELL_MS
            deadline = if (deadline == null) d else minOf(deadline, d)
        }
        return deadline
    }

    /**
     * The finger lifted at [time]; null when another finger commits this touch (no
     * release-time undo then).
     */
    fun release(time: Long?): Result {
        if (time != null) checkTimeouts(time)
        val romaji = when {
            inTapZone -> start.letter.toString()
            else -> {
                val effective = effectiveTarget(if (time != null) undoSlip(time) else target)
                if (effective >= 0) romajiAt(effective) else consonant.toString()
            }
        }
        return Result(romaji, actionFor(romaji))
    }

    // ------------------------------------------------------------------ internals

    private fun snapshot(): Long =
        (latchedFlick + 1).toLong() or
            ((target + 1).toLong() shl 8) or
            ((registered + 1).toLong() shl 16) or
            ((if (inTapZone) 1L else 0L) shl 24) or
            ((if (leftOrigin) 1L else 0L) shl 25)

    private fun effectiveTarget(selected: Int): Int = when {
        !canStroke -> -1
        selected >= 0 -> selected
        else -> registered
    }

    private fun checkTimeouts(time: Long) {
        // Resting in the tap zone (passing through it on the way to a vowel does not count).
        if (latchedFlick >= 0 && inTapZone && time - maxOf(restSince, tapZoneSince) >= UNLATCH_DWELL_MS) {
            latchedFlick = -1
        }
        if (thresholds.dwellRegister && target >= 0 && registered != target &&
            inCore(target, x, y) && time - restSince >= DWELL_MS
        ) {
            registered = target
        }
    }

    /** Latches (or moves the latch to) the flick the finger heads for, if any. */
    private fun classify(dx: Float, dy: Float) {
        val angle = TurnEngine.angleOf(dx, dy)
        var best = -1
        var bestDiff = Float.MAX_VALUE
        for (dir in Key.LEFT..Key.DOWN) {
            if (start.flicks.getOrNull(dir) == null) continue
            val diff = TurnEngine.angleDiff(angle, Dir8.ofFlick(dir).angle)
            if (diff <= FLICK_HALF_DEG && diff < bestDiff) {
                best = dir
                bestDiff = diff
            }
        }
        if (best < 0) return
        // Heading for a target rather than for the flick: a stroke, not a flick.
        for (i in cells.indices) {
            if (!isTarget(i)) continue
            val c = cells[i]
            if (TurnEngine.angleDiff(angle, TurnEngine.angleOf(c.centerX - downX, c.centerY - downY)) <= bestDiff) return
        }
        latchedFlick = best
    }

    private fun updateTarget(time: Long) {
        var next = target
        if (inTapZone || !canStroke || inCore(origin, x, y)) {
            next = -1
            // Back on the key (or in the tap zone): a registered target is cancelled too.
            if (inTapZone || inCore(origin, x, y)) registered = -1
        } else {
            val entered = cells.indices.firstOrNull { it != target && isTarget(it) && inCore(it, x, y) }
            if (entered != null) {
                next = entered
            } else if (target >= 0 && !inHold(target, x, y)) {
                next = -1
            }
        }
        if (next != target) {
            changes.add(Change(time, target))
            if (next >= 0 && next != registered) registered = -1
            target = next
            restSince = time
            restX = x
            restY = y
        }
    }

    /**
     * The target as of [RELEASE_IGNORE_MS] before [releaseTime] when the changes since
     * then were a slip off a target: the finger had a target then and moved less than
     * the flick distance since. Otherwise the current target.
     */
    private fun undoSlip(releaseTime: Long): Int {
        val limit = releaseTime - RELEASE_IGNORE_MS
        val first = changes.firstOrNull { it.time > limit } ?: return target
        if (first.previous < 0) return target
        val then = recent.lastOrNull { it.time <= limit } ?: recent.first()
        return if (hypot(x - then.x, y - then.y) < thresholds.flick) first.previous else target
    }

    private fun enterInset(c: Cell): Float =
        (ENTER_INSET_FACTOR * min(c.width, c.height))
            .coerceIn(MIN_ENTER_INSET_DP * thresholds.density, MAX_ENTER_INSET_DP * thresholds.density)

    private fun exitMargin(c: Cell): Float =
        (EXIT_MARGIN_FACTOR * min(c.width, c.height))
            .coerceIn(MIN_EXIT_MARGIN_DP * thresholds.density, MAX_EXIT_MARGIN_DP * thresholds.density)

    /** Inside the core of cell [i]. */
    private fun inCore(i: Int, x: Float, y: Float): Boolean {
        val c = cells[i]
        return c.area.inset(x, y) >= enterInset(c)
    }

    /** Inside cell [i] grown by its exit margin. */
    private fun inHold(i: Int, x: Float, y: Float): Boolean {
        val c = cells[i]
        return c.area.inset(x, y) >= -exitMargin(c)
    }

    companion object {
        private val NO_FLICKS: List<Char?> = listOf(null, null, null, null)

        /** Core = the cell shrunk by clamp(this × min(width, height), 6 dp, 14 dp). */
        const val ENTER_INSET_FACTOR = 0.18f
        const val MIN_ENTER_INSET_DP = 6f
        const val MAX_ENTER_INSET_DP = 14f

        /** A target is kept until the finger leaves the cell grown by clamp(this × min, 3 dp, 8 dp). */
        const val EXIT_MARGIN_FACTOR = 0.10f
        const val MIN_EXIT_MARGIN_DP = 3f
        const val MAX_EXIT_MARGIN_DP = 8f

        /** Half width of a flick's sector (the plain 4-way rule), before the target rule narrows it. */
        const val FLICK_HALF_DEG = 45f

        /**
         * Resting this long in the tap zone (moving less than [REST_RADIUS_DP]) removes a
         * latched flick consonant (decision 5).
         */
        const val UNLATCH_DWELL_MS = 120L

        /** Target changes this shortly before the finger lifts may be a slip (same as TurnEngine). */
        const val RELEASE_IGNORE_MS = TurnEngine.RELEASE_IGNORE_MS

        /** Dwell registration: resting this long in a target's core (only with dwellRegister). */
        const val DWELL_MS = 150L

        /** Resting = staying within this distance in dp, about a finger's tremor (for both timeouts). */
        const val REST_RADIUS_DP = 4f

        /** How long positions are kept for the release-time undo. */
        private const val HISTORY_MS = 200L

        /** A single code as [KeyAction.MozcChar], several as [KeyAction.MozcSequence]. */
        fun actionFor(romaji: String): KeyAction =
            if (romaji.length == 1) KeyAction.MozcChar(romaji[0].code)
            else KeyAction.MozcSequence(IntArray(romaji.length) { romaji[it].code })
    }
}
