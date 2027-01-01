package org.mozkey.inputmethod.keyboard

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/**
 * アルテ word stroke recognizer (design §17, stage W1): a whole word in one stroke
 * (きょうと = K → Y → O → U → T → O), chosen in the settings instead of the syllable
 * swipe of [StrokeEngine] ("なぞり入力: 単語"). [StrokeEngine] itself is not changed;
 * this class shares its [StrokeEngine.Cell], [StrokeEngine.Thresholds], geometry
 * constants and the corner tracking rule, and is plain Kotlin as well (unit tested
 * with synthetic paths).
 *
 * The letters collected are sent once on release (decision 1), as one
 * [KeyAction.MozcSequence], so Mozc reads them like typed romaji.
 *
 * Rules (owner's decisions of §17.8, all as recommended):
 *  - The first letter ([items] [0], the head): the key the touch starts on, or the
 *    flick consonant latched on it exactly as in [StrokeEngine] (K → right = G, Y → L,
 *    the vowel keys' c X Q v). A vowel key (A I U E O) starts a word with its vowel
 *    when the finger heads anywhere but a punctuation / symbol flick (decision 7, see
 *    [classifyVowel]); the bottom-row sideways flicks (U → E = 。 …) stay punctuation.
 *    Released in the tap zone before leaving the key = the tap (the key's own letter).
 *  - Every cell (consonants, Y, vowels, N) is registered by a corner, with no limit on
 *    the number of letters. The pivot of the corner only has to be in the cell (grown
 *    by its exit margin), not in its core (decision 12): fast strokes cut the corners.
 *    Cells crossed in a straight line are not registered. A corner in the cell just
 *    registered (same letter) is ignored: the same letter twice is made by resting.
 *  - Y is registered when the finger enters its core, and dropped when the path went
 *    straight through it ([StrokeEngine.Y_PASS_DEG], unless the finger rested there),
 *    when no A / U / O follows it, or after Q (no "qy" rows); as the last letter it
 *    stays only right after the first consonant (K → Y = "ky", as in the syllable mode).
 *  - Resting (decision 2): while the finger stays within [StrokeEngine.REST_RADIUS_DP]
 *    in a cell, the cell counts. The 1st letter is there on arrival (the cell under
 *    the finger is the release cell); it is fixed [WORD_STOP_MS] after the stop (so a
 *    cell on a straight line stays a letter), then 250 ms after the stop makes 2, 500
 *    more makes 3, and every 250 more one more ([DwellTiming], §18.7: the 3rd waits;
 *    the 250 and 500 are settings, §24, the default given here).
 *    The count of a visit is max(automatic, rested): automatic is 1 for a corner or
 *    the release cell.
 *    きゅう = K → Y → U, rest on U until 2; がっこう = G … K (rest: 2) → O → U; けんさ =
 *    rest on N on the straight line E → N → S. Not on the first visit of the key the
 *    stroke started on (a finger that rests before moving should not double it).
 *  - The last letter is the cell the finger lifts in (core entry, kept within the exit
 *    margin). Consonants (other than N) at the end are not sent (decision 5), so every
 *    stroke is complete on its own; the first letter alone is still sent (K → S = "k",
 *    as decision 4 of the syllable mode).
 *  - N (decision 3, standard romaji): "n" for each N in the middle (n + vowel / Y =
 *    な行 / にゃ行, n + consonant = ん); at the end the run of n is made even ("nn"), so
 *    ん is complete. ん before a vowel / Y = rest on N until 2; before な行 = 3.
 *  - Released [CANCEL_DISTANCE_FACTOR] × the cell width (about half a function key)
 *    or more outside the 12 keys (function columns, above / below), after the stroke
 *    went to another cell or registered a letter: nothing is sent (decision 4). Short
 *    of that distance the cell the finger left the 12 keys from stays the last letter
 *    (an overshoot). A long flick straight out of the key (K → up = F) is still the flick.
 *  - Going back to the key it started on cancels nothing (decision 6: ここ, かく).
 *  - S → K / S → up (the 10-key, Phase 3) works as before when nothing was registered.
 *  - Spilling out and back (W2, design §17.3 B, decisions 8 / 9): the flicks of the
 *    cells toward the outside of the 12 keys (H → right = B, T → D, R → W, O → ー,
 *    K → up = F, H → P, A → left = c / up = X, Y → L, I → Q, U → v) are put in by
 *    leaving the 12 keys from that cell on that side, going [spillDepth] (a setting,
 *    [SPILL_DISTANCE_FACTOR] by default) × the cell width or more out, and coming back
 *    into the 12 keys (たべる = T → A → H, out right and back, → E → R → U). The cell's own letter registered by a corner
 *    just before is replaced (h → b, rested hh → bb) except on a vowel key (か → かぁ
 *    = K → A, up and back, → A; こー), but for an O after a vowel on the way to ー (ひー). Back on the same cell no letter of its own is added
 *    (the same visit: a rest there doubles the flick letter), except the vowel after
 *    c X Q v. Lifted outside instead, the rules above stay: the cancel at
 *    [CANCEL_DISTANCE_FACTOR], short of it the overshoot. Not for the first letter's
 *    own flick out of the key (K → up = F is the latch) nor for the bottom row's
 *    punctuation (no letter below the keys). But a vowel key's own c X Q v taken out of
 *    the 12 keys and back onto the key ends its visit as a spilled one does: the vowel
 *    is a new letter there (A → up, out and back → A = "xa" ぁ; [headFlickBack]).
 *  - Resting out there (§19.7): far enough out, a rest counts the flick letter by the
 *    rest schedule (there on arrival, fixed at [WORD_STOP_MS], 2 at 250 ms, 3 at 750,
 *    then every 250 by default: the same [timing] as on a cell): らっぱ = R → A → H, up, rest there (p, 250 ms: pp), → A. Coming
 *    back adds none of its own; a rest back on the cell goes on counting. Lifted out
 *    there the cancel / overshoot rules stay (the cancel always works).
 *
 *  - A small loop in a cell (W3, design §20, a prototype: [Loop]): the inward flick
 *    letters, which no spill reaches (K → right = G, S → z, N → M, R → up = J), are put
 *    in by turning [Loop.TURN_DEG] one way (either way round) within a box smaller than
 *    the cell, mostly in that cell: あご = A → K, loop → O; まんが = M … N → K, loop →
 *    A; K, loop → I = "gi" (on the first key as the latch). The cell's own letter
 *    registered before the loop is replaced (k → g, rested kk → gg; not on N: n + m is
 *    ん + M); what the loop ran over since it began (corners in the cells next to it, a
 *    Y, a spill) is dropped when it closes, and corners in its box after it are none.
 *    A second loop makes two (gg), and a rest after it counts on as on any cell.
 *
 *  - アルテ改 (design new-layout §4.1 D, §9.2 E; only where a cell has
 *    [StrokeEngine.Cell.entryRegisters], i.e. アルテ改's S T N R): such a key is
 *    registered when the finger enters its core and dropped after a straight pass,
 *    exactly as Y (だろう = D → A → R → O with R crossed at a shallow angle; あそこ), but
 *    not the key the first letter's inward flick reaches into (ず = S → right = z into
 *    T → U, む = N → right = m into R → U: the flick's way, as its corner). A Y
 *    or entry key entered after another one registered on entry (with no corner or
 *    rest between) judges its straight pass from where the finger left that one (its
 *    entry point while the finger is still in it) instead of the last corner, so a path
 *    bent in the first one is no turn at the next: N → A off the middles in とれない,
 *    bent in N, clips S's core and drops it (the design's simulation took the previous
 *    entry point, which counted N's bend at S: とれんさい). I's M and A's F spilled out
 *    of the 12 keys replace the vowel the corner registered (はま, そふぁ;
 *    [ArteLayout.KAI_VOWEL_KEY_CONSONANTS]) unless the finger rested on the vowel
 *    before going out (rule R, §9.2: きも = K → I, a short rest, out left, → O), where
 *    A's X and U's v keep the vowel. Also: a rest back on Y after its Z spilled out of
 *    the 12 keys adds the y (語中の じゃ = Z out and back, rest on Y, → A; on アルテ a
 *    rest there doubles L as before).
 *
 * Not yet (design §17.8): undoing the last stroke with ⌫ (W4).
 */
