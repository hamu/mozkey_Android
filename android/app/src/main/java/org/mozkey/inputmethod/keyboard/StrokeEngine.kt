package org.mozkey.inputmethod.keyboard

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/**
 * アルテ stroke recognizer for one touch that starts on a consonant key or Y (design
 * §3 and §6; Phase 1: consonant → vowel, consonant → Y; Phase 2: the swipe
 * `consonant (Y)? vowel1 (vowel2 | N)?`). Plain Kotlin without Android types, so it
 * can be unit tested with synthetic paths; the view feeds it every touch point
 * (historical points included) in pixels, in the coordinates of the [cells].
 *
 * Phase 1 rules (unchanged):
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
 *  - Target (the last element, decided by where the finger lifts): a cell that may
 *    come next ([isTarget]). It is selected when the finger enters its core (the cell
 *    shrunk by [enterInset]) and kept until the finger leaves the cell grown by
 *    [exitMargin], or enters another target's core. Inside the tap zone, or back in
 *    the key's own core, there is no target (a release there = the consonant alone).
 *  - Release: tap zone → tap consonant; otherwise consonant + the registered elements
 *    + the target ("ki", "gi", "ky", "kyou"); without either, the consonant alone
 *    (decision 4). Target changes in the last [RELEASE_IGNORE_MS] are undone when
 *    they moved the finger away from a target by less than the flick distance (a slip
 *    while lifting); a target reached from nowhere, or a fast stroke that just
 *    arrived, is kept.
 *
 * Phase 2 rules (design §6.1, §6.2; implementation notes §14):
 *  - Elements: after the consonant, Y (only right after it, and not when the stroke
 *    started on Y), then vowel 1, then vowel 2 (another vowel) or N (ん, sent as "nn").
 *    After vowel 2 or N nothing more is added (two vowels at most, no 2 vowels + N).
 *    Pairs listed in [ArteLayout.VOWEL_PAIR_PUNCTUATION] are vowel pairs here unless
 *    [ArteLayout.PUNCTUATION_PAIRS_AFTER_CONSONANT] is switched (decision 3).
 *  - Middle elements are registered only by a corner: the path is followed as
 *    segments with a pivot (the farthest point while the finger keeps within
 *    [CORNER_DEG] of the segment's heading); moving [Thresholds.turn] from the pivot
 *    at [CORNER_DEG] or more off the heading (fold-backs included) is a corner, and
 *    a vowel (or N) whose core holds the pivot is registered. A vowel crossed in a
 *    straight line is not.
 *  - Y is registered as soon as it becomes the target (core entry) and is dropped
 *    when no A / U / O follows it (K → Y → I = "ki"). It is also dropped when the
 *    path went straight through it ([Y_PASS_DEG]): a straight stroke toward A from
 *    a point low on N crosses Y's core, and must stay "na".
 *  - Back on the key: there is no target while the finger is in the key's core or
 *    the tap zone, and a release there drops everything. The registered elements are
 *    dropped there only by a corner, or by resting [CANCEL_DWELL_MS]; a stroke that
 *    merely crosses its own key (N → Y → O, S → A → O) keeps them. When the stroke
 *    started on N and has vowel 1, N's own cell is the ん target instead (N → A → N
 *    = "nann").
 *  - Dwell registration ([Thresholds.dwellRegister], off by default, decision 10):
 *    resting [DWELL_MS] in a target's core registers it as an element.
 *
 * Phase 3 (design §6.5, decision 9): the up switch of S ([Cell.upSwitch], the 10-key
 * digits) is decided on release, never latched (on narrow keys the start of S → A
 * leaves the tap zone upward). It fires only where a release would otherwise enter
 * the consonant alone ([switchPending]): released in the core of the cell straight
 * above the key (K) or above that cell, or elsewhere on K or still on the key heading
 * up ([SWITCH_HALF_DEG], and nearer to up than to any target), out of the tap zone.
 * A target reached (S → A, S → Y) or an element registered comes first, and a latched
 * flick consonant (z) stays itself, so the strokes and swipes from S are unchanged.
 *
 * Flick consonants of Y and of the vowel keys (design §16, decision 6 revised on
 * 2026-12-18): Y's L and the c X Q v of A I U go on to a vowel like the consonant
 * keys' flicks (Y → L → A = "la", A → X → I = "xi", swipes too: A → X → A → I).
 * A touch on a vowel key strokes only from such a latch. The latch follows the plain
 * 4-way rule while the finger is on the key: a consonant direction latches it, a
 * direction with punctuation (U → 。〜, …) makes the touch a plain flick again
 * ([plainDirection], fired by [Cell.plain] as before), a direction without a flick
 * keeps the latch. The key's own vowel is a target once the finger has left the key
 * (A → X above A → back to A = "xa"); a release in the tap zone before that is the
 * vowel. Y is not a target after Q ([ArteLayout.CONSONANTS_WITHOUT_Y]).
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
        /** Whether a latched flick consonant goes on to a target (decision 6 had false for Y's L; now true everywhere). */
        val flicksStroke: Boolean = true,
        /** Fired by an up flick toward the cell above, decided on release (S: the 10-key, Phase 3). */
        val upSwitch: KeyAction? = null,
        /**
         * A vowel key's other flicks (left, up, right, down): the punctuation and symbols
         * (U → 。〜, …), fired as plain flicks where [flicks] has no consonant.
         */
        val plain: List<KeyAction?> = NO_ACTIONS,
        /**
         * アルテ改 (design new-layout §4.1 D, [Key.arteEntry]): [WordStrokeEngine]
         * registers the cell on entering its core and drops it after a straight pass,
         * as Y. Only アルテ改's N; the syllable strokes do not read it.
         */
        val entryRegisters: Boolean = false,
    ) {
        val centerX: Float get() = (area.left + area.right) / 2f
        val centerY: Float get() = (area.top + area.bottom) / 2f
        val width: Float get() = area.right - area.left
        val height: Float get() = area.bottom - area.top

        /** The N key: ん after a vowel (Phase 2). */
        val isN: Boolean get() = role == ArteRole.CONSONANT && letter == 'n'
    }

    /**
     * [flick] and [turn] in pixels; [density] = pixels per dp (for the dp limits).
     * [turn] is the corner distance, by default TurnEngine's turn distance for the
     * flick threshold (clamp(0.8 × flick, 12 dp, 28 dp)).
     */
    class Thresholds(
        val flick: Float,
        val density: Float,
        val dwellRegister: Boolean = false,
        val turn: Float = TurnEngine.turnThresholdDp(flick / density) * density,
    )

    /** What a release enters: [romaji] as sent to Mozc, and the action that sends it. */
    class Result(val romaji: String, val action: KeyAction)

    /** The state before a change, for the release-time undo. */
    private class Change(val time: Long, val previous: Int, val previousElements: List<Int>)

    private class Point(val time: Long, val x: Float, val y: Float)

    private val start = cells[origin]

    /**
     * The debug log's observer (design stroke-debug), or null (the setting off). Only
     * told what the engine decided; nothing here depends on it.
     */
    var observer: StrokeObserver? = null

    /** The stroke starts on a vowel key (A I U with c X Q v, design §16): strokes only from a latched flick consonant. */
    private val vowelOrigin = start.role == ArteRole.VOWEL

    /** The cell straight above the key (S → K), or -1; only for a key with an up switch. */
    private val above: Int = if (start.upSwitch == null) {
        -1
    } else {
        cells.indices
            .filter { cells[it].centerY < start.centerY && abs(cells[it].centerX - start.centerX) < start.width / 2f }
            .maxByOrNull { cells[it].centerY } ?: -1
    }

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

    /** The selected target cell (the last element if the finger lifts now), or -1. */
    var target = -1
        private set

    /** Where and since when the finger rests (moved less than [REST_RADIUS_DP]). */
    private var restSince = 0L
    private var restX = 0f
    private var restY = 0f

    private val registered = ArrayList<Int>()

    /** The registered elements after the consonant (cell indices: Y, vowels, N), in order. */
    val elements: List<Int> get() = registered

    /** Bumped on every change of [elements] (redraws). */
    var elementsVersion = 0
        private set

    /** Counts the elements registered by a corner or by dwelling (the view's feedback). */
    var registrations = 0
        private set

    private val changes = ArrayList<Change>()
    private val recent = ArrayDeque<Point>()

    // Corner tracking (Phase 2): the current segment's start, pivot and heading.
    private var segmentX = 0f
    private var segmentY = 0f
    private var pivotX = 0f
    private var pivotY = 0f
    private var headingX = 0f
    private var headingY = 0f
    private var hasHeading = false

    // Straight passes through Y: the deepest point in Y and where its segment began.
    private var yTracking = false
    private var yDeepInset = 0f
    private var yDeepX = 0f
    private var yDeepY = 0f
    private var ySegmentX = 0f
    private var ySegmentY = 0f

    /** The consonant a release would send: the latched flick consonant, else the key's own. */
    val consonant: Char get() = (if (latchedFlick >= 0) start.flicks[latchedFlick] else null) ?: start.letter

    /** False while a flick consonant that does not go on to a vowel (Y's L) is latched. */
    val canStroke: Boolean get() = latchedFlick < 0 || start.flicksStroke

    /** True while nothing has happened yet (a release now is the tap consonant). */
    val atRest: Boolean get() = inTapZone && latchedFlick < 0 && !leftOrigin

    /** True when nothing more can be added (vowel 2 or N registered). */
    val terminal: Boolean get() = isTerminal(registered)

    /** True when a release now would fire the key's [Cell.upSwitch] (S → K: the 10-key, Phase 3). */
    val switchPending: Boolean get() = switchAt(x, y, romaji())

    /**
     * A vowel key without a latched flick consonant, out of the tap zone: the touch is a
     * plain flick, decided like KeyboardView's own flicks (4-way, |dx| ≥ |dy| = sideways,
     * where the finger is now). The direction (Key.LEFT..Key.DOWN), or -1.
     */
    val plainDirection: Int
        get() = if (vowelOrigin && latchedFlick < 0 && !inTapZone) fourWay(x - downX, y - downY) else -1

    /**
     * Whether [index] may come next after the registered elements (a target of this
     * stroke). Phase 1 (nothing registered): the vowels, and Y unless the stroke
     * started on Y.
     */
    fun isTarget(index: Int): Boolean = isNext(index, registered)

    /** The cells that may come next (for the guide), in cell order. */
    fun targets(): List<Int> = if (canStroke) cells.indices.filter(::isTarget) else emptyList()

    /**
     * The romaji a release at [index] would send (also what the guide shows), after
     * the registered elements. Y → I sends a plain "i" (い), not "yi" (yい: the
     * table has no "yi"; owner's check of 2026-12-18). Only a stroke that starts on Y
     * sends y + vowel, so K → Y = "ky" and the Y tap "y" are not affected.
     */
    fun romajiAt(index: Int): String = romajiOf(registered, index)

    /** The romaji a release now would send (without the release-time undo). */
    fun romaji(): String = when {
        inTapZone && !originOpen() -> start.letter.toString()
        plainDirection >= 0 -> plainResult(plainDirection).romaji
        !canStroke || inCancelZone() -> consonant.toString()
        else -> romajiOf(registered, target)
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
        segmentX = x
        segmentY = y
        pivotX = x
        pivotY = y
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
        // Still in the tap zone the finger has not left the key: on a key narrower than
        // the tap zone (e.g. 28.5 dp cells, アルテ改2 on a narrow side dock: hold edge 17.25 dp < 18 dp)
        // a point between the two would otherwise skip the latch (E → F, M → V, D → B).
        if (!leftOrigin && !inZone && !inHold(origin, x, y)) leftOrigin = true
        trackCorner(x, y, time)
        trackY(x, y, time)
        updateTarget(time)
        if (hypot(x - restX, y - restY) > REST_RADIUS_DP * thresholds.density) {
            restX = x
            restY = y
            restSince = time
        }
        return snapshot() != before
    }

    /**
     * Applies the timeouts (unlatch and cancel by resting, dwell registration) while
     * the finger does not move. Returns true when the state shown by the guide changed.
     */
    fun tick(time: Long): Boolean {
        val before = snapshot()
        checkTimeouts(time)
        return snapshot() != before
    }

    /** When [tick] could next change something, or null. */
    fun nextDeadline(): Long? {
        var deadline: Long? = null
        fun add(d: Long) {
            deadline = deadline?.let { minOf(it, d) } ?: d
        }
        if (latchedFlick >= 0 && inTapZone && !originOpen()) add(maxOf(restSince, tapZoneSince) + UNLATCH_DWELL_MS)
        if (registered.isNotEmpty() && inCancelZone()) add(restSince + CANCEL_DWELL_MS)
        if (thresholds.dwellRegister && target >= 0 && isTarget(target) && inCore(target, x, y)) {
            add(restSince + DWELL_MS)
        }
        return deadline
    }

    /**
     * The finger lifted at [time]; null when another finger commits this touch (no
     * release-time undo then).
     */
    fun release(time: Long?): Result {
        if (time != null) checkTimeouts(time)
        // A vowel key's plain flick (。〜 …, or c X Q v alone after leaving the key another way).
        plainDirection.takeIf { it >= 0 }?.let { return plainResult(it) }
        val undone = if (time != null) undoSlip(time) else null
        val romaji = when {
            inTapZone && !originOpen() -> start.letter.toString()
            !canStroke -> consonant.toString()
            undone != null -> romajiOf(undone.previousElements, undone.previous)
            inCancelZone() -> consonant.toString()
            else -> romajiOf(registered, target)
        }
        val switch = start.upSwitch
        if (switch != null && switchAt(x, y, romaji)) return Result("", switch)
        return Result(romaji, actionFor(romaji))
    }

    // ------------------------------------------------------------------ internals

    private fun snapshot(): Long =
        (latchedFlick + 1).toLong() or
            ((target + 1).toLong() shl 8) or
            ((if (inTapZone) 1L else 0L) shl 16) or
            ((if (leftOrigin) 1L else 0L) shl 17) or
            ((if (switchPending) 1L else 0L) shl 18) or
            ((plainDirection + 1).toLong() shl 19) or
            (elementsVersion.toLong() shl 22)

    /** The plain 4-way flick direction of a movement (KeyboardView's rule for flicks). */
    private fun fourWay(dx: Float, dy: Float): Int = when {
        abs(dx) >= abs(dy) -> if (dx < 0) Key.LEFT else Key.RIGHT
        else -> if (dy < 0) Key.UP else Key.DOWN
    }

    /**
     * What a vowel key's plain flick toward [direction] enters, exactly as before
     * strokes from vowel keys: the punctuation / symbol there, else the flick
     * consonant there alone ("x"), else the vowel (a direction without a flick falls
     * back to the key).
     */
    private fun plainResult(direction: Int): Result {
        start.plain.getOrNull(direction)?.let { return Result("", it) }
        val letter = (start.flicks.getOrNull(direction) ?: start.letter).toString()
        return Result(letter, actionFor(letter))
    }

    private fun vowelCount(list: List<Int>): Int = list.count { cells[it].role == ArteRole.VOWEL }

    private fun isTerminal(list: List<Int>): Boolean {
        val vowels = vowelCount(list)
        return vowels >= 2 || (vowels == 1 && cells[list.last()].isN)
    }

    /** Whether [index] may follow [list] (design §6.1). */
    private fun isNext(index: Int, list: List<Int>): Boolean {
        if (isTerminal(list)) return false
        // A vowel key strokes only from a latched flick consonant (c X Q v), and its own
        // cell becomes a target once the finger has left it (A → X → back to A = xa).
        if (vowelOrigin && (latchedFlick < 0 || (index == origin && !leftOrigin))) return false
        val cell = cells[index]
        val firstVowel = list.firstOrNull { cells[it].role == ArteRole.VOWEL }
        return when (cell.role) {
            ArteRole.VOWEL -> when {
                firstVowel == null -> true
                else -> index != firstVowel &&
                    ArteLayout.isVowelPairAfterConsonant(cells[firstVowel].letter, cell.letter)
            }
            ArteRole.Y -> index != origin && start.role != ArteRole.Y && list.isEmpty() &&
                consonant !in ArteLayout.CONSONANTS_WITHOUT_Y
            ArteRole.CONSONANT -> cell.isN && firstVowel != null
        }
    }

    /** True when the key the stroke started on is a target now (N after vowel 1: ん). */
    private fun originOpen(): Boolean = canStroke && isTarget(origin)

    /** Back in the tap zone or the key's own core, where a release enters the consonant alone. */
    private fun inCancelZone(): Boolean = (inTapZone || inCore(origin, x, y)) && !originOpen()

    /**
     * Consonant + [list] + [end] (when it is not already the last element), with the
     * Y rules: Y stays only before A / U / O, or as the last element when the finger
     * is on it ([end]); a stroke from Y to I sends "i". N is sent as "nn".
     */
    private fun romajiOf(list: List<Int>, end: Int): String {
        val seq = if (end >= 0 && list.lastOrNull() != end) list + end else list
        val kept = seq.filterIndexed { p, e ->
            if (cells[e].role != ArteRole.Y) return@filterIndexed true
            val next = seq.getOrNull(p + 1)
            if (next == null) e == end else cells[next].letter in Y_VOWELS && cells[next].role == ArteRole.VOWEL
        }
        val out = StringBuilder()
        val first = kept.firstOrNull()?.let { cells[it] }
        if (!(consonant == 'y' && first != null && first.role == ArteRole.VOWEL && first.letter == 'i')) {
            out.append(consonant)
        }
        for (e in kept) {
            if (cells[e].isN) out.append("nn") else out.append(cells[e].letter)
        }
        return out.toString()
    }

    /**
     * Whether a release at ([x], [y]) that would enter [romaji] fires the up switch
     * instead (design §6.5): only in place of the bare tap consonant, out of the tap
     * zone and without a latched flick:
     *  - in the core of the cell above (K), or anywhere above that cell (a long flick may
     *    overshoot into the candidate bar);
     *  - on the rest of K or on the key itself (within its exit margin), heading within
     *    [SWITCH_HALF_DEG] of straight up from the touch-down point **and** nearer to
     *    straight up than to the direction of any target. The second part is the flick
     *    latch's target rule (design §12): S → A from low on a narrow S, or
     *    across K's corner, is a stroke on its way, so the guide does not flash "123".
     */
    private fun switchAt(x: Float, y: Float, romaji: String): Boolean {
        if (start.upSwitch == null || latchedFlick >= 0 || inTapZone) return false
        if (romaji != start.letter.toString()) return false
        var onAbove = false
        if (above >= 0) {
            val a = cells[above].area
            if (inCore(above, x, y) || (x >= a.left && x <= a.right && y < a.top)) return true
            onAbove = a.inset(x, y) >= 0f
        }
        if (!onAbove && !inHold(origin, x, y)) return false
        val angle = TurnEngine.angleOf(x - downX, y - downY)
        val up = TurnEngine.angleDiff(angle, Dir8.N.angle)
        if (up > SWITCH_HALF_DEG) return false
        for (i in cells.indices) {
            if (!isTarget(i)) continue
            val c = cells[i]
            if (TurnEngine.angleDiff(angle, TurnEngine.angleOf(c.centerX - downX, c.centerY - downY)) <= up) return false
        }
        return true
    }

    private fun checkTimeouts(time: Long) {
        // Resting in the tap zone (passing through it on the way to a vowel does not count).
        if (latchedFlick >= 0 && inTapZone && !originOpen() &&
            time - maxOf(restSince, tapZoneSince) >= UNLATCH_DWELL_MS
        ) {
            latchedFlick = -1
        }
        // Resting back on the key drops what was registered (crossing it does not).
        if (registered.isNotEmpty() && inCancelZone() && time - restSince >= CANCEL_DWELL_MS) {
            clearElements(time)
            observer?.onEvent(time, StrokeEventKind.CLEAR, origin, start.letter, 0)
        }
        if (thresholds.dwellRegister && target >= 0 && isTarget(target) &&
            inCore(target, x, y) && time - restSince >= DWELL_MS
        ) {
            observer?.onEvent(time, StrokeEventKind.REST, target, cells[target].letter, 1)
            register(target, time)
        }
    }

    /** Latches (or moves the latch to) the flick the finger heads for, if any. */
    private fun classify(dx: Float, dy: Float) {
        if (vowelOrigin) {
            // The plain 4-way rule, so the vowel keys' punctuation flicks stay as they
            // were: a consonant direction latches it, a punctuation / symbol direction
            // turns the touch back into a plain flick, a direction without a flick keeps
            // the latch (on the way to a vowel, like the consonant keys).
            val direction = fourWay(dx, dy)
            when {
                start.flicks.getOrNull(direction) != null -> latchedFlick = direction
                start.plain.getOrNull(direction) != null -> latchedFlick = -1
            }
            return
        }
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

    /** Follows the path as segments and reports corners (design §6.2). */
    private fun trackCorner(x: Float, y: Float, time: Long) {
        val noise = NOISE_DP * thresholds.density
        if (!hasHeading) {
            val length = hypot(x - segmentX, y - segmentY)
            if (length >= noise) {
                pivotX = x
                pivotY = y
                headingX = (x - segmentX) / length
                headingY = (y - segmentY) / length
                hasHeading = true
            }
            return
        }
        val wx = x - pivotX
        val wy = y - pivotY
        val w = hypot(wx, wy)
        if (w == 0f) return
        if ((wx * headingX + wy * headingY) / w > COS_CORNER) {
            // Still going the segment's way: the pivot advances, the heading follows.
            pivotX = x
            pivotY = y
            val length = hypot(pivotX - segmentX, pivotY - segmentY)
            if (length >= noise) {
                headingX = (pivotX - segmentX) / length
                headingY = (pivotY - segmentY) / length
            }
            return
        }
        if (w >= thresholds.turn) {
            val cornerX = pivotX
            val cornerY = pivotY
            // For the debug log only (null observer: not computed).
            val bend = if (observer != null) WordStrokeEngine.bendDeg(wx / w * headingX + wy / w * headingY) else 0f
            segmentX = cornerX
            segmentY = cornerY
            pivotX = x
            pivotY = y
            headingX = wx / w
            headingY = wy / w
            corner(cornerX, cornerY, time, bend)
        }
    }

    /**
     * A corner at ([px], [py]): registers the vowel (or N) there, or cancels on the key.
     * [bend] (degrees) is only told to the [observer].
     */
    private fun corner(px: Float, py: Float, time: Long, bend: Float) {
        if (!canStroke) {
            observer?.onCorner(time, px, py, bend, cellAt(px, py), CornerOutcome.ON_START_KEY)
            return
        }
        val onKey = inCore(origin, px, py) || (abs(px - downX) < thresholds.flick && abs(py - downY) < thresholds.flick)
        if (onKey && !originOpen()) {
            // Turned back on the key: a deliberate return, the elements are dropped.
            observer?.onCorner(
                time, px, py, bend, origin,
                if (registered.isEmpty()) CornerOutcome.ON_START_KEY else CornerOutcome.CLEARED,
            )
            clearElements(time)
            return
        }
        // Y is registered on entry, not by corners.
        val cell = cells.indices.firstOrNull { cells[it].role != ArteRole.Y && isTarget(it) && inCore(it, px, py) }
        if (cell != null) {
            register(cell, time)
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.REGISTERED)
        } else {
            observer?.let {
                val at = cellAt(px, py)
                it.onCorner(time, px, py, bend, at, if (at < 0) CornerOutcome.NO_CELL else CornerOutcome.NOT_TARGET)
            }
        }
    }

    /** The cell whose area holds ([px], [py]), grown by its exit margin (the deepest), or -1 (for the debug log). */
    private fun cellAt(px: Float, py: Float): Int {
        var best = -1
        var bestInset = -Float.MAX_VALUE
        for (i in cells.indices) {
            val inset = cells[i].area.inset(px, py)
            if (inset >= -exitMargin(cells[i]) && inset > bestInset) {
                best = i
                bestInset = inset
            }
        }
        return best
    }

    private fun register(index: Int, time: Long) {
        changes.add(Change(time, target, registered.toList()))
        val cell = cells[index]
        // A vowel other than A / U / O after Y: the Y is dropped (K → Y → I = ki).
        if (cell.role == ArteRole.VOWEL && cell.letter !in Y_VOWELS) registered.removeAll { cells[it].role == ArteRole.Y }
        registered.add(index)
        elementsVersion++
        registrations++
        if (target >= 0 && target != index && !isTarget(target)) target = -1
    }

    private fun clearElements(time: Long) {
        if (registered.isEmpty()) return
        changes.add(Change(time, target, registered.toList()))
        registered.clear()
        elementsVersion++
        yTracking = false
    }

    /** Drops a Y the path went straight through, once the finger has left it. */
    private fun trackY(x: Float, y: Float, time: Long) {
        if (!yTracking) return
        val yCell = registered.firstOrNull { cells[it].role == ArteRole.Y }
        if (yCell == null) {
            yTracking = false
            return
        }
        if (inHold(yCell, x, y)) {
            val inset = cells[yCell].area.inset(x, y)
            if (inset > yDeepInset) {
                yDeepInset = inset
                yDeepX = x
                yDeepY = y
            }
            return
        }
        yTracking = false
        val noise = NOISE_DP * thresholds.density
        if (hypot(yDeepX - ySegmentX, yDeepY - ySegmentY) < noise || hypot(x - yDeepX, y - yDeepY) < noise) return
        val bend = TurnEngine.angleDiff(
            TurnEngine.angleOf(yDeepX - ySegmentX, yDeepY - ySegmentY),
            TurnEngine.angleOf(x - yDeepX, y - yDeepY),
        )
        if (bend < Y_PASS_DEG) {
            changes.add(Change(time, target, registered.toList()))
            registered.remove(yCell)
            elementsVersion++
            observer?.onEvent(time, StrokeEventKind.Y_DROP, yCell, 'y', 0)
        }
    }

    private fun updateTarget(time: Long) {
        var next = target
        if (!canStroke || inCancelZone()) {
            next = -1
        } else {
            val entered = cells.indices.firstOrNull { it != target && isTarget(it) && inCore(it, x, y) }
            if (entered != null) {
                next = entered
            } else if (target >= 0 &&
                (!inHold(target, x, y) || !(isTarget(target) || registered.lastOrNull() == target))
            ) {
                next = -1
            }
        }
        if (next != target) {
            changes.add(Change(time, target, registered.toList()))
            target = next
            restSince = time
            restX = x
            restY = y
            if (next >= 0 && cells[next].role == ArteRole.Y && next !in registered) {
                // Y counts on entry (design §6.2); trackY / romajiOf drop it when it does not lead anywhere.
                registered.add(next)
                elementsVersion++
                yTracking = true
                yDeepInset = cells[next].area.inset(x, y)
                yDeepX = x
                yDeepY = y
                ySegmentX = segmentX
                ySegmentY = segmentY
                observer?.onEvent(time, StrokeEventKind.Y_ENTER, next, 'y', 1)
            }
        }
    }

    /**
     * The state as of [RELEASE_IGNORE_MS] before [releaseTime] when the changes since
     * then were a slip off a target: the finger had a target then and moved less than
     * the flick distance since. Null otherwise (the current state stands).
     */
    private fun undoSlip(releaseTime: Long): Change? {
        val limit = releaseTime - RELEASE_IGNORE_MS
        val first = changes.firstOrNull { it.time > limit } ?: return null
        if (first.previous < 0) return null
        val then = recent.lastOrNull { it.time <= limit } ?: recent.first()
        return if (hypot(x - then.x, y - then.y) < thresholds.flick) first else null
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
        private val NO_ACTIONS: List<KeyAction?> = listOf(null, null, null, null)

        /** The vowels a Y goes on to (や ゆ よ); before others it is dropped (design §6.1). */
        private const val Y_VOWELS = "auo"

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

        /** Resting this long back on the key drops the registered elements (Phase 2). */
        const val CANCEL_DWELL_MS = 120L

        /** Target changes this shortly before the finger lifts may be a slip (same as TurnEngine). */
        const val RELEASE_IGNORE_MS = TurnEngine.RELEASE_IGNORE_MS

        /** Dwell registration: resting this long in a target's core (only with dwellRegister). */
        const val DWELL_MS = 150L

        /** Resting = staying within this distance in dp, about a finger's tremor (for the timeouts). */
        const val REST_RADIUS_DP = 4f

        /** A corner bends at least this much off the segment's heading (design §6.2 CORNER_DEG). */
        const val CORNER_DEG = 45f
        private val COS_CORNER = cos(Math.toRadians(CORNER_DEG.toDouble())).toFloat()

        /** Movements shorter than this (dp) do not set a segment's heading (TurnEngine's noise). */
        const val NOISE_DP = TurnEngine.NOISE_DP

        /**
         * A Y the path bends less than this at is a straight pass and dropped. Real
         * strokes through Y bend 38° or more on the full-width and docked keys; straight
         * ones about 0°.
         */
        const val Y_PASS_DEG = 15f

        /** The up switch on the key itself: within this many degrees of straight up (design §6.5). */
        const val SWITCH_HALF_DEG = 30f

        /** How long positions are kept for the release-time undo. */
        private const val HISTORY_MS = 200L

        /** A single code as [KeyAction.MozcChar], several as [KeyAction.MozcSequence]. */
        fun actionFor(romaji: String): KeyAction =
            if (romaji.length == 1) KeyAction.MozcChar(romaji[0].code)
            else KeyAction.MozcSequence(IntArray(romaji.length) { romaji[it].code })
    }
}
