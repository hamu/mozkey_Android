package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.keyboard.RomajiComposer
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * One animated example of the アルテ word stroke help (ArteWordHelpActivity, design
 * §21): the finger's path over the 12 keys as a script of [steps] from the key
 * [start], and what the word stroke engine makes of it ([romaji], shown as [word]).
 *
 * Pure Kotlin: [track] lays the script out on any key geometry (the help's small
 * drawing, or the real keyboard in ArteWordDemoTest, which feeds the same path to
 * WordStrokeEngine and checks that it really gives [romaji]). The timing is the same on
 * every geometry (milliseconds per key width), so the test checks what the help shows.
 */
class ArteWordDemo(
    /** What the engine sends for this path ("" for the cancel). */
    val romaji: String,
    /** The word shown at the end ("" for the cancel). */
    val word: String,
    val start: Char,
    val steps: List<Step>,
) {
    enum class Side { LEFT, UP, RIGHT, DOWN }

    /**
     * One move of the finger. [romaji] (when not null) is the romaji typed so far once
     * the step is done; the help shows it as kana under the keys.
     */
    sealed class Step {
        abstract val romaji: String?

        /** Straight to the middle of [key]; [entered]: its letter goes in there (a corner, or the last key). */
        class To(val key: Char, override val romaji: String? = null, val entered: Boolean = true) : Step()

        /**
         * The finger stays still [ms]. Each mark is (ms after it stopped, romaji so far):
         * the rest schedule (2 at 250 ms, 3 at 750 ms).
         */
        class Rest(val ms: Long, val marks: List<Pair<Long, String>> = emptyList()) : Step() {
            override val romaji: String? get() = marks.lastOrNull()?.second
        }

        /**
         * Out of the 12 keys from the middle of [key] toward [side], [depth] key widths
         * past their edge (a spill, or the cancel), with [bubble] by the finger out there.
         */
        class Out(
            val key: Char, val side: Side, val depth: Float = SPILL_DEPTH,
            val bubble: String, override val romaji: String? = null, val cancel: Boolean = false,
        ) : Step()

        /**
         * A small loop round the middle of [key] ([LOOP_RADIUS] × the key's shorter side),
         * run onto on its tangent, [turns] times round; [bubble] once it closes.
         */
        class Loop(
            val key: Char, val bubble: String, override val romaji: String,
            val turns: Float = 1f, val clockwise: Boolean = true,
        ) : Step()
    }

    /** Where the keys are: the middle of each of the 12, the edges of the block, a key's size. */
    interface Geometry {
        fun centerX(key: Char): Float
        fun centerY(key: Char): Float
        val left: Float
        val top: Float
        val right: Float
        val bottom: Float
        val keyWidth: Float
        val keyHeight: Float
    }

    /** A corner of the path: the finger is at ([x], [y]) at [t] ms, in a straight line between nodes. */
    class Node(val x: Float, val y: Float, val t: Long)

    /** A change shown from [t] on: the romaji so far (null: unchanged), a key whose letter went in. */
    class Mark(val t: Long, val romaji: String?, val entered: Char?)

    /** A still finger from [from] to [to], counting by [marks] (absolute times). */
    class RestSpan(val from: Long, val to: Long, val marks: List<Long>)

    /** A bubble by the finger from [from] to [to] (out of the keys, after a loop, the cancel). */
    class BubbleSpan(val from: Long, val to: Long, val text: String, val cancel: Boolean)

    /**
     * The script laid out on a geometry: the finger goes down at 0, moves from
     * [START_HOLD_MS], lifts at [liftTime]; the result stays until [duration], then the
     * animation starts over.
     */
    class Track(
        val nodes: List<Node>,
        val marks: List<Mark>,
        val rests: List<RestSpan>,
        val bubbles: List<BubbleSpan>,
        val liftTime: Long,
    ) {
        val duration: Long get() = liftTime + RESULT_HOLD_MS

        /** Index of the last node at or before [t] (0 before the first). */
        fun nodeBefore(t: Long): Int {
            var lo = 0
            var hi = nodes.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (nodes[mid].t <= t) lo = mid else hi = mid - 1
            }
            return lo
        }

        /** The finger's position at [t] (held at the ends). */
        fun x(t: Long): Float = at(t) { it.x }
        fun y(t: Long): Float = at(t) { it.y }

        private inline fun at(t: Long, coord: (Node) -> Float): Float {
            val i = nodeBefore(t)
            val a = nodes[i]
            if (i == nodes.size - 1 || t <= a.t) return coord(a)
            val b = nodes[i + 1]
            val f = (t - a.t).toFloat() / (b.t - a.t).toFloat()
            return coord(a) + (coord(b) - coord(a)) * f
        }

        /** The romaji typed so far at [t] (the start key's letter at first). */
        fun romajiAt(t: Long): String = marks.lastOrNull { it.t <= t && it.romaji != null }?.romaji ?: ""

        /** The keys whose letters went in by [t]. */
        fun enteredAt(t: Long): Set<Char> = marks.filter { it.t <= t && it.entered != null }.mapTo(HashSet()) { it.entered!! }

        fun restAt(t: Long): RestSpan? = rests.firstOrNull { t >= it.from && t < it.to }

        /**
         * How far a rest at [t] is toward its next count (0..1), and how many counts it
         * has made so far (from 1: the letter is there on arrival); null when not resting
         * or past the last count.
         */
        fun restProgress(t: Long): Pair<Float, Int>? {
            val rest = restAt(t) ?: return null
            var from = rest.from
            var count = 1
            for (m in rest.marks) {
                if (t < m) return ((t - from).toFloat() / (m - from).toFloat()).coerceIn(0f, 1f) to count
                from = m
                count++
            }
            return null
        }

        fun bubbleAt(t: Long): BubbleSpan? = bubbles.lastOrNull { t >= it.from && t < it.to }

        fun fingerDown(t: Long): Boolean = t < liftTime
    }

    /** Lays the script out on [g]. */
    fun track(g: Geometry): Track {
        val nodes = ArrayList<Node>()
        val marks = ArrayList<Mark>()
        val rests = ArrayList<RestSpan>()
        val bubbles = ArrayList<BubbleSpan>()
        var x = g.centerX(start)
        var y = g.centerY(start)
        var t = 0L
        nodes.add(Node(x, y, t))
        marks.add(Mark(0, start.lowercaseChar().toString(), start))
        t = START_HOLD_MS
        nodes.add(Node(x, y, t))

        fun moveTo(tx: Float, ty: Float) {
            val keys = hypot((tx - x) / g.keyWidth, (ty - y) / g.keyHeight)
            t += max(MIN_MOVE_MS, (keys * MS_PER_KEY).roundToLong())
            x = tx
            y = ty
            nodes.add(Node(x, y, t))
        }

        // The bubble of an Out step stays until the finger heads back (or the lift).
        var openBubble = -1
        fun closeBubble(at: Long) {
            if (openBubble < 0) return
            val b = bubbles[openBubble]
            bubbles[openBubble] = BubbleSpan(b.from, at, b.text, b.cancel)
            openBubble = -1
        }

        for (step in steps) {
            if (step !is Step.Rest) closeBubble(t + OUT_BUBBLE_TAIL_MS)
            when (step) {
                is Step.To -> {
                    moveTo(g.centerX(step.key), g.centerY(step.key))
                    marks.add(Mark(t, step.romaji, step.key.takeIf { step.entered }))
                }
                is Step.Rest -> {
                    rests.add(RestSpan(t, t + step.ms, step.marks.map { t + it.first }))
                    for ((at, romaji) in step.marks) marks.add(Mark(t + at, romaji, null))
                    t += step.ms
                    nodes.add(Node(x, y, t))
                }
                is Step.Out -> {
                    val d = step.depth * g.keyWidth
                    when (step.side) {
                        Side.LEFT -> moveTo(g.left - d, g.centerY(step.key))
                        Side.RIGHT -> moveTo(g.right + d, g.centerY(step.key))
                        Side.UP -> moveTo(g.centerX(step.key), g.top - d)
                        Side.DOWN -> moveTo(g.centerX(step.key), g.bottom + d)
                    }
                    marks.add(Mark(t, step.romaji, null))
                    bubbles.add(BubbleSpan(t - OUT_BUBBLE_LEAD_MS, Long.MAX_VALUE, step.bubble, step.cancel))
                    openBubble = bubbles.size - 1
                }
                is Step.Loop -> {
                    // As WordStrokeEngineTest.Word.loopIn: onto the circle on its tangent, then round.
                    val cx = g.centerX(step.key).toDouble()
                    val cy = g.centerY(step.key).toDouble()
                    val r = LOOP_RADIUS * minOf(g.keyWidth, g.keyHeight).toDouble()
                    val sign = if (step.clockwise) -1.0 else 1.0
                    val dx = x - cx
                    val dy = -(y - cy)
                    val d = hypot(dx, dy)
                    val a0 = when {
                        d > r * 1.05 -> atan2(dy, dx) + sign * acos(r / d)
                        d > 1e-6 -> atan2(dy, dx)
                        else -> -PI / 2
                    }
                    moveTo((cx + r * cos(a0)).toFloat(), (cy - r * sin(a0)).toFloat())
                    val from = t
                    val n = ceil(LOOP_STEPS_PER_TURN * step.turns).toInt().coerceAtLeast(1)
                    val total = (LOOP_MS_PER_TURN * step.turns).roundToLong()
                    for (i in 1..n) {
                        val a = a0 + sign * 2 * PI * step.turns * i / n
                        x = (cx + r * cos(a)).toFloat()
                        y = (cy - r * sin(a)).toFloat()
                        nodes.add(Node(x, y, from + total * i / n))
                    }
                    t = from + total
                    marks.add(Mark(t, step.romaji, step.key))
                    bubbles.add(BubbleSpan(t, t + LOOP_BUBBLE_MS, step.bubble, false))
                }
            }
        }
        // A short still moment before the lift (no slip for the engine to undo on release).
        t += LIFT_PAUSE_MS
        nodes.add(Node(x, y, t))
        val lift = t
        // Lifted out there: the cancel's bubble stays with the result.
        if (openBubble >= 0) closeBubble(if (bubbles[openBubble].cancel) lift + RESULT_HOLD_MS else lift)
        return Track(nodes, marks, rests, bubbles, lift)
    }

    companion object {
        /** Before the finger starts moving (down on the start key). */
        const val START_HOLD_MS = 450L
        /** A straight move of one key width. */
        const val MS_PER_KEY = 320L
        const val MIN_MOVE_MS = 120L
        /** Still on the last key before the lift. */
        const val LIFT_PAUSE_MS = 120L
        /** The result stays this long after the lift before starting over. */
        const val RESULT_HOLD_MS = 1800L
        /** A spill: out this many key widths past the edge of the 12 keys (the engine wants 0.3 or more). */
        const val SPILL_DEPTH = 0.4f
        /** The cancel: this far out (the engine cancels from 0.5). */
        const val CANCEL_DEPTH = 0.7f
        const val LOOP_RADIUS = 0.3f
        const val LOOP_STEPS_PER_TURN = 36
        const val LOOP_MS_PER_TURN = 720L
        const val LOOP_BUBBLE_MS = 700L
        const val OUT_BUBBLE_LEAD_MS = 60L
        const val OUT_BUBBLE_TAIL_MS = 120L

        /** A rest long enough for 2 of a letter (2 at 250 ms, 3 at 750 ms), and for 3. */
        const val REST_TWO_MS = 420L
        const val REST_THREE_MS = 860L

        /** Straight on to [key] (see [Step.To]). */
        private fun go(key: Char, romaji: String, entered: Boolean = true) = Step.To(key, romaji, entered)

        /** 1. Corners: きょうと. N and E are crossed straight on the way and do not go in. */
        val KYOUTO = ArteWordDemo(
            "kyouto", "きょうと", 'K',
            listOf(go('Y', "ky"), go('O', "kyo"), go('U', "kyou"), go('T', "kyout"), go('O', "kyouto")),
        )

        /** 2. A rest: こんにちは, three N by a longer rest on N. */
        val KONNICHIWA = ArteWordDemo(
            "konnnitiha", "こんにちは", 'K',
            listOf(
                go('O', "ko"), go('N', "kon"),
                Step.Rest(REST_THREE_MS, listOf(250L to "konn", 750L to "konnn")),
                go('I', "konnni"), go('T', "konnnit"), go('I', "konnniti"), go('H', "konnnitih"), go('A', "konnnitiha"),
            ),
        )

        /** 2. A rest: きって, two T by a short rest on T. */
        val KITTE = ArteWordDemo(
            "kitte", "きって", 'K',
            listOf(
                go('I', "ki"), go('T', "kit"),
                Step.Rest(REST_TWO_MS, listOf(250L to "kitt")),
                go('E', "kitte"),
            ),
        )

        /** 3. A spill: たべる, H → out right and back = B. */
        val TABERU = ArteWordDemo(
            "taberu", "たべる", 'T',
            listOf(
                go('A', "ta"), go('H', "tah"),
                Step.Out('H', Side.RIGHT, bubble = "B", romaji = "tab"),
                go('E', "tabe"), go('R', "taber"), go('U', "taberu"),
            ),
        )

        /** 3. A spill: こーひー, O → out right and back = ー, twice. */
        val KOHII = ArteWordDemo(
            "ko-hi-", "こーひー", 'K',
            listOf(
                go('O', "ko"),
                Step.Out('O', Side.RIGHT, bubble = "ー", romaji = "ko-"),
                go('H', "ko-h"), go('I', "ko-hi"), go('O', "ko-hi", entered = false),
                Step.Out('O', Side.RIGHT, bubble = "ー", romaji = "ko-hi-"),
                go('O', "ko-hi-", entered = false),
            ),
        )

        /** 3. A rest out there: らっぱ, H → up, wait there (PP), back to A. */
        val RAPPA = ArteWordDemo(
            "rappa", "らっぱ", 'R',
            listOf(
                go('A', "ra"), go('H', "rah"),
                Step.Out('H', Side.UP, bubble = "P", romaji = "rap"),
                Step.Rest(REST_TWO_MS, listOf(250L to "rapp")),
                go('A', "rappa"),
            ),
        )

        /** 4. A loop: がっこう, a loop on K first (G), then a rest on K for っ. */
        val GAKKOU = ArteWordDemo(
            "gakkou", "がっこう", 'K',
            listOf(
                Step.Loop('K', bubble = "G", romaji = "g"),
                go('A', "ga"), go('K', "gak"),
                Step.Rest(REST_TWO_MS, listOf(250L to "gakk")),
                go('O', "gakko"), go('U', "gakkou"),
            ),
        )

        /** 4. A loop: まんが, a loop on N first (M), and one on K (G) after N. */
        val MANGA = ArteWordDemo(
            "manga", "まんが", 'N',
            listOf(
                Step.Loop('N', bubble = "M", romaji = "m"),
                go('A', "ma"), go('N', "man"),
                Step.Loop('K', bubble = "G", romaji = "mang"),
                go('A', "manga"),
            ),
        )

        /** 5. The cancel: こう, then far out of the keys and lifted there: nothing goes in. */
        val CANCEL = ArteWordDemo(
            "", "", 'K',
            listOf(
                go('O', "ko"), go('U', "kou"),
                Step.Out('U', Side.LEFT, depth = CANCEL_DEPTH, bubble = "×", cancel = true),
            ),
        )

        /** The 12 keys by row (as ArteLayout.KEYS). */
        val KEYS: List<String> = listOf("AKH", "YST", "INR", "UEO")

        fun row(key: Char): Int = KEYS.indexOfFirst { key in it }.also { require(it >= 0) { key } }
        fun column(key: Char): Int = KEYS[row(key)].indexOf(key)

        /** The letter flicks (ArteLayout.KEYS): outside ones are spilled, inside ones looped. */
        val FLICKS: Map<Char, List<Pair<ArteWordDemo.Side, String>>> = mapOf(
            'A' to listOf(Side.LEFT to "c", Side.UP to "X"),
            'K' to listOf(Side.UP to "F", Side.RIGHT to "G"),
            'H' to listOf(Side.UP to "P", Side.RIGHT to "B"),
            'Y' to listOf(Side.LEFT to "L"),
            'S' to listOf(Side.RIGHT to "z"),
            'T' to listOf(Side.RIGHT to "D"),
            'I' to listOf(Side.LEFT to "Q"),
            'N' to listOf(Side.RIGHT to "M"),
            'R' to listOf(Side.UP to "J", Side.RIGHT to "W"),
            'U' to listOf(Side.LEFT to "v"),
            'O' to listOf(Side.RIGHT to "ー"),
        )

        /** The kana so far ("kyout" → きょうt); the pending letters as the keys show them. */
        fun kana(romaji: String): String = labels(RomajiComposer.compose(romaji))

        /** The letters typed, as on the keys: K Y O U T O, ー for "-". */
        fun letters(romaji: String): String = labels(romaji).toCharArray().joinToString(" ")

        private fun labels(text: String): String = buildString {
            for (c in text) append(
                when (c) {
                    '-' -> 'ー'
                    'c', 'z', 'v' -> c
                    in 'a'..'z' -> c.uppercaseChar()
                    else -> c
                }
            )
        }

        val ALL: List<ArteWordDemo> = listOf(KYOUTO, KONNICHIWA, KITTE, TABERU, KOHII, RAPPA, GAKKOU, MANGA, CANCEL)
    }
}