class WordStrokeEngine(
    private val cells: List<StrokeEngine.Cell>,
    private val origin: Int,
    private val thresholds: StrokeEngine.Thresholds,
    /** The rest schedule (the settings 「止まり連打の待ち時間」). */
    val timing: DwellTiming = DwellTiming.DEFAULT,
    /**
     * How far out of the 12 keys a spill must go (W2), in cell widths (the settings
     * 「はみ出しの深さ」, §17.3 B): kept within [MIN_SPILL_DISTANCE_FACTOR] ..
     * [MAX_SPILL_DISTANCE_FACTOR] (always short of the cancel), the default when not a number.
     */
    spillDepth: Float = SPILL_DISTANCE_FACTOR,
    /**
     * 止まり連打 (the setting 「長押しで繰り返す（止まり連打）」): false = a rest never
     * counts past 1, on a cell and out of the 12 keys alike. The 1st count stays (it only
     * fixes the cell the finger is on, the release cell already: けんさ's straight-line
     * N, the flick letter rested out there); the 2nd and on (kk, uu, nn, pp, アルテ改's
     * y after Z) are not made, and the guide shows no ring.
     */
    val dwellRepeat: Boolean = true,
) {

    /** The spill depth in use, in cell widths ([spillDepth] kept within its range). */
    val spillDepth: Float = clampSpillDepth(spillDepth)

    /**
     * One letter of the word: [cell] typed [count] times as [letter]. [spill] is the
     * side (Key.LEFT..Key.DOWN) of a flick letter put in by spilling out of the 12 keys
     * and back (W2), else -1. [loop] is the side of the inward flick letter put in by a
     * small loop in the cell (W3: K → G, S → z, N → M, R → J), else -1.
     */
    class Element(
        val id: Int, val cell: Int, val letter: Char, val count: Int, val rested: Boolean,
        val spill: Int = -1, val loop: Int = -1,
    ) {
        fun with(
            count: Int = this.count, rested: Boolean = this.rested, letter: Char = this.letter,
            spill: Int = this.spill, loop: Int = this.loop,
        ) = Element(id, cell, letter, count, rested, spill, loop)
    }

    /** What a release enters; [action] is null when the stroke was cancelled (nothing is sent). */
    class Result(val romaji: String, val action: KeyAction?)

    private class Change(
        val time: Long,
        val previousCurrent: Int,
        val previousVisit: Int,
        val previousItems: List<Element>,
    )

    private class Point(val time: Long, val x: Float, val y: Float)

    /**
     * A point of the loop tracking (W3): the path resampled every [Loop.STEP_DP]. [turn]
     * is the heading change summed up to the segment ending here (degrees,
     * counterclockwise positive), [cell] the cell holding that segment's middle (-1 for
     * none) and [length] its length.
     */
    private class LoopNode(val time: Long, val x: Float, val y: Float, val turn: Float, val cell: Int, val length: Float)

    private val start = cells[origin]
    private val vowelOrigin = start.role == ArteRole.VOWEL

    /**
     * アルテ改's word rules are on (design new-layout §4.1 D, §9.2): some cell is
     * registered on entry besides Y. The layout flag of every アルテ改 rule (the entry
     * base point, the vowel key consonants M F with rule R, the y after Z): no other
     * layout has an entry key.
     */
    private val kai = cells.any { it.entryRegisters }

    /**
     * The debug log's observer (design stroke-debug), or null (the setting off). Only
     * told what the engine decided; nothing here depends on it.
     */
    var observer: StrokeObserver? = null

    /** The 12-key area (the union of the cells). */
    private val areaLeft = cells.minOf { it.area.left }
    private val areaTop = cells.minOf { it.area.top }
    private val areaRight = cells.maxOf { it.area.right }
    private val areaBottom = cells.maxOf { it.area.bottom }
    private val cancelDistance = CANCEL_DISTANCE_FACTOR * cells.map { it.width }.average().toFloat()
    /** [spillDepth] in px: the one threshold of the spill, its guide, feedback and the rest out there (W2). */
    private val spillDistance = this.spillDepth * cells.map { it.width }.average().toFloat()

    /**
     * The flick letter of each cell on each side (Key.LEFT..Key.DOWN) that faces the
     * outside of the 12 keys (no cell there), or null: B D W ー on the right, c L Q v on
     * the left, X F P above; nothing below (the bottom row's flicks there are symbols).
     */
    private val spills: List<List<Char?>> = cells.map { c ->
        (Key.LEFT..Key.DOWN).map { side ->
            val d = Dir8.ofFlick(side)
            val tx = c.centerX + d.dx * c.width
            val ty = c.centerY + d.dy * c.height
            if (cells.any { it.area.inset(tx, ty) >= 0f }) {
                null
            } else {
                c.flicks.getOrNull(side)
                    ?: '-'.takeIf { (c.plain.getOrNull(side) as? KeyAction.MozcChar)?.code == '-'.code }
            }
        }
    }

    /**
     * W3: the side (Key.LEFT..Key.DOWN) of each cell's inward flick letter, the one a
     * small loop in the cell puts in, or -1: a letter flick toward another cell of the
     * 12 keys (so no spill can reach it). K → right = G, S → right = z, N → right = M,
     * R → up = J; every other letter flick faces the outside (W2) or is none.
     */
    private val loopSides: IntArray = IntArray(cells.size) { i ->
        (Key.LEFT..Key.DOWN).firstOrNull { side -> cells[i].flicks.getOrNull(side) != null && spills[i][side] == null } ?: -1
    }

    private val loopMaxSize = Loop.MAX_SIZE_FACTOR * cells.map { min(it.width, it.height) }.average().toFloat()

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

    var x = 0f
        private set
    var y = 0f
        private set

    /** The latched flick (Key.LEFT..Key.DOWN), or -1. */
    var latchedFlick = -1
        private set

    /** A vowel key's touch is a plain flick (punctuation / symbol), not a word. */
    private var plain = false

    var inTapZone = true
        private set
    private var tapZoneSince = 0L

    /** True once the finger has left the key it started on. */
    var leftOrigin = false
        private set

    /** The cell under the finger (the last letter if it lifts now), or -1. The key itself until [leftOrigin]. */
    var current = -1
        private set

    /** The id of the element that belongs to the current visit of [current], or -1. */
    private var visit = -1

    /** Rest counts of the current visit. */
    private var visitDwell = 0
    private var restSince = 0L
    private var restX = 0f
    private var restY = 0f
    private var restCounted = 0

    /** The finger has been on a cell other than the key it started on. */
    private var visitedOther = false

    // Spilling out of the 12 keys (W2): the cell the finger left them from, the side
    // (at the deepest point so far) and how deep it went; the last point inside.
    private var away = false
    private var awayCell = -1
    private var awaySide = -1
    private var awayDepth = 0f
    private var insideX = 0f
    private var insideY = 0f

    // Resting out there (W2, §19.7): the excursion's cell and side (cell × 4 + side, -1
    // while no spill is ready), the element the rest counts on (-1 before its 1st count)
    // and its count.
    private var outKey = -1
    private var outVisit = -1
    private var outDwell = 0

    // The excursion out of the 12 keys a loop closed on (W3): coming back spills nothing.
    private var awayLooped = false

    /** When the last loop closed (a release just after it is no slip to undo). */
    private var loopClosedAt = Long.MIN_VALUE

    // Loop tracking (W3): the resampled path since the last reset, the heading of its
    // last segment, the candidate shown by the guide (the window turning the most) and
    // the box of the last loop (corners in it belong to the loop).
    private val loopNodes = ArrayList<LoopNode>()
    private var loopHeading = 0f
    private var loopHasHeading = false
    private var loopTurn = 0f
    private var loopFrom = -1L
    private var loopBoxCell = -1
    private var loopBoxLeft = 0f
    private var loopBoxTop = 0f
    private var loopBoxRight = 0f
    private var loopBoxBottom = 0f

    /**
     * While the finger turns in a cell with an inward flick letter (W3): that cell,
     * once the turn reaches [Loop.SHOW_FRACTION] of a loop; -1 otherwise.
     */
    var loopCell = -1
        private set

    /** How far the loop in [loopCell] has turned (0..1; 1 closes it), or -1. */
    var loopProgress = -1f
        private set

    /** The loop of [loopCell] turns clockwise on the screen. */
    var loopClockwise = false
        private set

    /** The side (Key.LEFT..Key.DOWN) of [loopCell]'s inward flick letter (G z M J), or -1. */
    val loopSide: Int get() = if (loopCell >= 0) loopSides[loopCell] else -1

    private val list = ArrayList<Element>()
    private var nextId = 0

    /** The letters so far, the first letter (head) included, without the release cell. */
    val items: List<Element> get() = list

    /** Bumped on every change of [items]. */
    var itemsVersion = 0
        private set

    /** Counts registrations and rest increments (the view's feedback). */
    var registrations = 0
        private set

    private val changes = ArrayList<Change>()
    private val recent = ArrayDeque<Point>()

    // Corner tracking (StrokeEngine's rule).
    private var segmentX = 0f
    private var segmentY = 0f
    private var pivotX = 0f
    private var pivotY = 0f
    private var headingX = 0f
    private var headingY = 0f
    private var hasHeading = false

    // Straight passes through a Y registered on entry.
    private var yId = -1
    private var yCell = -1
    private var yDeepInset = 0f
    private var yDeepX = 0f
    private var yDeepY = 0f
    private var ySegmentX = 0f
    private var ySegmentY = 0f

    // アルテ改 (D): where the last Y or entry key (S T N R) registered on entry was entered,
    // while no corner or rest came after it, and where the finger left it (the base of the
    // next one's straight pass, design new-layout §4.1: the point left, else the entry
    // point), and the keys registered that way (a loop on N replaces such an N, unless rested).
    private var entryValid = false
    private var entryX = 0f
    private var entryY = 0f
    private var entryLeft = false
    private var entryLeftX = 0f
    private var entryLeftY = 0f
    private val entryIds = HashSet<Int>()

    init {
        list.add(Element(nextId++, origin, start.letter, 1, false))
        current = origin
        visit = list[0].id
    }

    /** The first letter: the latched flick consonant, else the key's own letter. */
    val consonant: Char get() = (if (latchedFlick >= 0) start.flicks[latchedFlick] else null) ?: start.letter

    val atRest: Boolean get() = inTapZone && latchedFlick < 0 && !leftOrigin

    /** A vowel key's plain flick: the direction (Key.LEFT..Key.DOWN) as the plain rule reads it now, or -1. */
    val plainDirection: Int
        get() = if (plain && !inTapZone) fourWay(x - downX, y - downY) else -1

    /** A release now would fire the key's up switch (S → K: the 10-key). */
    val switchPending: Boolean
        get() = list.size == 1 && switchAt(x, y)

    /** A release now would send nothing (outside the 12 keys, design §17.6). */
    val cancelPending: Boolean
        get() = !plain && cancelAt(x, y, list) && !switchPending

    /**
     * While the finger is outside the 12 keys: the cell it left them from, when the
     * side it is out on has a flick letter that coming back would put in (W2), else -1.
     */
    val spillCell: Int
        get() = if (away && !awayLooped && spillAllowed() && spillLetter(awayCell, awaySide) != null) awayCell else -1

    /** The side (Key.LEFT..Key.DOWN) of [spillCell], or -1. */
    val spillDirection: Int
        get() = if (spillCell >= 0) awaySide else -1

    /** Coming back into the 12 keys now puts the flick letter of [spillCell] in (the finger went far enough out). */
    val spillReady: Boolean
        get() = spillCell >= 0 && awayDepth >= spillDistance

    /**
     * While [spillReady]: how many of the flick letter the word has there already
     * (counted by resting out there, or put in by the same flick just before); 0 while
     * it is only what coming back would put in (W2, §19.7).
     */
    val spillCount: Int
        get() = if (restingOut()) list.firstOrNull { it.id == outVisit }?.count ?: 0 else 0

    /** The romaji a release now would send. */
    fun romaji(): String = when {
        inTapZone && !leftOrigin -> start.letter.toString()
        plainDirection >= 0 -> plainResult(plainDirection).romaji
        cancelPending -> ""
        else -> romajiOf(list, current, visit)
    }

    /** The romaji of the letters registered so far, without the release cell (the fixed part of the guide). */
    fun registeredRomaji(): String = if (inTapZone && !leftOrigin) start.letter.toString() else romajiOf(list, -1, -1)

    /**
     * While spilled out: [registeredRomaji] without the flick letter of [spillCount]
     * (the guide shows that one as its label, [spillCount] times: "らPP", "こーー").
     */
    fun registeredRomajiBeforeSpill(): String =
        if (spillCount > 0) romajiOf(list.filter { it.id != outVisit }, -1, -1) else registeredRomaji()

    /**
     * While a loop is under way ([loopCell] ≥ 0): how many of the inward flick letter
     * the word would have there once it closes (1; 2 for a second loop or a rested kk).
     */
    val loopCount: Int
        get() = if (loopCell >= 0) loopResult(loopCell, loopFrom, -1).second.count else 0

    /**
     * While a loop is under way: the registered romaji as the closed loop would leave
     * it, without its flick letter (the guide shows that one as its label, [loopCount]
     * times: "あG", "まんG"); the letters the loop has run over do not count.
     */
    fun registeredRomajiBeforeLoop(): String {
        if (loopCell < 0) return registeredRomaji()
        val (items, e) = loopResult(loopCell, loopFrom, -1)
        return romajiOf(items.filter { it.id != e.id }, -1, -1)
    }

    /**
     * The target map of the guide (design §17.5-3): while the letters end in
     * consonants (the syllable being made), each vowel cell → what that syllable would
     * become there ("ta" … "to"; the first consonant also Y → "ky"). Empty after a vowel.
     */
    fun syllableMap(): List<Pair<Int, String>> {
        if (plain) return emptyList()
        // Registered letters only: a consonant crossed on the way does not change the map.
        val items: List<Element> = list
        val raw = rawLetters(items)
        val cluster = raw.takeLastWhile { it !in VOWELS && it != '-' }
        if (cluster.isEmpty()) return emptyList()
        val base = RomajiComposer.compose(raw.dropLast(cluster.length))
        val out = ArrayList<Pair<Int, String>>()
        for (i in cells.indices) {
            val cell = cells[i]
            val vowel = cell.role == ArteRole.VOWEL
            val yAfterFirst = cell.role == ArteRole.Y && items.size == 1 && start.role != ArteRole.Y &&
                consonant !in ArteLayout.CONSONANTS_WITHOUT_Y
            if (!vowel && !yAfterFirst) continue
            if (vowel && i == origin && !leftOrigin) continue
            val full = RomajiComposer.compose(romajiOf(items + Element(-1, i, cell.letter, 1, false), i, -2))
            out.add(i to if (full.startsWith(base)) full.substring(base.length) else full)
        }
        return out
    }

    /**
     * How far the current rest is toward the next count (0..1), or -1 when resting
     * does not count here (for the guide's ring). The 1st letter is there on arrival,
     * so a fresh rest's ring runs from the stop to the 2nd (the quiet fixing of the 1st
     * at [WORD_STOP_MS] is no turn of the ring): one full ring = one more letter.
     */
    fun restProgress(time: Long): Float {
        // Without 止まり連打 the ring (one turn = one more letter) never completes: none.
        if (!countsAnyRest() || !dwellRepeat) return -1f
        val from = restSum(restCounted)
        val to = restSum(restCounted + if (dwell() == 0) 2 else 1)
        return ((time - restSince - from).toFloat() / (to - from)).coerceIn(0f, 1f)
    }

    fun down(x: Float, y: Float, time: Long) {
        downX = x
        downY = y
        this.x = x
        this.y = y
        tapZoneSince = time
        resetRest(time)
        restX = x
        restY = y
        recent.addLast(Point(time, x, y))
        segmentX = x
        segmentY = y
        pivotX = x
        pivotY = y
        insideX = x
        insideY = y
        restartLoop(time, x, y)
    }

    /** Returns true when the state shown by the guide changed. */
    fun move(x: Float, y: Float, time: Long): Boolean {
        val before = snapshot()
        val loopBefore = loopShown()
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
        if (!inZone && !leftOrigin) {
            if (vowelOrigin) classifyVowel(dx, dy) else classify(dx, dy)
            setHead()
        }
        // Still in the tap zone the finger has not left the key: on a key narrower than
        // the tap zone (e.g. 28.5 dp cells, アルテ改2 on a narrow side dock: hold edge 17.25 dp < 18 dp)
        // a point between the two would otherwise skip the latch (E → F, M → V, D → B).
        if (!leftOrigin && !inZone && !inHold(origin, x, y)) leftOrigin = true
        if (loopBoxCell >= 0 && loopBoxDistance(x, y) > 2 * thresholds.turn) loopBoxCell = -1
        trackCorner(x, y, time)
        trackY(x, y, time)
        trackSpill(x, y, time)
        updateCurrent(time)
        trackLoop(x, y, time)
        syncOut(time)
        if (hypot(x - restX, y - restY) > StrokeEngine.REST_RADIUS_DP * thresholds.density) {
            resetRest(time)
            restX = x
            restY = y
        }
        return snapshot() != before || loopShown() != loopBefore
    }

    /** Applies the timeouts (unlatch, rest counts) while the finger does not move. */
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
        if (latchedFlick >= 0 && inTapZone && !leftOrigin) {
            add(maxOf(restSince, tapZoneSince) + StrokeEngine.UNLATCH_DWELL_MS)
        }
        if (countsAnyRest() && restCountsMore(dwell())) add(restSince + restDeadline(restCounted + 1))
        return deadline
    }

    /** The finger lifted at [time]; null when another finger commits this touch. */
    fun release(time: Long?): Result {
        if (time != null) checkTimeouts(time)
        plainDirection.takeIf { it >= 0 }?.let { return plainResult(it) }
        if (inTapZone && !leftOrigin) {
            val tap = start.letter.toString()
            return Result(tap, StrokeEngine.actionFor(tap))
        }
        val undone = if (time != null) undoSlip(time) else null
        val items = undone?.previousItems ?: list
        val cell = undone?.previousCurrent ?: current
        val visitId = undone?.previousVisit ?: visit
        val switch = start.upSwitch
        if (switch != null && items.size == 1 && switchAt(x, y)) return Result("", switch)
        if (undone == null && cancelAt(x, y, items)) return Result("", null)
        val romaji = romajiOf(items, cell, visitId)
        return Result(romaji, StrokeEngine.actionFor(romaji))
    }

    // ------------------------------------------------------------------ internals

    private fun snapshot(): Long =
        (latchedFlick + 1).toLong() or
            ((current + 1).toLong() shl 8) or
            ((if (inTapZone) 1L else 0L) shl 16) or
            ((if (leftOrigin) 1L else 0L) shl 17) or
            ((if (switchPending) 1L else 0L) shl 18) or
            ((plainDirection + 1).toLong() shl 19) or
            ((if (cancelPending) 1L else 0L) shl 22) or
            ((if (spillReady) 1L else 0L) shl 23) or
            ((spillDirection + 1).toLong() shl 24) or
            ((spillCell + 1).toLong() shl 27) or
            (itemsVersion.toLong() shl 32)

    private fun fourWay(dx: Float, dy: Float): Int = when {
        abs(dx) >= abs(dy) -> if (dx < 0) Key.LEFT else Key.RIGHT
        else -> if (dy < 0) Key.UP else Key.DOWN
    }

    /** A vowel key's plain flick toward [direction], as before: the symbol, else the flick consonant alone, else the vowel. */
    private fun plainResult(direction: Int): Result {
        start.plain.getOrNull(direction)?.let { return Result("", it) }
        val letter = (start.flicks.getOrNull(direction) ?: start.letter).toString()
        return Result(letter, StrokeEngine.actionFor(letter))
    }

    /** The head follows the latch while the finger is on the key. */
    private fun setHead() {
        val letter = if (vowelOrigin && latchedFlick < 0) start.letter else consonant
        if (list[0].letter != letter) {
            list[0] = list[0].with(letter = letter)
            itemsVersion++
        }
    }

    /**
     * The targets of the first letter's latch rule, as in the syllable mode: the vowels
     * and Y (a straight stroke toward them never latches a flick, design §12).
     */
    private fun latchTarget(i: Int): Boolean {
        val c = cells[i]
        return when (c.role) {
            ArteRole.VOWEL -> true
            ArteRole.Y -> i != origin && start.role != ArteRole.Y
            ArteRole.CONSONANT -> false
        }
    }

    /** [StrokeEngine]'s latch for consonant keys and Y. */
    private fun classify(dx: Float, dy: Float) {
        val angle = TurnEngine.angleOf(dx, dy)
        var best = -1
        var bestDiff = Float.MAX_VALUE
        for (dir in Key.LEFT..Key.DOWN) {
            if (start.flicks.getOrNull(dir) == null) continue
            val diff = TurnEngine.angleDiff(angle, Dir8.ofFlick(dir).angle)
            if (diff <= StrokeEngine.FLICK_HALF_DEG && diff < bestDiff) {
                best = dir
                bestDiff = diff
            }
        }
        if (best < 0) return
        for (i in cells.indices) {
            if (!latchTarget(i)) continue
            val c = cells[i]
            if (TurnEngine.angleDiff(angle, TurnEngine.angleOf(c.centerX - downX, c.centerY - downY)) <= bestDiff) return
        }
        // Moving the latch (G → F) needs the finger to head that way too: R → W, then on
        // toward A passes "up" from the touch-down point on its way, and must stay W.
        if (latchedFlick >= 0 && best != latchedFlick && hasHeading &&
            TurnEngine.angleDiff(TurnEngine.angleOf(headingX, headingY), Dir8.ofFlick(best).angle) > StrokeEngine.FLICK_HALF_DEG
        ) {
            return
        }
        latchedFlick = best
    }

    /**
     * A vowel key (decision 7): the nearest flick direction (consonant c X Q v, or a
     * punctuation / symbol flick) within its 4-way sector wins unless the finger heads
     * at least as much toward a neighboring cell in another row (E → I, U → N: the
     * word). The cells of the key's own row are not counted, so the bottom-row sideways
     * flicks (U → E = 。, E → O = 、 …) stay punctuation. A direction without a flick
     * starts the word; moving toward a cell never removes a latched consonant.
     *
     * A letter flick toward another cell (inward: アルテ改2's E → right = F, toward G) is
     * not latched here: E → G is a word (えが), and the letter is the loop's (W3; E, loop
     * = F as the first letter, [closeLoop]). No vowel key of アルテ / アルテ改 has one
     * (c X Q v M all face the outside), so they are unchanged.
     */
    private fun classifyVowel(dx: Float, dy: Float) {
        val angle = TurnEngine.angleOf(dx, dy)
        var best = -1
        var bestDiff = Float.MAX_VALUE
        for (dir in Key.LEFT..Key.DOWN) {
            val letter = start.flicks.getOrNull(dir)?.takeIf { dir != loopSides[origin] }
            if (letter == null && start.plain.getOrNull(dir) == null) continue
            val diff = TurnEngine.angleDiff(angle, Dir8.ofFlick(dir).angle)
            if (diff <= StrokeEngine.FLICK_HALF_DEG && diff < bestDiff) {
                best = dir
                bestDiff = diff
            }
        }
        val vetoed = best >= 0 && cells.indices.any { i ->
            val c = cells[i]
            i != origin &&
                abs(c.centerY - start.centerY) >= start.height / 2f &&
                abs(c.centerY - start.centerY) < start.height * 1.5f &&
                abs(c.centerX - start.centerX) < start.width * 1.5f &&
                TurnEngine.angleDiff(angle, TurnEngine.angleOf(c.centerX - downX, c.centerY - downY)) <= bestDiff
        }
        when {
            best < 0 || vetoed -> plain = false
            start.flicks.getOrNull(best) != null -> {
                latchedFlick = best
                plain = false
            }
            else -> {
                latchedFlick = -1
                plain = true
            }
        }
    }

    private fun countsRest(): Boolean = !plain && leftOrigin && current >= 0 && inHold(current, x, y) && !restingOut()

    /** Out of the 12 keys far enough for a flick letter (W2): a rest there counts that letter (§19.7). */
    private fun restingOut(): Boolean = !plain && spillReady

    private fun countsAnyRest(): Boolean = countsRest() || restingOut()

    /** The count of what the rest counts on: the visit of [current], or the flick letter out there. */
    private fun dwell(): Int = if (restingOut()) outDwell else visitDwell

    /**
     * Follows the excursion the rest out there belongs to: on reaching the spill
     * distance (or on a new side) the rest starts over; the flick letter just put in by
     * the same cell and side (an earlier excursion) is the same visit, as back on a cell.
     */
    private fun syncOut(time: Long) {
        val key = if (restingOut()) awayCell * 4 + awaySide else -1
        if (key == outKey) return
        outKey = key
        resetRest(time)
        restX = x
        restY = y
        val last = list.last()
        if (key >= 0 && last.cell == awayCell && last.spill == awaySide) {
            outVisit = last.id
            outDwell = last.count
        } else {
            outVisit = -1
            outDwell = 0
        }
    }

    /** A rest may make one more count on what has [count] so far: always, or only the 1st without [dwellRepeat]. */
    private fun restCountsMore(count: Int): Boolean = dwellRepeat || count < 1

    private fun resetRest(time: Long) {
        restSince = time
        restCounted = 0
    }

    private fun checkTimeouts(time: Long) {
        if (latchedFlick >= 0 && inTapZone && !leftOrigin &&
            time - maxOf(restSince, tapZoneSince) >= StrokeEngine.UNLATCH_DWELL_MS
        ) {
            latchedFlick = -1
            setHead()
        }
        if (countsRest()) {
            while (restCountsMore(visitDwell) && time - restSince >= restDeadline(restCounted + 1)) {
                restCounted++
                visitDwell++
                rest(time)
            }
        } else if (restingOut()) {
            while (restCountsMore(outDwell) && time - restSince >= restDeadline(restCounted + 1)) {
                restCounted++
                outDwell++
                restOut(time)
            }
        }
    }

    /**
     * From [restSince] to the [k]-th count of the current rest, by the schedule: the
     * rest started at visit count [visitDwell] − [restCounted] (a finger that drifted
     * and stopped again goes on from the visit's count), so each step takes the
     * interval of the count it makes; the 1st takes none (there on arrival).
     */
    private fun restSum(k: Int): Long {
        val base = dwell() - restCounted
        var t = 0L
        for (j in 1..k) t += timing.interval(base + j)
        return t
    }

    /**
     * When the [k]-th count of the current rest is made: [restSum], but not before the
     * stop is sure (with the 2nd interval at its shortest, [WORD_STOP_MS], counts 1 and 2
     * fall due together and one [checkTimeouts] makes both, the 2nd with its feedback).
     */
    private fun restDeadline(k: Int): Long = maxOf(restSum(k), WORD_STOP_MS)

    /**
     * One more rest count on the current visit. The finger stopped: the next segment
     * starts here. Feedback (registrations) only from the 2nd count on: the 1st was
     * there on arrival (the release cell), fixing it changes nothing the finger feels.
     */
    private fun rest(time: Long) {
        entryValid = false
        segmentX = x
        segmentY = y
        pivotX = x
        pivotY = y
        hasHeading = false
        // A loop drawn after the stop starts there (W3): it never reaches back over the count.
        restartLoop(time, x, y)
        val index = list.indexOfFirst { it.id == visit }
        if (index >= 0 && kai && visitDwell > list[index].count && yAfterSpill(list[index])) {
            // アルテ改: back on Y after its Z (語中の じゃ, design new-layout §3.1 A0): the rest is the y.
            record(time)
            val e = Element(nextId++, current, cells[current].letter, 1, true)
            list.add(index + 1, e)
            visit = e.id
            // A fresh rest on the y: another full wait makes it two, as on any cell.
            visitDwell = 1
            resetRest(time)
            itemsVersion++
            registrations++
            observer?.onEvent(time, StrokeEventKind.REST, current, e.letter, 1)
        } else if (index >= 0) {
            val e = list[index]
            if (visitDwell > e.count || !e.rested) {
                record(time)
                list[index] = e.with(count = maxOf(e.count, visitDwell), rested = true)
                itemsVersion++
                if (visitDwell > e.count) registrations++
                observer?.onEvent(time, StrokeEventKind.REST, current, e.letter, maxOf(e.count, visitDwell))
            }
        } else {
            record(time)
            val e = Element(nextId++, current, cells[current].letter, visitDwell, true)
            list.add(e)
            visit = e.id
            itemsVersion++
            if (visitDwell > 1) registrations++
            observer?.onEvent(time, StrokeEventKind.REST, current, e.letter, visitDwell)
        }
    }

    /**
     * One more rest count out of the 12 keys, far enough for the flick letter (W2,
     * §19.7: らっぱ = R → A → H, up, rest there: p, 250 ms: pp, → A). The 1st count puts
     * the letter in as coming back would (h → p when H led out), from the 2nd on it is
     * one more of it. Feedback from the 2nd count on: the 1st was announced when the
     * finger got far enough out (a rested hh that becomes pp is no new count either).
     * Lifted out there, the rules of [cancelAt] and the overshoot stay: past the cancel
     * distance nothing is sent, short of it the counted letters end the word (こーー).
     */
    private fun restOut(time: Long) {
        val letter = spillLetter(awayCell, awaySide) ?: return
        entryValid = false
        segmentX = x
        segmentY = y
        pivotX = x
        pivotY = y
        hasHeading = false
        restartLoop(time, x, y)
        val index = list.indexOfFirst { it.id == outVisit }
        if (index >= 0) {
            val e = list[index]
            if (outDwell > e.count || !e.rested) {
                record(time)
                list[index] = e.with(count = maxOf(e.count, outDwell), rested = true)
                itemsVersion++
                if (outDwell > e.count) registrations++
                observer?.onEvent(time, StrokeEventKind.SPILL, awayCell, e.letter, maxOf(e.count, outDwell))
            }
            return
        }
        record(time)
        val last = list.last()
        val e: Element
        if (wayOut(last, awayCell, letter)) {
            // The rested hh that led out stays two (bb), as coming back would make it.
            e = last.with(letter = letter, spill = awaySide, count = maxOf(last.count, outDwell), rested = true)
            list[list.size - 1] = e
            if (yId == e.id) yId = -1
        } else {
            e = Element(nextId++, awayCell, letter, outDwell, true, awaySide)
            list.add(e)
        }
        outVisit = e.id
        outDwell = e.count
        itemsVersion++
        observer?.onEvent(time, StrokeEventKind.SPILL, awayCell, e.letter, e.count)
    }

    private fun record(time: Long) {
        changes.add(Change(time, current, visit, list.toList()))
    }

    /** [e] is a flick letter spilled out of Y (Z on アルテ改), the finger back on that Y and nothing after it. */
    private fun yAfterSpill(e: Element): Boolean =
        e.spill >= 0 && cells[e.cell].role == ArteRole.Y && e.letter != cells[e.cell].letter &&
            e.cell == current && list.last().id == e.id

    /**
     * The last letter is [cell] typed as its own letter (a repeat needs resting), or
     * a flick letter spilled from [cell] (W2: back on the cell it is the same visit),
     * but for a vowel key's c X Q v, which its vowel may follow (かぁ = "kaxa").
     */
    private fun isRepeat(items: List<Element>, cell: Int): Boolean {
        val last = items.last()
        if (last.cell != cell) return false
        if (last.letter == cells[cell].letter) return true
        // A loop's letter (W3): back on the cell it is the same visit (a rest doubles it).
        if (last.loop >= 0) return true
        return last.spill >= 0 && !(cells[cell].role == ArteRole.VOWEL && last.letter in 'a'..'z')
    }

    private fun updateCurrent(time: Long) {
        if (!leftOrigin || plain) return
        val entered = cells.indices.firstOrNull { it != current && inCore(it, x, y) }
        var next = current
        if (entered != null) {
            next = entered
        } else if (current >= 0 && !inHold(current, x, y) && outside(x, y) <= 0f) {
            // Outside the 12 keys the cell the finger left them from stays the last
            // letter (an overshoot past A I U, H T R, O … still enters the word, short
            // of the cancel distance, design §17.6).
            next = -1
        }
        if (next == current) return
        record(time)
        current = next
        visitDwell = 0
        resetRest(time)
        restX = x
        restY = y
        visit = -1
        if (next < 0) return
        if (next != origin) visitedOther = true
        if (isRepeat(list, next)) {
            // Back on the cell just registered: the same visit as far as counts go.
            visit = list.last().id
            return
        }
        val isY = cells[next].role == ArteRole.Y
        // アルテ改 (D): the first letter's inward flick reaches into the key next to it
        // (S → right = z into T, N → right = m into R): that key is the flick's way, not a
        // letter entered, as a corner there is no letter ([corner]'s LATCH_TURN). Else
        // ず = S → right → U is "ztu" (zつ), む "mru".
        val latchWay = !isY && list.size == 1 && latchedFlick >= 0 && next == latchNeighbor()
        if (!latchWay && (isY || cells[next].entryRegisters)) {
            // Y counts on entry (design §6.2, §17.2.1); trackY / romajiOf drop it when it
            // leads nowhere. アルテ改's S T N R as well (D): trackY drops them after a straight pass.
            val e = Element(nextId++, next, cells[next].letter, 1, false)
            list.add(e)
            visit = e.id
            itemsVersion++
            registrations++
            yId = e.id
            yCell = next
            yDeepInset = cells[next].area.inset(x, y)
            yDeepX = x
            yDeepY = y
            if (kai && entryValid) {
                // D: from the entry key (or Y) entered just before, with no corner since: a
                // turn in the first one is no turn at the next (N → A through Y's or S's
                // core). From where the finger left it, so its bend does not count here.
                ySegmentX = if (entryLeft) entryLeftX else entryX
                ySegmentY = if (entryLeft) entryLeftY else entryY
            } else {
                ySegmentX = segmentX
                ySegmentY = segmentY
            }
            if (!isY) entryIds.add(e.id)
            if (kai) {
                entryValid = true
                entryX = x
                entryY = y
                entryLeft = false
            }
            observer?.onEvent(time, if (isY) StrokeEventKind.Y_ENTER else StrokeEventKind.N_ENTER, next, e.letter, 1)
        }
    }

    /** StrokeEngine's corner tracking: segments with a pivot; a corner at [CORNER_DEG] or more. */
    private fun trackCorner(x: Float, y: Float, time: Long) {
        val noise = StrokeEngine.NOISE_DP * thresholds.density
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
            val bend = if (observer != null) bendDeg(wx / w * headingX + wy / w * headingY) else 0f
            segmentX = cornerX
            segmentY = cornerY
            pivotX = x
            pivotY = y
            headingX = wx / w
            headingY = wy / w
            entryValid = false
            corner(cornerX, cornerY, time, bend)
        }
    }

    /**
     * A corner at ([px], [py]): registers the cell there (cell-wide, decision 12).
     * [bend] (degrees) is only told to the [observer].
     */
    private fun corner(px: Float, py: Float, time: Long, bend: Float) {
        if (plain || !leftOrigin) {
            observer?.onCorner(time, px, py, bend, pivotCell(px, py), CornerOutcome.ON_START_KEY)
            return
        }
        val cell = pivotCell(px, py)
        if (cell < 0) {
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.NO_CELL)
            return
        }
        // The turn at the end of the first letter's flick (K → G, which on narrow keys
        // reaches into H, then on to a vowel) is no letter: the cell next to the key in
        // the flick's direction is always a consonant, and "gh", "jt" … spell nothing.
        if (list.size == 1 && latchedFlick >= 0 && cell == latchNeighbor()) {
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.LATCH_TURN)
            return
        }
        // After a loop (W3), a corner in its box is the end of the loop, not a letter
        // (a loop drawn over the edge of the cell must not register the cell next to it).
        if (loopBoxCell >= 0 && cell != loopBoxCell && loopBoxDistance(px, py) <= StrokeEngine.NOISE_DP * thresholds.density) {
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.LOOP_BOX)
            return
        }
        if (isRepeat(list, cell)) {
            if (cell == current && visit < 0) visit = list.last().id
            // アルテ改 (D): a corner in the key registered on entry confirms it (no straight pass to drop).
            if (cells[cell].entryRegisters && yId == list.last().id) yId = -1
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.SAME_CELL)
            return
        }
        val visitIndex = list.indexOfFirst { it.id == visit }
        // アルテ改 (D): found late, in the key registered on entry just before the next cell's letter: that key.
        if (visitIndex > 0 && cells[cell].entryRegisters && list[visitIndex - 1].cell == cell) {
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.SAME_CELL)
            return
        }
        // The visit already has its letter (a Y on entry, a rest): kept, max rule.
        if (cell == current && visitIndex >= 0) {
            observer?.onCorner(time, px, py, bend, cell, CornerOutcome.VISIT_HAS_LETTER)
            return
        }
        record(time)
        val e = Element(nextId++, cell, cells[cell].letter, 1, false)
        if (cell == current) {
            list.add(e)
            visit = e.id
        } else if (visitIndex >= 0) {
            // Found late, after the finger reached the next cell: before that cell's letter.
            list.add(visitIndex, e)
        } else {
            list.add(e)
        }
        itemsVersion++
        registrations++
        observer?.onCorner(time, px, py, bend, cell, CornerOutcome.REGISTERED)
    }

    /** The cell holding a pivot: inside a cell grown by its exit margin (the deepest), or -1. */
    private fun pivotCell(px: Float, py: Float): Int {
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

    /** The cell next to the key in the direction of the latched flick, or -1. */
    private fun latchNeighbor(): Int {
        if (latchedFlick < 0) return -1
        val d = Dir8.ofFlick(latchedFlick)
        val tx = start.centerX + d.dx * start.width
        val ty = start.centerY + d.dy * start.height
        return cells.indices.firstOrNull { cells[it].area.inset(tx, ty) >= 0f } ?: -1
    }

    /** Drops a Y (アルテ改: an S T N R) registered on entry that the path went straight through, once the finger has left it. */
    private fun trackY(x: Float, y: Float, time: Long) {
        if (yId < 0) return
        val index = list.indexOfFirst { it.id == yId }
        if (index < 0) {
            yId = -1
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
        // アルテ改 (D): the finger left the key entered last; the next one judges from here.
        if (kai && entryValid) {
            entryLeft = true
            entryLeftX = x
            entryLeftY = y
        }
        val dropped = yId
        yId = -1
        if (list[index].rested) return
        val noise = StrokeEngine.NOISE_DP * thresholds.density
        if (hypot(yDeepX - ySegmentX, yDeepY - ySegmentY) < noise || hypot(x - yDeepX, y - yDeepY) < noise) return
        val bend = TurnEngine.angleDiff(
            TurnEngine.angleOf(yDeepX - ySegmentX, yDeepY - ySegmentY),
            TurnEngine.angleOf(x - yDeepX, y - yDeepY),
        )
        if (bend < StrokeEngine.Y_PASS_DEG) {
            record(time)
            list.removeAt(index)
            if (visit == dropped) visit = -1
            itemsVersion++
            if (cells[yCell].role == ArteRole.Y) {
                observer?.onEvent(time, StrokeEventKind.Y_DROP, yCell, 'y', 0)
            } else {
                observer?.onEvent(time, StrokeEventKind.N_DROP, yCell, cells[yCell].letter, 0)
            }
        }
    }

    /** The letters as typed, without the Y rules or the closing (for the guide's syllable map). */
    private fun rawLetters(items: List<Element>): String {
        val out = StringBuilder()
        for (e in items) repeat(e.count) { out.append(e.letter) }
        return out.toString()
    }

    /**
     * What [items] send with the finger lifting on [cell] ([visitId]: the element of
     * that visit, -1 when it has none; -2 when [items] already end with it).
     */
    private fun romajiOf(items: List<Element>, cell: Int, visitId: Int): String {
        val seq = ArrayList(items)
        var releaseId = if (visitId >= 0) visitId else -1
        if (cell >= 0 && leftOrigin && visitId == -1 && !isRepeat(items, cell)) {
            val e = Element(-1, cell, cells[cell].letter, 1, false)
            seq.add(e)
            releaseId = e.id
        } else if (visitId == -2) {
            releaseId = seq.last().id
        }
        // Y: before A / U / O only (not after Q); at the end only right after the first consonant.
        var p = 1
        while (p < seq.size) {
            val e = seq[p]
            if (cells[e.cell].role != ArteRole.Y || e.letter != 'y') {
                p++
                continue
            }
            val next = seq.getOrNull(p + 1)
            val prev = seq[p - 1]
            val keep = prev.letter !in ArteLayout.CONSONANTS_WITHOUT_Y && if (next == null) {
                p == 1 && e.id == releaseId && prev.letter !in VOWELS && start.role != ArteRole.Y
            } else {
                cells[next.cell].role == ArteRole.VOWEL && next.letter in Y_VOWELS
            }
            if (keep) p++ else seq.removeAt(p)
        }
        // Closing: no consonant other than N at the end (the first letter stays); by
        // the letter, so a spilled flick consonant (b, c on A, l on Y …) goes as well.
        while (seq.size > 1) {
            val letter = seq.last().letter
            val last = cells[seq.last().cell]
            if (letter !in VOWELS && letter != 'n' && letter != 'y' && letter != '-') {
                seq.removeAt(seq.size - 1)
            } else if (last.isN && seq[seq.size - 2].letter !in VOWELS && seq[seq.size - 2].letter != 'n') {
                // N right after another consonant is no ん ("kn").
                seq.removeAt(seq.size - 1)
            } else {
                break
            }
        }
        val out = StringBuilder()
        for ((i, e) in seq.withIndex()) {
            // Y → I is a plain い (owner's check of 2026-12-18, as in the syllable mode).
            if (i == 0 && e.letter == 'y' && seq.size > 1 && seq[1].letter == 'i') continue
            repeat(e.count) { out.append(e.letter) }
        }
        if (seq.size > 1 && cells[seq.last().cell].isN) {
            // ん at the end: an even run of n.
            val run = out.length - out.trimEnd('n').length
            if (run % 2 == 1) out.append('n')
        }
        return out.toString()
    }

    /**
     * W2: follows the finger out of the 12 keys and back. Out: the cell it left them
     * from (nearest to the last point inside) and the side it is out on (at the deepest
     * point). Back in after going [spillDistance] or more out: the flick letter of that
     * cell on that side, if any ([spills]).
     */
    private fun trackSpill(x: Float, y: Float, time: Long) {
        val out = outside(x, y)
        if (out <= 0f) {
            if (away && !awayLooped && awayDepth >= spillDistance && spillAllowed()) {
                spillLetter(awayCell, awaySide)?.let { spill(awayCell, awaySide, it, time) }
            } else if (away && !awayLooped && headFlickBack(x, y)) {
                backFromTheHeadFlick(time)
            }
            away = false
            awayLooped = false
            awayCell = -1
            awaySide = -1
            awayDepth = 0f
            insideX = x
            insideY = y
            return
        }
        if (!away) {
            away = true
            awayCell = nearestCell(insideX, insideY)
            awayDepth = 0f
        }
        if (out > awayDepth || awaySide < 0) {
            awayDepth = maxOf(awayDepth, out)
            awaySide = sideOf(x, y)
        }
    }

    /**
     * The first letter's own flick out of a vowel key and back onto that key (design
     * §23): A → up = X out of the 12 keys, back to A = "xa" (ぁ); A → left = c → A = "ca",
     * I → Q → I = "qi", U → v → U = "vu". The latched flick (c X Q v, all facing the
     * outside) is the letter already, so this is no spill ([spillAllowed] is false); only
     * the visit ends, as after a spilled c X Q v (かぁ): back in the key's core, the vowel
     * is a new letter. The finger must have left the key itself (past its exit margin,
     * on the latched side) and come back to it: a flick that stays in the key's hold is
     * the plain flick consonant as before ("x"), and so is a vowel key's flick on to
     * another cell (A → X → I = "xi"). Not for Y's L (Y is no vowel: L → Y is one visit,
     * as S → Y → L → Y; "ly" has no kana) nor the consonant keys (K → F → K = "f").
     */
    private fun headFlickBack(x: Float, y: Float): Boolean =
        vowelOrigin && !plain && list.size == 1 && latchedFlick >= 0 &&
            awayCell == origin && awaySide == latchedFlick && spillLetter(origin, latchedFlick) != null &&
            awayDepth > exitMargin(start) && current == origin && visit == list[0].id && inHold(origin, x, y)

    /** [headFlickBack]: the visit of the key ends; [updateCurrent] makes the next one on reaching its core. */
    private fun backFromTheHeadFlick(time: Long) {
        record(time)
        current = -1
        visit = -1
        visitDwell = 0
        resetRest(time)
        restX = x
        restY = y
        observer?.onEvent(time, StrokeEventKind.SPILL, origin, list[0].letter, list[0].count)
    }

    /** As [cancelAt]: only after the stroke went to another cell or registered a letter (not the first letter's own flick). */
    private fun spillAllowed(): Boolean = !plain && leftOrigin && (visitedOther || list.size > 1)

    private fun spillLetter(cell: Int, side: Int): Char? =
        if (cell < 0 || side < 0) null else spills[cell][side]

    /** The flick letter [letter] of [cell] on [side], put in on the way back into the 12 keys. */
    private fun spill(cell: Int, side: Int, letter: Char, time: Long) {
        val last = list.last()
        val e: Element
        if (last.cell == cell && last.spill == side) {
            // The same flick again (or put in by resting out there, §19.7): as a corner
            // in the cell just registered, no second one; the visit of the cell goes on
            // with its count (a rest there adds more).
            e = last
        } else {
            record(time)
            if (wayOut(last, cell, letter)) {
                // The corner that led out (U → H, then right) registered H: it was the way to B.
                e = last.with(letter = letter, spill = side)
                list[list.size - 1] = e
                if (yId == e.id) yId = -1
            } else {
                e = Element(nextId++, cell, letter, 1, false, side)
                list.add(e)
            }
            itemsVersion++
            registrations++
            observer?.onEvent(time, StrokeEventKind.SPILL, cell, letter, e.count)
        }
        if (current == cell) {
            if (isRepeat(list, cell)) {
                // Still the same visit: no letter of its own, a rest doubles the flick letter.
                visit = e.id
                visitDwell = e.count
            } else {
                // c X Q v on a vowel key: the vowel is a new visit (かぁ).
                current = -1
                visit = -1
                visitDwell = 0
            }
            resetRest(time)
            restX = x
            restY = y
        }
    }

    /**
     * Whether [last], the cell's own letter, was only the way out to the flick letter
     * [letter] of [cell] (then replaced by it): a consonant or Y registered by the
     * corner that led out (h → b; rested hh → bb). On a vowel key the vowel stays
     * (か → かぁ = "kaxa"; こー = "ko-"), except an O just after another vowel, a corner
     * on the way to ー (ひー = H → I → O → right: on narrow keys I → O → right bends about
     * 45°, so O is often registered), and アルテ改's M / F out of a vowel the finger did
     * not rest on.
     */
    private fun wayOut(last: Element, cell: Int, letter: Char): Boolean {
        if (last.cell != cell || last.spill >= 0 || last.letter != cells[cell].letter) return false
        if (cells[cell].role != ArteRole.VOWEL) return true
        // アルテ改: I's M and A's F are consonants of the word, not a small kana after the
        // vowel: they replace the vowel that led out (はま = H → A → I, out left, → A), as on
        // a consonant key. Rule R (design new-layout §9.2): a vowel the finger rested on
        // is a letter of its own and stays (きも = K → I, rest, out left, → O; かふぇ =
        // K → A, rest, out left, → E), instead of a lift between き and も.
        if (kai && letter in ArteLayout.KAI_VOWEL_KEY_CONSONANTS) return !last.rested
        val before = list.getOrNull(list.size - 2) ?: return false
        return letter == '-' && last.count == 1 && !last.rested && (before.letter in VOWELS || before.letter == '-')
    }

    // ------------------------------------------------------------------ W3: loops

    /** Starts the loop tracking afresh at ([x], [y]): touch down, a closed loop. */
    private fun restartLoop(time: Long, x: Float, y: Float) {
        loopNodes.clear()
        loopNodes.add(LoopNode(time, x, y, 0f, -1, 0f))
        loopHasHeading = false
        loopTurn = 0f
        clearLoopCandidate()
    }

    private fun clearLoopCandidate() {
        loopCell = -1
        loopProgress = -1f
        loopFrom = -1L
    }

    /** What the guide shows of the loop under way, for [move]'s change check (2 % steps). */
    private fun loopShown(): Int = if (loopCell < 0) -1 else loopCell * 100 + (loopProgress * 50f).toInt()

    /**
     * W3: resamples the path every [Loop.STEP_DP] and sums its heading changes. A
     * reversal (more than [Loop.MAX_STEP_DEG] in one step: the hairpin of a corner such
     * as K → A → K) is no part of a loop, the sum starts over there.
     */
    private fun trackLoop(x: Float, y: Float, time: Long) {
        if (plain) {
            clearLoopCandidate()
            return
        }
        if (loopNodes.isEmpty()) {
            restartLoop(time, x, y)
            return
        }
        val last = loopNodes.last()
        val step = hypot(x - last.x, y - last.y)
        if (step < Loop.STEP_DP * thresholds.density) return
        val heading = TurnEngine.angleOf(x - last.x, y - last.y)
        if (loopHasHeading) {
            var d = heading - loopHeading
            if (d > 180f) d -= 360f else if (d <= -180f) d += 360f
            if (abs(d) > Loop.MAX_STEP_DEG) {
                loopNodes.clear()
                loopNodes.add(LoopNode(last.time, last.x, last.y, 0f, -1, 0f))
                loopTurn = 0f
            } else {
                loopTurn += d
            }
        }
        loopHeading = heading
        loopHasHeading = true
        loopNodes.add(LoopNode(time, x, y, loopTurn, loopCellAt((x + last.x) / 2f, (y + last.y) / 2f), step))
        while (loopNodes.size > LOOP_MAX_NODES) loopNodes.removeAt(0)
        evaluateLoop(time)
    }

    /**
     * The cell a stretch of a loop at ([px], [py]) runs in: the cell holding it (grown by
     * its exit margin); outside the 12 keys the cell next to it (no other cell is there:
     * a loop in K or R drawn partly over the edge of the keys is still in K or R).
     */
    private fun loopCellAt(px: Float, py: Float): Int = if (outside(px, py) > 0f) nearestCell(px, py) else pivotCell(px, py)

    /**
     * Looks back from the finger for the shortest stretch of the path that turns
     * [Loop.TURN_DEG] one way (clockwise or counterclockwise alike) within a box of
     * [loopMaxSize]: a loop when [Loop.INSIDE_FRACTION] of its length is in one cell
     * with an inward flick letter and the box is at least [Loop.MIN_SIZE_DP]. Short of
     * the turn, the stretch turning the most is the guide's candidate.
     */
    private fun evaluateLoop(time: Long) {
        clearLoopCandidate()
        val n = loopNodes.size - 1
        if (n < 2) return
        val end = loopNodes[n]
        var left = end.x
        var right = end.x
        var top = end.y
        var bottom = end.y
        val lengths = FloatArray(cells.size)
        var total = 0f
        var bestTurn = 0f
        var bestFrom = -1
        var bestCell = -1
        var bestSize = 0f
        for (j in n - 1 downTo 0) {
            val p = loopNodes[j]
            left = minOf(left, p.x)
            right = maxOf(right, p.x)
            top = minOf(top, p.y)
            bottom = maxOf(bottom, p.y)
            val size = maxOf(right - left, bottom - top)
            if (size > loopMaxSize) break
            val segment = loopNodes[j + 1]
            total += segment.length
            if (segment.cell >= 0) lengths[segment.cell] += segment.length
            val turn = end.turn - segment.turn
            if (abs(turn) > abs(bestTurn)) {
                bestTurn = turn
                bestFrom = j
                bestSize = size
                var c = 0
                for (i in cells.indices) if (lengths[i] > lengths[c]) c = i
                bestCell = if (lengths[c] >= Loop.INSIDE_FRACTION * total && loopSides[c] >= 0) c else -1
            }
            if (closesLoop(bestTurn)) break
        }
        if (bestCell < 0 || bestSize < Loop.MIN_SIZE_DP * thresholds.density) return
        // Before the finger has left the key it started on, only a loop on that key.
        if (!leftOrigin && bestCell != origin) return
        val progress = abs(bestTurn) / loopTurnNeeded()
        if (closesLoop(bestTurn)) {
            closeLoop(bestCell, loopNodes[bestFrom].time, time)
        } else if (progress >= Loop.SHOW_FRACTION) {
            loopCell = bestCell
            loopProgress = progress
            loopClockwise = bestTurn < 0f
            loopFrom = loopNodes[bestFrom].time
        }
    }

    /**
     * The letters as a loop in [cell] that began at [from] leaves them, and the loop's
     * element ([id] when it is a new one). What was registered since [from] in the cells
     * the loop ran over is dropped (its corners, a Y entered on the way, a spill out
     * and back: the loop holds the corner registration back, after the fact), and the
     * letters from before keep their state of then. Then the inward flick letter:
     *  - after a loop's letter of the cell: one more of it ([Loop.REPEATS]: gg = っg);
     *  - the first letter alone, on its key: in its place (K, loop = G; as the latch);
     *  - after the cell's own letter registered before the loop began (a corner or a
     *    rest there): in its place, with its count (k → g, rested kk → gg), as W2's
     *    spill; but not on N, where n + m is ん + M (さんま = S → A → N, rest, loop);
     *  - else a new letter (A → K, loop → O = "ago").
     */
    private fun loopResult(cell: Int, from: Long, id: Int): Pair<List<Element>, Element> {
        val base = changes.firstOrNull { it.time > from }?.previousItems ?: list
        val touched = BooleanArray(cells.size)
        for (node in loopNodes) {
            if (node.time < from) continue
            for (i in cells.indices) if (inHold(i, node.x, node.y)) touched[i] = true
        }
        val ids = base.mapTo(HashSet()) { it.id }
        val out = ArrayList(base)
        for (e in list) if (e.id !in ids && !touched[e.cell]) out.add(e)
        val side = loopSides[cell]
        val letter = cells[cell].flicks[side] ?: cells[cell].letter
        val last = out.last()
        val e = when {
            last.cell == cell && last.loop >= 0 -> if (Loop.REPEATS) last.with(count = last.count + 1) else last
            out.size == 1 && cell == origin -> last.with(letter = letter, loop = side)
            last.cell == cell && last.spill < 0 && last.loop < 0 && last.letter == cells[cell].letter &&
                (!cells[cell].isN || (last.id in entryIds && !last.rested)) ->
                // アルテ改: an N registered only by entering it (D) was the way into the loop.
                last.with(letter = letter, loop = side)
            else -> Element(id, cell, letter, 1, false, loop = side)
        }
        if (e.id == last.id) out[out.size - 1] = e else out.add(e)
        return out to e
    }

    /**
     * A loop closed in [cell] (W3): the word takes [loopResult]. The finger still in
     * the cell is on the loop's visit (a rest there counts the letter on: g, 250 ms: gg),
     * the corners in the loop's box are ignored from now on, and the excursion out of the
     * 12 keys the loop may have made spills nothing. One feedback.
     */
    private fun closeLoop(cell: Int, from: Long, time: Long) {
        val (items, e) = loopResult(cell, from, nextId)
        if (e.id == nextId) nextId++
        var left = x
        var right = x
        var top = y
        var bottom = y
        for (node in loopNodes) {
            if (node.time < from) continue
            left = minOf(left, node.x)
            right = maxOf(right, node.x)
            top = minOf(top, node.y)
            bottom = maxOf(bottom, node.y)
        }
        record(time)
        list.clear()
        list.addAll(items)
        itemsVersion++
        registrations++
        loopClosedAt = time
        observer?.onEvent(time, StrokeEventKind.LOOP, cell, e.letter, e.count)
        if (!leftOrigin || (cell == origin && items.size == 1)) {
            // The first letter looped on its key: as its latched flick (K → right = G).
            latchedFlick = loopSides[cell]
            leftOrigin = true
        }
        entryValid = false
        if (inHold(cell, x, y)) {
            current = cell
            visit = e.id
            visitDwell = e.count
        } else if (list.none { it.id == visit }) {
            visit = if (current >= 0 && isRepeat(list, current)) list.last().id else -1
            visitDwell = 0
        }
        resetRest(time)
        restX = x
        restY = y
        segmentX = x
        segmentY = y
        pivotX = x
        pivotY = y
        hasHeading = false
        // The element tracked for a straight pass may now be the loop's letter (アルテ改: an
        // N entered, then looped = M): no longer a straight-pass candidate.
        if (yId >= 0 && list.none { it.id == yId && it.loop < 0 }) yId = -1
        if (away) awayLooped = true
        loopBoxCell = cell
        loopBoxLeft = left
        loopBoxTop = top
        loopBoxRight = right
        loopBoxBottom = bottom
        restartLoop(time, x, y)
    }

    /**
     * The turn that closes the loop under way: [Loop.TURN_DEG], or [Loop.REPEAT_TURN_DEG]
     * right after a loop while the finger is still at it (a loop drawn one and a half
     * times round is one letter, twice round two).
     */
    private fun loopTurnNeeded(): Float = if (loopBoxCell >= 0) maxOf(Loop.TURN_DEG, Loop.REPEAT_TURN_DEG) else Loop.TURN_DEG

    /**
     * Whether a stretch turning [turn] closes the loop under way: [loopTurnNeeded], less
     * [Loop.TURN_SLACK_DEG] for the Float sum of its heading changes (a path that turns
     * exactly 360° may sum to 359.9999°).
     */
    private fun closesLoop(turn: Float): Boolean = abs(turn) + Loop.TURN_SLACK_DEG >= loopTurnNeeded()

    /** How far ([px], [py]) is outside the box of the last loop (0 inside). */
    private fun loopBoxDistance(px: Float, py: Float): Float =
        maxOf(loopBoxLeft - px, px - loopBoxRight, loopBoxTop - py, py - loopBoxBottom, 0f)

    /** The cell nearest to ([px], [py]) (the deepest inset). */
    private fun nearestCell(px: Float, py: Float): Int = cells.indices.maxByOrNull { cells[it].area.inset(px, py) } ?: -1

    /** The side of the 12 keys ([Key.LEFT]..[Key.DOWN]) ([px], [py]) is farthest out on. */
    private fun sideOf(px: Float, py: Float): Int {
        val distances = floatArrayOf(areaLeft - px, areaTop - py, px - areaRight, py - areaBottom)
        var best = Key.LEFT
        for (side in Key.LEFT..Key.DOWN) if (distances[side] > distances[best]) best = side
        return best
    }

    /** Released here with [items], nothing is sent: far enough outside the 12 keys after a real stroke. */
    private fun cancelAt(x: Float, y: Float, items: List<Element>): Boolean {
        if (!leftOrigin || plain) return false
        if (!visitedOther && items.size == 1) return false
        return outside(x, y) >= cancelDistance
    }

    /** How far ([x], [y]) is outside the 12-key area (≤ 0 inside). */
    private fun outside(x: Float, y: Float): Float = maxOf(areaLeft - x, x - areaRight, areaTop - y, y - areaBottom)

    /** [StrokeEngine]'s up switch (S → K), in place of the first letter alone. */
    private fun switchAt(x: Float, y: Float): Boolean {
        if (start.upSwitch == null || latchedFlick >= 0 || inTapZone) return false
        var onAbove = false
        if (above >= 0) {
            val a = cells[above].area
            if (inCore(above, x, y) || (x >= a.left && x <= a.right && y < a.top)) return true
            onAbove = a.inset(x, y) >= 0f
        }
        if (!onAbove && !inHold(origin, x, y)) return false
        val angle = TurnEngine.angleOf(x - downX, y - downY)
        val up = TurnEngine.angleDiff(angle, Dir8.N.angle)
        if (up > StrokeEngine.SWITCH_HALF_DEG) return false
        for (i in cells.indices) {
            if (!latchTarget(i)) continue
            val c = cells[i]
            if (TurnEngine.angleDiff(angle, TurnEngine.angleOf(c.centerX - downX, c.centerY - downY)) <= up) return false
        }
        return true
    }

    /** As [StrokeEngine]: the state 40 ms before the release when the changes since were a slip off a cell. */
    private fun undoSlip(releaseTime: Long): Change? {
        val limit = releaseTime - StrokeEngine.RELEASE_IGNORE_MS
        // A loop closed just before the release (K, loop, lift = "g") is meant (W3).
        if (loopClosedAt > limit) return null
        val first = changes.firstOrNull { it.time > limit } ?: return null
        if (first.previousCurrent < 0) return null
        val then = recent.lastOrNull { it.time <= limit } ?: recent.first()
        return if (hypot(x - then.x, y - then.y) < thresholds.flick) first else null
    }

    private fun enterInset(c: StrokeEngine.Cell): Float =
        (StrokeEngine.ENTER_INSET_FACTOR * min(c.width, c.height))
            .coerceIn(StrokeEngine.MIN_ENTER_INSET_DP * thresholds.density, StrokeEngine.MAX_ENTER_INSET_DP * thresholds.density)

    private fun exitMargin(c: StrokeEngine.Cell): Float =
        (StrokeEngine.EXIT_MARGIN_FACTOR * min(c.width, c.height))
            .coerceIn(StrokeEngine.MIN_EXIT_MARGIN_DP * thresholds.density, StrokeEngine.MAX_EXIT_MARGIN_DP * thresholds.density)

    private fun inCore(i: Int, x: Float, y: Float): Boolean = cells[i].area.inset(x, y) >= enterInset(cells[i])

    private fun inHold(i: Int, x: Float, y: Float): Boolean = cells[i].area.inset(x, y) >= -exitMargin(cells[i])

    companion object {
        private const val VOWELS = "aiueo"
        private const val Y_VOWELS = "auo"

        /**
         * A finger within [StrokeEngine.REST_RADIUS_DP] this long has stopped (not just
         * passing slowly): the 1st count is fixed then, so a cell on a straight line
         * (けんさ: E → N → S) stays a letter. Not a setting. It is the shortest 2nd
         * interval ([DwellTiming.MIN_SECOND_MS]), so it never delays the 2nd count; at
         * that shortest setting the 1st is fixed and the 2nd made at the same moment.
         */
        const val WORD_STOP_MS = 150L

        /** The rest time before a visit's count becomes [count] with the default timing ([DwellTiming.interval]). */
        fun dwellInterval(count: Int): Long = DwellTiming.DEFAULT.interval(count)

        /** The rest time from the stop until the count is [count] with the default timing (1: 150, 2: 250, 3: 750, 4: 1000 …). */
        fun dwellUntil(count: Int): Long = DwellTiming.DEFAULT.until(count)

        /** Released this many cell widths (about half a function key) outside the 12 keys: cancelled. */
        const val CANCEL_DISTANCE_FACTOR = 0.5f

        /**
         * Out of the 12 keys this many cell widths (into the function column / over the
         * candidate bar) and back: the flick letter of the cell on that side (W2). Less
         * than [CANCEL_DISTANCE_FACTOR], so the cancel is always past a spill; a shallower
         * excursion (a corner overshooting the edge) puts nothing in. The default of the
         * setting 「はみ出しの深さ」 (design §17.3 B, owner's request of 2026-12-27).
         */
        const val SPILL_DISTANCE_FACTOR = 0.3f

        /** The shallowest spill depth the setting allows (about 7 dp on the full-width keys, 4 dp docked). */
        const val MIN_SPILL_DISTANCE_FACTOR = 0.1f

        /**
         * The deepest spill depth the setting allows: short of [CANCEL_DISTANCE_FACTOR],
         * so a lift between the two stays an overshoot and the cancel is always past a spill.
         */
        const val MAX_SPILL_DISTANCE_FACTOR = 0.45f

        /** A spill depth kept within its range; not a number is the default. */
        fun clampSpillDepth(depth: Float): Float =
            if (depth.isNaN()) SPILL_DISTANCE_FACTOR else depth.coerceIn(MIN_SPILL_DISTANCE_FACTOR, MAX_SPILL_DISTANCE_FACTOR)

        private val COS_CORNER = cos(Math.toRadians(StrokeEngine.CORNER_DEG.toDouble())).toFloat()

        private const val HISTORY_MS = 200L

        /** The loop tracking keeps this many resampled points (240 dp of path: more than any loop). */
        private const val LOOP_MAX_NODES = 80

        /** The angle (degrees) whose cosine is [cos] (clamped): the bend of a corner, for the debug log. */
        internal fun bendDeg(cos: Float): Float = Math.toDegrees(acos(cos.coerceIn(-1f, 1f).toDouble())).toFloat()
    }

    /**
     * The rest schedule of one visit (design §17.2.3, §18.7, §24), counted from the stop
     * with the 1st letter already there (the owner's picture of 2026-12-19: こんにちは
     * = K-O-N, 250 ms, N, 500 ms, N-I …). The 2nd letter comes after [secondMs] (quick:
     * がっこう, きゅう), the 3rd [thirdMs] later (it waits: three of the same letter are
     * rare, time to lift or move on), and from the 4th on every [secondMs] again (quick,
     * meant; it follows the 2nd so a slower setting slows the whole run, owner's
     * request of 2026-12-22). Both are settings (「止まり連打の待ち時間」), kept within
     * their ranges here, so an out-of-range stored value can never break the schedule.
     * The same schedule counts the rest on a cell and the rest out of the 12 keys (W2).
     */
    class DwellTiming(secondMs: Long = DEFAULT_SECOND_MS, thirdMs: Long = DEFAULT_THIRD_MS) {
        val secondMs: Long = secondMs.coerceIn(MIN_SECOND_MS, MAX_SECOND_MS)
        val thirdMs: Long = thirdMs.coerceIn(MIN_THIRD_MS, MAX_THIRD_MS)

        /** The rest time before a visit's count becomes [count] (1, 2, …); 0 for the 1st (there on arrival). */
        fun interval(count: Int): Long = when {
            count <= 1 -> 0L
            count == 3 -> thirdMs
            else -> secondMs
        }

        /**
         * The rest time from the stop until the count is [count]: the intervals summed,
         * but never before the stop is sure ([WORD_STOP_MS], the 1st count's time).
         */
        fun until(count: Int): Long = maxOf((1..count).sumOf { interval(it) }, WordStrokeEngine.WORD_STOP_MS)

        override fun equals(other: Any?): Boolean =
            other is DwellTiming && other.secondMs == secondMs && other.thirdMs == thirdMs

        override fun hashCode(): Int = (secondMs * 31 + thirdMs).toInt()

        override fun toString(): String = "DwellTiming($secondMs, $thirdMs)"

        companion object {
            const val DEFAULT_SECOND_MS = 250L
            const val DEFAULT_THIRD_MS = 500L

            /** No shorter than the stop: the 2nd count can never come before the 1st is fixed. */
            const val MIN_SECOND_MS = WordStrokeEngine.WORD_STOP_MS
            const val MAX_SECOND_MS = 600L
            const val MIN_THIRD_MS = 250L
            const val MAX_THIRD_MS = 1000L

            /** The settings' sliders move in steps of this. */
            const val STEP_MS = 50L

            val DEFAULT = DwellTiming()
        }
    }

    /**
     * W3 (design §20): the loop in a cell, a prototype for the owner to try on the
     * device. Every knob of it is here. A loop is a stretch of the path that turns
     * [TURN_DEG] or more one way (clockwise or counterclockwise alike), fits in a box of
     * [MAX_SIZE_FACTOR] × the cells' shorter side and is at least [MIN_SIZE_DP] across,
     * with [INSIDE_FRACTION] or more of its length in one cell that has an inward flick
     * letter (K → G, S → z, N → M, R → J).
     */
    object Loop {
        /** The turn that closes a loop, in degrees (360 = a full circle). The main knob. */
        const val TURN_DEG = 300f

        /**
         * The largest loop: this × the average of the cells' shorter sides (full width
         * 51 dp → 46 dp, side dock 39 × 51 dp → 35 dp). Corners from cell to cell are a
         * key apart (42 dp and more), so two hairpins (K → A → K → A) never fit.
         */
        const val MAX_SIZE_FACTOR = 0.9f

        /** The smallest loop (dp across): a finger rolling while it rests is none. */
        const val MIN_SIZE_DP = 8f

        /** This much of the loop's length in its cell (a triangle of corners over 3 cells is no loop). */
        const val INSIDE_FRACTION = 0.7f

        /** The path is resampled every this many dp for the heading. */
        const val STEP_DP = 3f

        /** A heading change over this in one step is a reversal, no part of a loop (the turn is summed afresh). */
        const val MAX_STEP_DEG = 135f

        /** The guide shows the loop under way from this fraction of [TURN_DEG] (150°: past a right-angle corner). */
        const val SHOW_FRACTION = 0.5f

        /** A second loop in the same cell makes the letter twice (gg = っg); false: one loop is all. */
        const val REPEATS = true

        /**
         * The turn of each further loop drawn on from one just closed (still at its box):
         * a full circle, so the first loop's [TURN_DEG] (which the turn into the cell
         * helps) drawn on to one and a half times round stays one letter.
         */
        const val REPEAT_TURN_DEG = 360f

        /**
         * The slack on [TURN_DEG] and [REPEAT_TURN_DEG] for the Float rounding of the
         * summed turn (degrees): each heading change is rounded, so a path that turns
         * exactly the threshold sums to a hair over or under it, and which side would
         * decide the loop. Far below what a finger can draw.
         */
        const val TURN_SLACK_DEG = 0.01f
    }
}
