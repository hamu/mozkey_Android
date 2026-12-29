package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * アルテ word strokes (design §17, W1, W2 and W3). Synthetic paths as in StrokeEngineTest: 1 px =
 * 1 dp, the default flick threshold (18 dp), the keys placed as KeyboardView.placeKeys
 * does (5 equal columns with the function keys left and right, 3 dp gaps), on the
 * full-width keyboard (keys about 70 × 54 dp) and the 60 % side dock (42 × 54 dp).
 */
class WordStrokeEngineTest {

    private class Grid(val w: Float, val h: Float, gap: Float = 3f) {
        val keys = ArrayList<Key>()
        val cells = ArrayList<StrokeEngine.Cell>()

        init {
            KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE).rows.forEachIndexed { r, row ->
                var left = 0f
                for (key in row) {
                    val keyWidth = key.weight * w
                    val area = TrimTracker.Area(left + gap / 2, r * h + gap / 2, left + keyWidth - gap / 2, (r + 1) * h - gap / 2)
                    ArteLayout.cell(key, area)?.let {
                        keys.add(key)
                        cells.add(it)
                    }
                    left += keyWidth
                }
            }
        }

        fun index(label: String): Int = keys.indexOfFirst { it.label == label }.also { require(it >= 0) { label } }
        fun cell(label: String): StrokeEngine.Cell = cells[index(label)]
        override fun toString() = "${w.toInt()}×${h.toInt()}"

        /** The edges of the 12 keys. */
        val left get() = cells.minOf { it.area.left }
        val top get() = cells.minOf { it.area.top }
        val right get() = cells.maxOf { it.area.right }
        val bottom get() = cells.maxOf { it.area.bottom }
    }

    /** A touch being drawn: straight lines in [step] px steps, 8 ms apart. */
    private class Word(
        val grid: Grid, key: String, flick: Float = 18f, dx: Float = 0f, dy: Float = 0f,
        timing: WordStrokeEngine.DwellTiming = WordStrokeEngine.DwellTiming.DEFAULT,
        spillDepth: Float? = null,
        /** 長押しで繰り返す（止まり連打）; null = the engine made without the setting (its default). */
        dwellRepeat: Boolean? = null,
    ) {
        val engine: WordStrokeEngine
        var x: Float
        var y: Float
        var time = 1000L

        init {
            val origin = grid.index(key)
            val thresholds = StrokeEngine.Thresholds(flick, 1f)
            engine = if (dwellRepeat != null) {
                WordStrokeEngine(
                    grid.cells, origin, thresholds, timing,
                    spillDepth ?: WordStrokeEngine.SPILL_DISTANCE_FACTOR, dwellRepeat,
                )
            } else if (spillDepth == null) {
                // As the engine is made without the setting (its default).
                WordStrokeEngine(grid.cells, origin, thresholds, timing)
            } else {
                WordStrokeEngine(grid.cells, origin, thresholds, timing, spillDepth)
            }
            x = grid.cells[origin].centerX + dx
            y = grid.cells[origin].centerY + dy
            engine.down(x, y, time)
        }

        fun to(tx: Float, ty: Float, step: Float = 2f): Word {
            val steps = ceil(hypot(tx - x, ty - y) / step).toInt().coerceAtLeast(1)
            val sx = x
            val sy = y
            for (i in 1..steps) {
                time += 8
                engine.move(sx + (tx - sx) * i / steps, sy + (ty - sy) * i / steps, time)
            }
            x = tx
            y = ty
            return this
        }

        fun by(dx: Float, dy: Float) = to(x + dx, y + dy)

        /**
         * Out of the 12 keys from the middle of [label] toward [side] (Key.LEFT..Key.DOWN),
         * [depth] × the key width past their edge (W2: spilling out). Come back with [path].
         */
        fun out(label: String, side: Int, depth: Float = 0.4f): Word {
            val c = grid.cell(label)
            val d = depth * grid.w
            return when (side) {
                Key.LEFT -> to(grid.left - d, c.centerY)
                Key.RIGHT -> to(grid.right + d, c.centerY)
                Key.UP -> to(c.centerX, grid.top - d)
                else -> to(c.centerX, grid.bottom + d)
            }
        }

        /** Through the middles of the cells [labels] (one letter each), in order. */
        fun path(labels: String): Word {
            for (c in labels) grid.cell(c.toString()).let { to(it.centerX, it.centerY) }
            return this
        }

        /** A flick of [length] px at [degrees] (counterclockwise from east, y up). */
        fun flick(degrees: Double, length: Float = 30f): Word {
            val a = Math.toRadians(degrees)
            return by((length * cos(a)).toFloat(), (-length * sin(a)).toFloat())
        }

        /** The finger rests [ms] (the view's timer ticks the engine). */
        fun rest(ms: Long): Word {
            time += ms
            engine.tick(time)
            return this
        }

        /** Rests until [t]. */
        fun restUntil(t: Long): Word = rest(t - time)

        /**
         * When the finger stopped, for a fresh rest (nothing counted yet on this visit):
         * the rest may have begun a step or two before the path's end (within 4 dp).
         */
        fun stop(): Long = engine.nextDeadline()!! - WordStrokeEngine.WORD_STOP_MS

        /**
         * A loop (W3): onto the circle of [radius] × the key's shorter side round the
         * middle of [label] (moved by [ox], [oy] of the key's size) where the finger runs
         * onto it tangentially (from inside the circle: straight out to it, below the
         * middle when at the middle), then [turns] times round it, 36 steps a turn, 8 ms
         * apart. Clockwise on the screen, or counterclockwise.
         */
        fun loopIn(
            label: String, turns: Float = 1f, clockwise: Boolean = true,
            radius: Float = 0.3f, ox: Float = 0f, oy: Float = 0f,
        ): Word {
            val c = grid.cell(label)
            val r = radius * minOf(c.width, c.height).toDouble()
            val cx = c.centerX + ox * c.width.toDouble()
            val cy = c.centerY + oy * c.height.toDouble()
            val sign = if (clockwise) -1.0 else 1.0
            val dx = x - cx
            val dy = -(y - cy)
            val d = hypot(dx, dy)
            val a0 = when {
                d > r * 1.05 -> atan2(dy, dx) + sign * acos(r / d)
                d > 1e-6 -> atan2(dy, dx)
                else -> -PI / 2
            }
            to((cx + r * cos(a0)).toFloat(), (cy - r * sin(a0)).toFloat())
            val n = ceil(36.0 * turns).toInt().coerceAtLeast(1)
            for (i in 1..n) {
                val a = a0 + sign * 2 * PI * turns * i / n
                time += 8
                x = (cx + r * cos(a)).toFloat()
                y = (cy - r * sin(a)).toFloat()
                engine.move(x, y, time)
            }
            return this
        }

        fun release(afterMs: Long = 100): WordStrokeEngine.Result = engine.release(time + afterMs)
        fun up(afterMs: Long = 100): String = release(afterMs).romaji
    }

    private val standard = Grid(70f, 54f)
    private val docked = Grid(42f, 54f)
    private val both = listOf(standard, docked)

    /** Just past one / two / three rest counts (150, 250, 750 ms and a little). */
    private val one = WordStrokeEngine.dwellUntil(1) + 20
    private val two = WordStrokeEngine.dwellUntil(2) + 20
    private val three = WordStrokeEngine.dwellUntil(3) + 20

    private fun word(g: Grid, key: String, path: String) = Word(g, key).path(path).up()

    // ------------------------------------------------------------ whole words

    @Test
    fun wordsWithCornersOnly() {
        for (g in both) {
            assertEquals("$g", "kyouto", word(g, "K", "YOUTO"))
            assertEquals("$g", "toukyou", word(g, "T", "OUKYOU"))
            // Back on the key it started on: no cancel (decision 6).
            assertEquals("$g", "koko", word(g, "K", "OKO"))
            assertEquals("$g", "kaku", word(g, "K", "AKU"))
            assertEquals("$g", "asahi", word(g, "A", "SAHI"))
            assertEquals("$g", "kana", word(g, "K", "ANA"))
            // The first letter latched by a flick (R → right = W), then on to A.
            assertEquals("$g", "watasi", Word(g, "R").flick(0.0, 25f).path("ATASI").up())
            assertEquals("$g", "wake", Word(g, "R").flick(0.0, 25f).path("AKE").up())
            assertEquals("$g", "きょうと", RomajiComposer.compose(word(g, "K", "YOUTO")))
        }
    }

    /**
     * Words drawn off the middles of the cells (each point moved by up to 20 % of the
     * cell, alternating sides) and with the corners cut (the path leaves each point up
     * to 8 dp before it and rejoins 8 dp after): the corners are still registered,
     * since the pivot only has to be in the cell (decision 12, design §17.2.1).
     */
    @Test
    fun wordsSurviveOffsetsAndCutCorners() {
        val words = listOf(
            "KYOUTO", "TOUKYOU", "KOKO", "KAKU", "ASAHI", "HAYAI", "SAKURA", "TAKARA", "NATU", "KOTO",
            "HITO", "KAERU", "SIRO", "YOKOHANA", "TOKORO", "KORE", "ARIKA", "HOSI", "REKISI",
        )
        var checked = 0
        for (g in both) {
            for (offset in listOf(0f, 0.1f, 0.15f, 0.2f)) {
                for (cut in listOf(0f, 4f, 8f)) {
                    for (spelled in words) {
                        val points = ArrayList<Pair<Float, Float>>()
                        spelled.forEachIndexed { j, c ->
                            val cell = g.cell(c.toString())
                            val sx = if (j == 0) 0f else offset * cell.width * (if (j % 2 == 1) 1 else -1)
                            val sy = if (j == 0) 0f else offset * cell.height * (if (((j - 1) / 2) % 2 == 0) 1 else -1)
                            points.add(cell.centerX + sx to cell.centerY + sy)
                        }
                        val w = Word(g, spelled.substring(0, 1))
                        for ((px, py) in chamfer(points, cut).drop(1)) w.to(px, py)
                        assertEquals("$g $spelled offset $offset cut $cut", spelled.lowercase(), w.up())
                        checked++
                    }
                }
            }
        }
        assertEquals(2 * 4 * 3 * 19, checked)
    }

    /** [points] with each inner corner replaced by two points [d] before and after it. */
    private fun chamfer(points: List<Pair<Float, Float>>, d: Float): List<Pair<Float, Float>> {
        if (d == 0f) return points
        val out = arrayListOf(points.first())
        for (i in 1 until points.size - 1) {
            val (ax, ay) = points[i - 1]
            val (bx, by) = points[i]
            val (cx, cy) = points[i + 1]
            val l1 = hypot(bx - ax, by - ay)
            val l2 = hypot(cx - bx, cy - by)
            val d1 = minOf(d, l1 / 2)
            val d2 = minOf(d, l2 / 2)
            out.add(bx - (bx - ax) / l1 * d1 to by - (by - ay) / l1 * d1)
            out.add(bx + (cx - bx) / l2 * d2 to by + (cy - by) / l2 * d2)
        }
        out.add(points.last())
        return out
    }

    /** O → R → A bends only 38° on the docked keys: R needs a rest there (design §17.2.2). */
    @Test
    fun aShallowCornerNeedsARest() {
        assertEquals("sora", Word(standard, "S").path("ORA").up())
        assertEquals("soa", Word(docked, "S").path("ORA").up())
        assertEquals("sora", Word(docked, "S").path("OR").rest(one).path("A").up())
    }

    @Test
    fun cellsCrossedInAStraightLineAreNotLetters() {
        for (g in both) {
            assertEquals("$g", "ko", word(g, "K", "O")) // through S, R
            assertEquals("$g", "uto", word(g, "U", "TO")) // U → T through N
            assertEquals("$g", "ki", word(g, "K", "I")) // through S / Y
        }
    }

    // ------------------------------------------------------------ resting

    @Test
    fun restingAddsLetters() {
        for (g in both) {
            // きゅう: rest on U until 2.
            assertEquals("$g", "kyuu", Word(g, "K").path("YU").rest(two).up())
            // One count on the release cell is no more than the release itself (max rule).
            assertEquals("$g", "kyu", Word(g, "K").path("YU").rest(one).up())
            // がっこう: G (K → right), A, K (rest: 2), O, U.
            assertEquals("$g", "gakkou", Word(g, "K").flick(0.0, 25f).path("AK").rest(two).path("OU").up())
            // きんえん: N twice (ん before a vowel), N at the end = nn.
            val kinen = Word(g, "K").path("IN").rest(two).path("EN").up()
            assertEquals("$g", "kinnenn", kinen)
            assertEquals("$g", "きんえん", RomajiComposer.compose(kinen))
            // こんにちは: N three times before な行 (design §17.1).
            val konnichiha = Word(g, "K").path("ON").rest(three).path("ITIHA").up()
            assertEquals("$g", "こんにちは", RomajiComposer.compose(konnichiha))
        }
    }

    /** けんさ: N on the straight line E → N → S is a letter only when the finger rests there. */
    @Test
    fun restingOnAStraightLine() {
        // K → E (straight down through S and N), back up: rest on N, S, then A.
        assertEquals("kensa", Word(standard, "K").path("EN").rest(one).path("SA").up())
        assertEquals("kesa", Word(standard, "K").path("EN").path("SA").up())
        // On the docked keys S → A bends only 38°: S needs a rest as well.
        assertEquals("kensa", Word(docked, "K").path("EN").rest(one).path("S").rest(one).path("A").up())
        assertEquals("kena", Word(docked, "K").path("EN").rest(one).path("SA").up())
    }

    /**
     * A straight-line N (§18.7): fixed WORD_STOP_MS (150 ms) after the stop, quietly
     * (it was the release cell already); the 2nd still at 250 ms and the 3rd at 750 ms,
     * as on a corner.
     */
    @Test
    fun aStraightLineCellCountsFromTheStop() {
        // Moved on before the stop was sure: crossed, no letter. (Moving on, the rest
        // ends after 3 steps of 2 dp, 24 ms: so 40 ms short of the deadline.)
        Word(standard, "K").path("EN").let { w ->
            assertEquals("kesa", w.restUntil(w.stop() + WordStrokeEngine.WORD_STOP_MS - 40).path("SA").up())
        }
        Word(standard, "K").path("EN").let { w ->
            val stop = w.stop()
            val before = w.engine.registrations
            w.restUntil(stop + WordStrokeEngine.WORD_STOP_MS)
            assertEquals("the 1st is fixed without feedback", before, w.engine.registrations)
            assertEquals("N is in the word now (ん at the end)", "kenn", w.engine.registeredRomaji())
            w.restUntil(stop + 250)
            assertEquals("the 2nd: feedback", before + 1, w.engine.registrations)
            w.restUntil(stop + 740)
            assertEquals(before + 1, w.engine.registrations)
            w.restUntil(stop + 750)
            assertEquals("the 3rd: feedback", before + 2, w.engine.registrations)
            assertEquals("kennnsa", w.path("SA").up())
        }
        Word(standard, "K").path("EN").let { w ->
            assertEquals("kennsa", w.restUntil(w.stop() + 260).path("SA").up())
        }
    }

    @Test
    fun restingBeforeMovingDoesNotDoubleTheFirstLetter() {
        for (g in both) assertEquals("$g", "ka", Word(g, "K").rest(600).path("A").up())
    }

    @Test
    fun everyRestCountGivesFeedback() {
        val w = Word(standard, "K").path("YU")
        val stop = w.stop()
        val before = w.engine.registrations
        w.restUntil(stop + WordStrokeEngine.dwellUntil(1))
        assertEquals("the 1st (U, the release cell) is quiet", before, w.engine.registrations)
        assertEquals("kyu", w.engine.registeredRomaji())
        w.restUntil(stop + WordStrokeEngine.dwellUntil(2))
        assertEquals("the second count makes it uu", before + 1, w.engine.registrations)
        assertTrue(w.engine.restProgress(w.time) in 0f..1f)
        w.restUntil(stop + WordStrokeEngine.dwellUntil(3))
        assertEquals("the third count makes it uuu", before + 2, w.engine.registrations)
    }

    /**
     * The rest schedule (§18.7): the 1st letter is there on arrival (fixed at 150 ms),
     * then 250 to the 2nd, 500 more to the 3rd, then 250 again.
     */
    @Test
    fun restIntervals() {
        assertEquals(150L, WordStrokeEngine.WORD_STOP_MS)
        assertEquals(listOf(0L, 250L, 500L, 250L, 250L, 250L), (1..6).map { WordStrokeEngine.dwellInterval(it) })
        assertEquals(listOf(150L, 250L, 750L, 1000L, 1250L), (1..5).map { WordStrokeEngine.dwellUntil(it) })
        // The stop is sure before the 2nd is due: it never delays it.
        assertTrue(WordStrokeEngine.WORD_STOP_MS < WordStrokeEngine.dwellInterval(2))
    }

    /** The owner's こんにちは (2026-12-19): K-O-N, 250 ms, N, 500 ms, N-I-T-I-H-A. */
    @Test
    fun konnichihaAsTheOwnerPicturesIt() {
        // Moving on, the rest ends after 3 steps (24 ms): the times below stay 40 ms clear.
        fun konnichiha(g: Grid, afterStop: Long): String {
            val w = Word(g, "K").path("ON")
            return w.restUntil(w.stop() + afterStop).path("ITIHA").up()
        }
        for (g in both) {
            assertEquals("$g", "konitiha", konnichiha(g, 210)) // こにちは
            assertEquals("$g", "konnitiha", konnichiha(g, 290)) // 250 ms: the 2nd N (こんいちは)
            assertEquals("$g", "konnitiha", konnichiha(g, 710))
            assertEquals("$g", "konnnitiha", konnichiha(g, 760)) // 750 ms: the 3rd N
            assertEquals("$g", "こんにちは", RomajiComposer.compose(konnichiha(g, 760)))
            assertEquals("$g", "konnnitiha", konnichiha(g, 960))
            assertEquals("$g", "konnnnitiha", konnichiha(g, 1010)) // 1000 ms: the 4th (meant)
        }
    }

    /** きゅう: 2nd u 250 ms after the stop, then 500 ms to lift before a third u. */
    @Test
    fun theThirdLetterWaitsLonger() {
        for (g in both) {
            val w = Word(g, "K").path("YU")
            val stop = w.stop()
            val buzzes = ArrayList<Long>()
            val letters = ArrayList<Long>()
            var seen = w.engine.registrations
            var word = w.engine.registeredRomaji()
            repeat(1600) {
                w.rest(1)
                if (w.engine.registrations != seen) {
                    seen = w.engine.registrations
                    buzzes.add(w.time - stop)
                }
                if (w.engine.registeredRomaji() != word) {
                    word = w.engine.registeredRomaji()
                    letters.add(w.time - stop)
                }
            }
            assertEquals("$g", listOf(250L, 750L, 1000L, 1250L, 1500L), buzzes)
            // The 1st u is fixed quietly at 150 ms (kyu: the release cell showed it already).
            assertEquals("$g", listOf(150L, 250L, 750L, 1000L, 1250L, 1500L), letters)
            // Lifted just before the 3rd count: two letters (released at once, up(0)). The
            // view's timer ticks the engine at each deadline, so the 1st and 2nd are made at
            // 150 / 250 ms, not in one tick at the release (a change within RELEASE_IGNORE_MS
            // of the release is undone as a slip: that would leave "kyu").
            Word(g, "K").path("YU").let { v ->
                val s = v.stop()
                v.restUntil(s + WordStrokeEngine.dwellUntil(1))
                v.restUntil(s + WordStrokeEngine.dwellUntil(2))
                assertEquals("$g", "kyuu", v.restUntil(s + WordStrokeEngine.dwellUntil(3) - 20).up(0))
            }
            assertEquals("$g", "kyuuu", Word(g, "K").path("YU").rest(three).up())
            assertEquals("$g", "kyuuuu", Word(g, "K").path("YU").rest(WordStrokeEngine.dwellUntil(4) + 20).up())
        }
    }

    // ------------------------------------- 止まり連打の待ち時間 (settings, design §24)

    /** When the registrations (buzzes) and the registered letters change, from the stop, over [ms]. */
    private fun restTimeline(w: Word, ms: Int): Pair<List<Long>, List<Long>> {
        val stop = w.stop()
        val buzzes = ArrayList<Long>()
        val letters = ArrayList<Long>()
        var seen = w.engine.registrations
        var word = w.engine.registeredRomaji()
        repeat(ms) {
            w.rest(1)
            if (w.engine.registrations != seen) {
                seen = w.engine.registrations
                buzzes.add(w.time - stop)
            }
            if (w.engine.registeredRomaji() != word) {
                word = w.engine.registeredRomaji()
                letters.add(w.time - stop)
            }
        }
        return buzzes to letters
    }

    @Test
    fun dwellTimingDefaultIsTheOldSchedule() {
        val d = WordStrokeEngine.DwellTiming()
        assertEquals(WordStrokeEngine.DwellTiming.DEFAULT, d)
        assertEquals(250L, d.secondMs)
        assertEquals(500L, d.thirdMs)
        assertEquals(listOf(0L, 250L, 500L, 250L, 250L), (1..5).map { d.interval(it) })
        assertEquals(listOf(150L, 250L, 750L, 1000L, 1250L), (1..5).map { d.until(it) })
        // The companion helpers the other tests use are the default timing.
        assertEquals((1..6).map { d.until(it) }, (1..6).map { WordStrokeEngine.dwellUntil(it) })
        // An engine made without a timing takes the default (what the settings' reset gives).
        assertEquals(WordStrokeEngine.DwellTiming.DEFAULT, Word(standard, "K").engine.timing)
    }

    /** The ranges (2nd 150–600, 3rd 250–1000 ms): the ends are kept, anything past them clamped. */
    @Test
    fun dwellTimingIsKeptWithinItsRanges() {
        val low = WordStrokeEngine.DwellTiming(150L, 250L)
        assertEquals(150L, low.secondMs)
        assertEquals(250L, low.thirdMs)
        val high = WordStrokeEngine.DwellTiming(600L, 1000L)
        assertEquals(600L, high.secondMs)
        assertEquals(1000L, high.thirdMs)
        assertEquals(low, WordStrokeEngine.DwellTiming(100L, 0L))
        assertEquals(low, WordStrokeEngine.DwellTiming(-5L, -5L))
        assertEquals(high, WordStrokeEngine.DwellTiming(601L, 5000L))
        // The 2nd can never be set below the stop: it never comes before the 1st is fixed.
        assertEquals(WordStrokeEngine.WORD_STOP_MS, WordStrokeEngine.DwellTiming.MIN_SECOND_MS)
        // The 4th on follow the 2nd setting.
        assertEquals(listOf(0L, 600L, 1000L, 600L, 600L), (1..5).map { high.interval(it) })
        assertEquals(listOf(150L, 600L, 1600L, 2200L, 2800L), (1..5).map { high.until(it) })
    }

    /** A slower setting (400 / 800 ms): the 2nd at 400, the 3rd at 1200, then every 400. */
    @Test
    fun theRestScheduleFollowsTheSetting() {
        val slow = WordStrokeEngine.DwellTiming(400L, 800L)
        for (g in both) {
            val (buzzes, letters) = restTimeline(Word(g, "K", timing = slow).path("YU"), 2100)
            assertEquals("$g", listOf(400L, 1200L, 1600L, 2000L), buzzes)
            // The 1st is still fixed at the stop (150 ms), not moved by the setting.
            assertEquals("$g", listOf(150L, 400L, 1200L, 1600L, 2000L), letters)
            // A hand that stops a moment (270 ms) doubles the letter by default, not here.
            // (Lifted 100 ms after the tick, as the other tests: the counts made by the
            // tick stay; the rest may have begun up to 16 ms before the path's end.)
            assertEquals("$g", "kyuu", Word(g, "K").path("YU").rest(270).up())
            assertEquals("$g", "kyu", Word(g, "K", timing = slow).path("YU").rest(270).up())
            assertEquals("$g", "kyuu", Word(g, "K", timing = slow).path("YU").rest(420).up())
            assertEquals("$g", "kyuu", Word(g, "K", timing = slow).path("YU").rest(1050).up())
            assertEquals("$g", "kyuuu", Word(g, "K", timing = slow).path("YU").rest(1220).up())
            // In the middle of a word as well (がっこう's kk, こんにちは's nn).
            assertEquals("$g", "konitiha", Word(g, "K", timing = slow).path("ON").rest(300).path("ITIHA").up())
            assertEquals("$g", "konnitiha", Word(g, "K", timing = slow).path("ON").rest(450).path("ITIHA").up())
        }
    }

    /** The guide's ring and the view's timer follow the setting too. */
    @Test
    fun ringAndDeadlineFollowTheSetting() {
        val slow = WordStrokeEngine.DwellTiming(400L, 800L)
        val w = Word(standard, "K", timing = slow).path("YU")
        val stop = w.stop()
        w.restUntil(stop + 200)
        assertEquals(0.5f, w.engine.restProgress(w.time), 0.001f)
        assertEquals(stop + 400, w.engine.nextDeadline())
        w.restUntil(stop + 400)
        assertEquals(stop + 1200, w.engine.nextDeadline())
        w.restUntil(stop + 800)
        assertEquals(0.5f, w.engine.restProgress(w.time), 0.001f)
    }

    /**
     * The shortest 2nd (150 ms = WORD_STOP_MS): at the stop the 1st is fixed and the 2nd
     * made together, with one buzz; a value below the range acts the same.
     */
    @Test
    fun theShortestSecondComesWithTheStop() {
        for (timing in listOf(WordStrokeEngine.DwellTiming(150L, 250L), WordStrokeEngine.DwellTiming(50L, 250L))) {
            for (g in both) {
                val (buzzes, letters) = restTimeline(Word(g, "K", timing = timing).path("YU"), 900)
                assertEquals("$g $timing", listOf(150L, 400L, 550L, 700L, 850L), buzzes)
                assertEquals("$g $timing", listOf(150L, 400L, 550L, 700L, 850L), letters)
                Word(g, "K", timing = timing).path("YU").let { w ->
                    val stop = w.stop()
                    w.restUntil(stop + 149)
                    // The ring runs from the stop to the 2nd: 150 ms here.
                    assertEquals("$g $timing", 149f / 150f, w.engine.restProgress(w.time), 0.01f)
                    w.restUntil(stop + 150)
                    assertEquals("$g $timing", "kyuu", w.engine.registeredRomaji())
                    assertEquals("$g $timing", stop + 400, w.engine.nextDeadline())
                }
                // Moved on before the stop was sure: still crossed, no letter (けさ, not けんさ).
                // On the standard keys only, as in aStraightLineCellCountsFromTheStop: on the
                // docked keys S → A bends only 38°, so S drops too without a rest of its own
                // (restingOnAStraightLine), and K-EN-SA is not けさ there whatever the timing.
                if (g === standard) Word(g, "K", timing = timing).path("EN").let { w ->
                    assertEquals("$g $timing", "kesa", w.restUntil(w.stop() + WordStrokeEngine.WORD_STOP_MS - 40).path("SA").up())
                }
            }
        }
    }

    /** Resting out of the 12 keys (W2, らっぱ) counts by the same setting. */
    @Test
    fun restingOutThereFollowsTheSetting() {
        val slow = WordStrokeEngine.DwellTiming(400L, 800L)
        for (g in both) {
            fun rappa(restMs: Long) =
                Word(g, "R", timing = slow).path("AH").out("H", Key.UP).rest(restMs).path("A").up()
            assertEquals("$g", "rapa", rappa(300))
            assertEquals("$g", "rappa", rappa(450))
            assertEquals("$g", "rappa", rappa(1050))
            assertEquals("$g", "rapppa", rappa(1250))
            // The default still doubles it at 300 ms.
            assertEquals("$g", "rappa", Word(g, "R").path("AH").out("H", Key.UP).rest(300).path("A").up())
        }
    }

    /** The guide's ring and the view's timer follow the schedule (a full ring = one more letter). */
    @Test
    fun ringAndDeadlineFollowTheIntervals() {
        val w = Word(standard, "K").path("YU")
        val stop = w.stop()
        assertTrue(stop <= w.time)
        // The timer wakes for the quiet 1st at 150 ms; the ring runs from the stop to the 2nd.
        assertEquals(stop + 150, w.engine.nextDeadline())
        assertEquals(0.5f, w.engine.restProgress(stop + 125), 0.001f)
        w.restUntil(stop + 150)
        assertEquals(stop + 250, w.engine.nextDeadline())
        assertEquals(0.6f, w.engine.restProgress(stop + 150), 0.001f)
        w.restUntil(stop + 250)
        // Toward the 3rd letter: 500 ms, so half way at 250 ms.
        assertEquals(stop + 750, w.engine.nextDeadline())
        assertEquals(0.5f, w.engine.restProgress(stop + 500), 0.001f)
        assertEquals(0.98f, w.engine.restProgress(stop + 740), 0.001f)
        w.restUntil(stop + 750)
        assertEquals(stop + 1000, w.engine.nextDeadline())
        assertEquals(0.5f, w.engine.restProgress(stop + 875), 0.001f)
    }

    /** A finger that drifts and stops again goes on from the visit's count: the 3rd still waits 500 ms. */
    @Test
    fun aNewRestGoesOnFromTheVisitsCount() {
        // One jump of 10 dp: past REST_RADIUS_DP (4 dp) from wherever the rest was
        // anchored (within 4 dp of the path's end), so the new rest starts now; still on U.
        fun Word.drift() = to(x + 10f, y, step = 10f)
        val w = Word(standard, "K").path("YU").rest(two)
        w.drift()
        val stop = w.time
        assertEquals(stop + 500, w.engine.nextDeadline())
        assertEquals(0.5f, w.engine.restProgress(stop + 250), 0.001f)
        assertEquals("kyuu", Word(standard, "K").path("YU").rest(two).by(6f, 0f).rest(480).up(0))
        assertEquals("kyuuu", Word(standard, "K").path("YU").rest(two).by(6f, 0f).rest(520).up())
        // Drifted after the 1st was fixed: the 2nd 250 ms after the new stop.
        val d = Word(standard, "K").path("YU").rest(one)
        d.drift()
        assertEquals(d.time + 250, d.engine.nextDeadline())
        // Drifted before anything was fixed: a fresh rest (150 / 250 ms).
        val e = Word(standard, "K").path("YU").rest(100)
        e.drift()
        assertEquals(e.time + 150, e.engine.nextDeadline())
    }

    // ------------------------------------------------------------ 長押しで繰り返す（止まり連打）

    /** The setting off: however long the finger rests, no letter is doubled (on a cell or out there). */
    @Test
    fun withoutDwellRepeatARestAddsNoLetter() {
        fun off(g: Grid, key: String) = Word(g, key, dwellRepeat = false)
        for (g in both) {
            assertFalse("$g", off(g, "K").engine.dwellRepeat)
            // きゅう's rest on U: still きゅ, however long.
            assertEquals("$g", "kyu", off(g, "K").path("YU").rest(two).up())
            assertEquals("$g", "kyu", off(g, "K").path("YU").rest(three).up())
            assertEquals("$g", "kyu", off(g, "K").path("YU").rest(5000).up())
            // がっこう's rest on K: no っ.
            assertEquals("$g", "gakou", off(g, "K").flick(0.0, 25f).path("AK").rest(two).path("OU").up())
            // きんえん's rest on N: one N (n + vowel), the end still nn.
            assertEquals("$g", "kinenn", off(g, "K").path("IN").rest(two).path("EN").up())
            // こんにちは's rest on N until 3: one N (に).
            assertEquals("$g", "konitiha", off(g, "K").path("ON").rest(three).path("ITIHA").up())
            // Out of the 12 keys (W2, §19.7): the flick letter once, never doubled.
            assertEquals("$g", "rapa", off(g, "R").path("AH").out("H", Key.UP).rest(one).path("A").up())
            assertEquals("$g", "rapa", off(g, "R").path("AH").out("H", Key.UP).rest(three).path("A").up())
            // A rest before the spill doubles nothing either (h → p, once).
            assertEquals("$g", "rapa", off(g, "R").path("AH").rest(two).out("H", Key.UP).rest(two).path("A").up())
            // Back on the cell after the spill: a rest there adds none.
            assertEquals("$g", "rapa", off(g, "R").path("AH").out("H", Key.UP).path("H").rest(two).path("A").up())
        }
    }

    /** Off: no feedback, no ring and no timer once the cell is fixed; drifting and stopping again starts none. */
    @Test
    fun withoutDwellRepeatTheRestGuideIsQuiet() {
        val w = Word(standard, "K", dwellRepeat = false).path("YU")
        val stop = w.stop()
        val before = w.engine.registrations
        assertEquals("no ring before the 1st either", -1f, w.engine.restProgress(w.time), 0f)
        w.restUntil(stop + WordStrokeEngine.dwellUntil(1))
        assertEquals("kyu", w.engine.registeredRomaji())
        assertNull("nothing more to count: no timer", w.engine.nextDeadline())
        assertEquals(-1f, w.engine.restProgress(w.time), 0f)
        w.restUntil(stop + WordStrokeEngine.dwellUntil(4))
        assertEquals("no feedback", before, w.engine.registrations)
        w.to(w.x + 10f, w.y, step = 10f)
        assertNull("drifted on the same visit: still nothing", w.engine.nextDeadline())
        assertEquals("kyu", w.up())
        // Out there as well: no timer after the flick letter is in.
        val out = Word(standard, "R", dwellRepeat = false).path("AH").out("H", Key.UP).rest(one)
        assertNull(out.engine.nextDeadline())
        assertEquals(-1f, out.engine.restProgress(out.time), 0f)
    }

    /** Off, the rest still fixes the cell it is on (it is no repeat): けんさ's straight-line N; corners as ever. */
    @Test
    fun withoutDwellRepeatARestStillFixesTheCell() {
        fun off(g: Grid, key: String) = Word(g, key, dwellRepeat = false)
        assertEquals("kensa", off(standard, "K").path("EN").rest(one).path("SA").up())
        assertEquals("kensa", off(standard, "K").path("EN").rest(three).path("SA").up())
        assertEquals("kesa", off(standard, "K").path("EN").path("SA").up())
        assertEquals("kensa", off(docked, "K").path("EN").rest(one).path("S").rest(one).path("A").up())
        assertEquals("sora", off(docked, "S").path("OR").rest(one).path("A").up())
        for (g in both) {
            assertEquals("$g", "kyouto", off(g, "K").path("YOUTO").up())
            assertEquals("$g", "toukyou", off(g, "T").path("OUKYOU").up())
            assertEquals("$g", "kann", off(g, "K").path("AN").up())
            assertEquals("$g", "ka", off(g, "K").rest(600).path("A").up())
            // Spills without a rest are unchanged (たべる).
            assertEquals("$g", "taberu", off(g, "T").path("AH").out("H", Key.RIGHT).path("ERU").up())
            // The cancel stays.
            assertNull("$g", off(g, "R").path("AH").out("H", Key.UP, 0.7f).rest(two).release().action)
        }
    }

    /** On (and the default): the rests count as before. */
    @Test
    fun withDwellRepeatTheRestsCountAsBefore() {
        for (g in both) {
            for (w in listOf({ k: String -> Word(g, k, dwellRepeat = true) }, { k: String -> Word(g, k) })) {
                assertTrue("$g", w("K").engine.dwellRepeat)
                assertEquals("$g", "kyuu", w("K").path("YU").rest(two).up())
                assertEquals("$g", "kyuuu", w("K").path("YU").rest(three).up())
                assertEquals("$g", "gakkou", w("K").flick(0.0, 25f).path("AK").rest(two).path("OU").up())
                assertEquals("$g", "kinnenn", w("K").path("IN").rest(two).path("EN").up())
                assertEquals("$g", "rappa", w("R").path("AH").out("H", Key.UP).rest(two).path("A").up())
                assertEquals("$g", "rapppa", w("R").path("AH").out("H", Key.UP).rest(three).path("A").up())
            }
        }
        val w = Word(standard, "K", dwellRepeat = true).path("YU")
        val stop = w.stop()
        w.restUntil(stop + WordStrokeEngine.dwellUntil(1))
        assertEquals(stop + WordStrokeEngine.dwellUntil(2), w.engine.nextDeadline())
        assertTrue(w.engine.restProgress(w.time) in 0f..1f)
    }

    // ------------------------------------------------------------ N and the end

    @Test
    fun nFollowsStandardRomaji() {
        for (g in both) {
            assertEquals("$g", "kann", word(g, "K", "AN")) // N at the end = nn (ん)
            assertEquals("$g", "kana", word(g, "K", "ANA")) // n + vowel = な
            assertEquals("$g", "nann", word(g, "N", "AN"))
            assertEquals("$g", "kounn", word(g, "K", "OUN")) // no limit after two vowels
            assertEquals("$g", "unn", word(g, "U", "N"))
        }
    }

    @Test
    fun consonantsAtTheEndAreNotSent() {
        for (g in both) {
            assertEquals("$g", "ka", word(g, "K", "AT"))
            // The first letter alone stays (as decision 4 of the syllable mode).
            assertEquals("$g", "k", word(g, "K", "S"))
            assertEquals("$g", "a", word(g, "A", "K"))
        }
    }

    // ------------------------------------------------------------ Y

    @Test
    fun yRules() {
        for (g in both) {
            assertEquals("$g", "ky", word(g, "K", "Y")) // right after the first consonant, as before
            assertEquals("$g", "i", word(g, "Y", "I")) // Y → I = い
            assertEquals("$g", "ya", word(g, "Y", "A"))
            assertEquals("$g", "kayo", word(g, "K", "AYO")) // a bend at Y after a vowel
            assertEquals("$g", "kau", word(g, "K", "AYU")) // straight through Y (A → Y → I → U)
        }
    }

    // ------------------------------------------------------------ cancel (decision 4)

    @Test
    fun releasedOutsideTheKeysCancels() {
        for (g in both) {
            val left = Word(g, "K").path("OU").to(g.w * 0.3f, g.cell("U").centerY)
            assertTrue("$g", left.engine.cancelPending)
            assertEquals("$g", "", left.engine.romaji())
            val r = left.release()
            assertNull("$g", r.action)
            assertEquals("$g", "", r.romaji)
            // Above the keys (over the candidate bar).
            assertNull("$g", Word(g, "K").path("O").to(g.cell("O").centerX, -g.w).release().action)
        }
    }

    @Test
    fun anOvershootShortOfTheCancelDistanceKeepsTheLastLetter() {
        for (g in both) {
            val u = g.cell("U")
            val w = Word(g, "K").path("OU").to(u.area.left - g.w * 0.3f, u.centerY)
            assertFalse("$g", w.engine.cancelPending)
            assertEquals("$g", "kou", w.up())
        }
    }

    @Test
    fun aLongFlickOutOfTheKeyIsStillTheFlick() {
        for (g in both) {
            assertEquals("$g", "f", Word(g, "K").by(0f, -60f).up())
            assertEquals("$g", "p", Word(g, "H").by(0f, -70f).up())
        }
    }

    // ------------------------------------------------------------ the first letter

    @Test
    fun tapsAndFlicksAsBefore() {
        for (g in both) {
            assertEquals("$g", "k", Word(g, "K").by(5f, -4f).up())
            assertEquals("$g", "g", Word(g, "K").by(30f, 0f).up())
            assertEquals("$g", "f", Word(g, "K").by(0f, -30f).up())
            assertEquals("$g", "l", Word(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "la", Word(g, "Y").by(-30f, 0f).path("A").up())
            assertEquals("$g", "y", Word(g, "Y").by(3f, 3f).up())
            assertEquals("$g", "ga", Word(g, "K").flick(0.0, 30f).path("A").up())
            // Wiggling on the key before leaving is no letter.
            assertEquals("$g", "ki", Word(g, "K").by(4f, 3f).by(-6f, 2f).by(3f, -4f).path("I").up())
        }
    }

    /**
     * The syllable mode's straight strokes (consonant / Y → vowel, consonant → Y) give
     * the same romaji in the word mode, on several key sizes, from points off the
     * middle, with small, default and large flick thresholds (design §17.2.1).
     */
    @Test
    fun straightStrokesMatchTheSyllableMode() {
        val grids = listOf(standard, docked, Grid(78f, 54f), Grid(56f, 54f), Grid(78f, 38f), Grid(42f, 81f))
        val offsets = listOf(
            0f to 0f, 0.25f to 0f, -0.25f to 0f, 0f to 0.25f, 0f to -0.25f,
            0.25f to 0.25f, -0.25f to -0.25f, 0.25f to -0.25f, -0.25f to 0.25f,
        )
        var checked = 0
        for (g in grids) {
            for (origin in g.cells.indices) {
                val start = g.cells[origin]
                if (start.role == ArteRole.VOWEL) continue
                for (target in g.cells.indices) {
                    val t = g.cells[target]
                    if (target == origin) continue
                    if (t.role != ArteRole.VOWEL && !(t.role == ArteRole.Y && start.role != ArteRole.Y)) continue
                    val expected = when {
                        t.role == ArteRole.Y -> "${start.letter}y"
                        start.letter == 'y' && t.letter == 'i' -> "i"
                        else -> "${start.letter}${t.letter}"
                    }
                    for ((ox, oy) in offsets) {
                        for (flick in listOf(6f, 18f, 27f)) {
                            val w = Word(g, g.keys[origin].label, flick, ox * start.width, oy * start.height)
                            assertEquals("$g ${g.keys[origin].label}→${g.keys[target].label} ($ox,$oy) $flick", expected, w.to(t.centerX, t.centerY).up())
                            checked++
                        }
                    }
                }
            }
        }
        assertEquals(6642, checked)
    }

    @Test
    fun sToKSwitchesToTheTenKey() {
        for (g in both) {
            val r = Word(g, "S").path("K").release()
            assertEquals("$g", KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), r.action)
            assertEquals("$g", "sa", word(g, "S", "A"))
        }
    }

    // ------------------------------------------------------------ vowel keys (decision 7)

    @Test
    fun vowelKeysStartWordsExceptTowardPunctuation() {
        for (g in both) {
            // The bottom-row sideways flicks stay punctuation, even long ones.
            assertEquals("$g", KeyAction.MozcChar('.'.code), Word(g, "U").by(30f, 0f).release().action)
            assertEquals("$g", KeyAction.MozcChar('.'.code), Word(g, "U").by(g.w * 1.5f, 0f).release().action)
            assertEquals("$g", KeyAction.MozcChar(','.code), Word(g, "E").by(30f, 0f).release().action)
            assertEquals("$g", KeyAction.MozcAsIs("）"), Word(g, "O").by(0f, 25f).release().action)
            // Toward a cell of another row: a word (E → I diagonally, U → I up).
            assertEquals("$g", "ei", word(g, "E", "I"))
            assertEquals("$g", "ui", word(g, "U", "I"))
            assertEquals("$g", "uni", word(g, "U", "NI"))
            assertEquals("$g", "aki", word(g, "A", "KI"))
            assertEquals("$g", "ota", word(g, "O", "TA"))
            // Tap, and the flick consonants (c X Q v) as before.
            assertEquals("$g", "a", Word(g, "A").by(3f, 3f).up())
            assertEquals("$g", "x", Word(g, "A").by(0f, -30f).up())
            assertEquals("$g", "xi", Word(g, "A").by(0f, -30f).path("I").up())
        }
    }

    // ------------------------------------------------------------ guide

    @Test
    fun syllableMapShowsTheSyllableBeingMade() {
        for (g in both) {
            val start = Word(g, "K").by(0f, 30f)
            val map = start.engine.syllableMap().associate { g.keys[it.first].label to it.second }
            assertEquals("$g", mapOf("A" to "か", "I" to "き", "U" to "く", "E" to "け", "O" to "こ", "Y" to "ky"), map)
            // After K → O → U → T (T registered by the corner toward A): た ち つ て と.
            val t = Word(g, "K").path("OUTA")
            val tMap = t.engine.syllableMap().associate { g.keys[it.first].label to it.second }
            assertEquals("$g", mapOf("A" to "た", "I" to "ち", "U" to "つ", "E" to "て", "O" to "と"), tMap)
            // After a vowel nothing is being made.
            assertTrue("$g", Word(g, "K").path("OU").engine.syllableMap().isEmpty())
            // N after a vowel: な に ぬ ね の.
            val n = Word(g, "K").path("AN").rest(one)
            assertEquals("$g", "な", n.engine.syllableMap().first { g.keys[it.first].label == "A" }.second)
        }
    }

    @Test
    fun registeredAndCurrentRomajiForTheBand() {
        for (g in both) {
            val w = Word(g, "K").path("YOUT")
            // T under the finger would not be sent: the band shows きょう either way.
            assertEquals("$g", "kyou", w.engine.romaji())
            assertEquals("$g", "kyou", w.engine.registeredRomaji())
            val o = Word(g, "K").path("YOUTO")
            assertEquals("$g", "kyouto", o.engine.romaji())
            assertEquals("$g", "kyout", o.engine.items.joinToString("") { it.letter.toString().repeat(it.count) })
        }
    }

    // ------------------------------------------------------------ spilling out and back (W2)

    /**
     * Every flick letter toward the outside of the 12 keys (design §17.3 B): out of the
     * cell on that side and back puts it in, from 0.35 to 0.45 key widths out (the
     * spill distance is 0.3 cell widths, the cancel 0.5).
     */
    @Test
    fun spillingOutAndBackPutsInTheFlickLetter() {
        // start, through, spilled from, side, then, result
        val cases = listOf(
            listOf("T", "AH", "H", Key.RIGHT, "ERU", "taberu"), // たべる: B
            listOf("I", "T", "T", Key.RIGHT, "O", "ido"), // いど: D
            listOf("A", "R", "R", Key.RIGHT, "A", "awa"), // あわ: W
            listOf("S", "OK", "K", Key.UP, "A", "sofa"), // そふぁ: F
            listOf("T", "H", "H", Key.UP, "A", "tpa"), // P
            listOf("K", "O", "O", Key.RIGHT, "O", "ko-"), // こー: ー
            listOf("K", "A", "A", Key.UP, "A", "kaxa"), // かぁ: X (the vowel A stays, then a new visit)
            listOf("K", "A", "A", Key.LEFT, "A", "kca"), // c
            listOf("S", "Y", "Y", Key.LEFT, "YA", "sla"), // L (Y crossed straight is dropped, then L)
            listOf("N", "I", "I", Key.LEFT, "I", "nqi"), // Q
            listOf("K", "EU", "U", Key.LEFT, "U", "kevu"), // v
            listOf("O", "H", "H", Key.RIGHT, "U", "obu"), // the corner at H that led out is replaced by B
        )
        for (g in both) {
            for (depth in listOf(0.35f, 0.4f, 0.45f)) {
                for (c in cases) {
                    val w = Word(g, c[0] as String).path(c[1] as String).out(c[2] as String, c[3] as Int, depth)
                    assertEquals("$g $depth $c", c[5], w.path(c[4] as String).up())
                }
            }
            val coffee = Word(g, "K").path("O").out("O", Key.RIGHT).path("HIO").out("O", Key.RIGHT).path("O").up()
            assertEquals("$g", "ko-hi-", coffee)
            assertEquals("$g", "こーひー", RomajiComposer.compose(coffee))
        }
    }

    /** らっぱ: rested on H (hh), then up and back: pp (the count stays with the flick letter). */
    @Test
    fun aRestBeforeTheSpillDoublesTheFlickLetter() {
        for (g in both) {
            assertEquals("$g", "rappa", Word(g, "R").path("AH").rest(two).out("H", Key.UP).path("A").up())
            assertEquals("$g", "らっぱ", RomajiComposer.compose(Word(g, "R").path("AH").rest(two).out("H", Key.UP).path("A").up()))
        }
    }

    /** Back on the cell spilled from (or the same flick again): no letter of its own, no second b. */
    @Test
    fun backOnTheCellIsTheSameVisit() {
        for (g in both) {
            assertEquals("$g", "tabe", Word(g, "T").path("AH").out("H", Key.RIGHT).path("HE").up())
            assertEquals("$g", "tabe", Word(g, "T").path("AH").out("H", Key.RIGHT).path("H").out("H", Key.RIGHT).path("E").up())
            // Back in through another cell (T): the cell it left the keys from counts.
            val h = g.cell("H")
            val t = g.cell("T")
            val viaT = Word(g, "T").path("AH").to(g.right + 0.4f * g.w, h.centerY).to(g.right + 0.4f * g.w, t.centerY)
            assertEquals("$g", "tabe", viaT.path("E").up())
        }
    }

    /**
     * Out and back is a spill, lifted out there is the cancel (decision 4) or, short of
     * the cancel distance, an overshoot that keeps the last letter (design §17.6).
     */
    @Test
    fun spillCancelAndOvershootAreTold() {
        for (g in both) {
            // Far enough out and lifted there: cancelled, though coming back would spill.
            val far = Word(g, "T").path("AH").out("H", Key.RIGHT, 0.7f)
            assertTrue("$g", far.engine.spillReady)
            assertTrue("$g", far.engine.cancelPending)
            assertNull("$g", far.release().action)
            // Past the spill distance, short of the cancel: lifted there, an overshoot (no b, H not sent).
            val over = Word(g, "T").path("AH").out("H", Key.RIGHT, 0.4f)
            assertTrue("$g", over.engine.spillReady)
            assertFalse("$g", over.engine.cancelPending)
            assertEquals("$g", "ta", over.up())
            // A word ending in U, the finger running on out to the left: still kou, no v.
            val kou = Word(g, "K").path("OU").out("U", Key.LEFT, 0.4f)
            assertFalse("$g", kou.engine.cancelPending)
            assertEquals("$g", "kou", kou.up())
        }
    }

    /** Not as far as the spill distance (a corner overshooting the edge) and back: no flick letter. */
    @Test
    fun aShallowExcursionPutsNothingIn() {
        for (g in both) {
            val w = Word(g, "T").path("AH").out("H", Key.RIGHT, 0.2f)
            assertEquals("$g", g.index("H"), w.engine.spillCell)
            assertFalse("$g", w.engine.spillReady)
            val before = w.engine.registrations
            assertEquals("$g", "tae", w.path("E").up())
            assertEquals("$g", before, w.engine.registrations)
        }
    }

    // ------------------------------------------------------------ the spill depth setting (W2, はみ出しの深さ)

    /**
     * The depth for [Word.out] (× the key width) that is [k] × the spill distance of
     * [factor] (× the cells' average width, as the engine measures it).
     */
    private fun outFor(g: Grid, factor: Float, k: Float): Float =
        factor * g.cells.map { it.width }.average().toFloat() / g.w * k

    /** H → out right ([depth]) and back to E after T → A → H, with the spill depth [setting] (null: none given). */
    private fun tabe(g: Grid, setting: Float?, depth: Float): Word =
        Word(g, "T", spillDepth = setting).path("AH").out("H", Key.RIGHT, depth)

    /** Without the setting the depth is the old fixed 0.3, and giving 0.3 changes nothing. */
    @Test
    fun spillDepthDefaultIsTheOldFactor() {
        assertEquals(0.3f, WordStrokeEngine.SPILL_DISTANCE_FACTOR)
        for (g in both) {
            assertEquals("$g", WordStrokeEngine.SPILL_DISTANCE_FACTOR, Word(g, "K").engine.spillDepth)
            for (depth in listOf(0.2f, 0.25f, 0.35f, 0.4f, 0.45f, 0.7f)) {
                val none = tabe(g, null, depth)
                val given = tabe(g, WordStrokeEngine.SPILL_DISTANCE_FACTOR, depth)
                assertEquals("$g $depth", none.engine.spillReady, given.engine.spillReady)
                assertEquals("$g $depth", none.engine.cancelPending, given.engine.cancelPending)
                assertEquals("$g $depth", none.path("E").up(), given.path("E").up())
            }
            // Just short of 0.3 cell widths: nothing; just past: b.
            val short = tabe(g, null, outFor(g, 0.3f, 0.9f))
            assertEquals("$g", g.index("H"), short.engine.spillCell)
            assertFalse("$g", short.engine.spillReady)
            assertTrue("$g", tabe(g, null, outFor(g, 0.3f, 1.1f)).engine.spillReady)
            assertEquals("$g", "tabe", tabe(g, null, outFor(g, 0.3f, 1.1f)).path("E").up())
        }
    }

    /**
     * A shallow setting (0.15) takes the excursion the default misses (0.2 key widths
     * out, [aShallowExcursionPutsNothingIn]): the spill, its guide state, D of いど and
     * the rest out there all at the same depth.
     */
    @Test
    fun aShallowSpillDepthPutsInTheFlickLetter() {
        for (g in both) {
            val w = tabe(g, 0.15f, 0.2f)
            assertEquals("$g", 0.15f, w.engine.spillDepth)
            assertEquals("$g", g.index("H"), w.engine.spillCell)
            assertEquals("$g", Key.RIGHT, w.engine.spillDirection)
            assertTrue("$g", w.engine.spillReady)
            assertFalse("$g", w.engine.cancelPending)
            assertEquals("$g", "tabe", w.path("E").up())
            // The default leaves it out.
            assertFalse("$g", tabe(g, null, 0.2f).engine.spillReady)
            // T → out right → back = D (the owner's report of 2026-12-27).
            assertEquals("$g", "ido", Word(g, "I", spillDepth = 0.15f).path("T").out("T", Key.RIGHT, 0.2f).path("O").up())
            // Resting out there counts from the same depth (pp); with the default, not at all.
            val rest = Word(g, "R", spillDepth = 0.15f).path("AH").out("H", Key.UP, 0.2f).rest(two)
            assertEquals("$g", 2, rest.engine.spillCount)
            assertEquals("$g", "rappa", rest.path("A").up())
            assertEquals("$g", 0, Word(g, "R").path("AH").out("H", Key.UP, 0.2f).rest(two).engine.spillCount)
        }
    }

    /**
     * A deep setting (0.45) leaves out what the default takes (0.4 key widths out), and
     * still puts the letter in past it; a lift between it and the cancel stays an overshoot.
     */
    @Test
    fun aDeepSpillDepthNeedsMore() {
        for (g in both) {
            val w = tabe(g, 0.45f, 0.4f)
            assertEquals("$g", 0.45f, w.engine.spillDepth)
            assertEquals("$g", g.index("H"), w.engine.spillCell)
            assertFalse("$g", w.engine.spillReady)
            val before = w.engine.registrations
            val result = w.path("E").up()
            assertFalse("$g $result", 'b' in result)
            assertEquals("$g", before, w.engine.registrations)
            // The default takes it.
            assertTrue("$g", tabe(g, null, 0.4f).engine.spillReady)
            // No rest count out there short of the depth.
            assertEquals("$g", 0, Word(g, "R", spillDepth = 0.45f).path("AH").out("H", Key.UP, 0.4f).rest(two).engine.spillCount)
            // Past 0.45 (short of the cancel at 0.5): back in = b, lifted = the overshoot.
            val past = outFor(g, 0.45f, 1.05f)
            val over = tabe(g, 0.45f, past)
            assertTrue("$g", over.engine.spillReady)
            assertFalse("$g", over.engine.cancelPending)
            assertEquals("$g", "ta", over.up())
            assertEquals("$g", "tabe", tabe(g, 0.45f, past).path("E").up())
            // The cancel stays where it was.
            val far = tabe(g, 0.45f, 0.7f)
            assertTrue("$g", far.engine.spillReady)
            assertTrue("$g", far.engine.cancelPending)
            assertNull("$g", far.release().action)
        }
    }

    /** Out of range: kept at 0.1 / 0.45 (never as deep as the cancel); not a number: the default. */
    @Test
    fun spillDepthIsKeptWithinItsRange() {
        assertEquals(0.1f, WordStrokeEngine.clampSpillDepth(0.1f))
        assertEquals(0.45f, WordStrokeEngine.clampSpillDepth(0.45f))
        assertEquals(0.2f, WordStrokeEngine.clampSpillDepth(0.2f))
        assertEquals(0.1f, WordStrokeEngine.clampSpillDepth(0f))
        assertEquals(0.1f, WordStrokeEngine.clampSpillDepth(-1f))
        assertEquals(0.45f, WordStrokeEngine.clampSpillDepth(0.5f))
        assertEquals(0.45f, WordStrokeEngine.clampSpillDepth(10f))
        assertEquals(0.45f, WordStrokeEngine.clampSpillDepth(Float.POSITIVE_INFINITY))
        assertEquals(WordStrokeEngine.SPILL_DISTANCE_FACTOR, WordStrokeEngine.clampSpillDepth(Float.NaN))
        assertTrue(WordStrokeEngine.MAX_SPILL_DISTANCE_FACTOR < WordStrokeEngine.CANCEL_DISTANCE_FACTOR)
        for (g in both) {
            assertEquals("$g", 0.45f, Word(g, "K", spillDepth = 2f).engine.spillDepth)
            assertEquals("$g", 0.1f, Word(g, "K", spillDepth = 0f).engine.spillDepth)
            assertEquals("$g", 0.3f, Word(g, "K", spillDepth = Float.NaN).engine.spillDepth)
            // Too deep works as 0.45: short of it nothing, past it the letter, short of the cancel.
            assertFalse("$g", tabe(g, 2f, outFor(g, 0.45f, 0.9f)).engine.spillReady)
            val deep = tabe(g, 2f, outFor(g, 0.45f, 1.05f))
            assertTrue("$g", deep.engine.spillReady)
            assertFalse("$g", deep.engine.cancelPending)
            // Too shallow works as 0.1.
            assertFalse("$g", tabe(g, 0f, outFor(g, 0.1f, 0.8f)).engine.spillReady)
            assertTrue("$g", tabe(g, 0f, outFor(g, 0.1f, 1.2f)).engine.spillReady)
        }
    }

    /** The first letter's own flick out of the key and back is the latch (K → up = F), not F twice. */
    @Test
    fun theFirstLettersFlickIsNoSpill() {
        for (g in both) {
            assertEquals("$g", "fa", Word(g, "K").by(0f, -60f).path("A").up())
            assertEquals("$g", "pa", Word(g, "H").by(0f, -70f).path("A").up())
            assertEquals("$g", "wa", Word(g, "R").by(0.9f * g.w, 0f).path("A").up())
        }
    }

    /**
     * A vowel key's own c X Q v taken out of the 12 keys and back onto the key (design
     * §23, the owner's log of 2026-12-21: A → up = X → back to A sent only "x"): the
     * vowel is a new letter there, as after a spilled c X Q v (かぁ). From just past the
     * key's exit margin to past the cancel distance (the release is back on the key).
     */
    @Test
    fun aVowelKeysFlickOutAndBackAddsTheVowel() {
        // key, side, result
        val cases = listOf(
            Triple("A", Key.UP, "xa"), // ぁ
            Triple("A", Key.LEFT, "ca"), // か
            Triple("I", Key.LEFT, "qi"), // くぃ
            Triple("U", Key.LEFT, "vu"), // ゔ
        )
        for (g in both) {
            for (depth in listOf(0.15f, 0.25f, 0.4f, 0.7f)) {
                for ((key, side, expected) in cases) {
                    val w = Word(g, key).out(key, side, depth)
                    assertEquals("$g $depth $key $side", expected[0].toString(), w.engine.romaji())
                    assertEquals("$g $depth $key $side", expected, w.path(key).up())
                }
            }
            assertEquals("$g", "ぁ", RomajiComposer.compose(Word(g, "A").out("A", Key.UP).path("A").up()))
            // A rest back on the key counts the vowel (xaa), and the word goes on from it (ぁき).
            assertEquals("$g", "xaa", Word(g, "A").out("A", Key.UP).path("A").rest(two).up())
            assertEquals("$g", "xaki", Word(g, "A").out("A", Key.UP).path("AKI").up())
            // Twice: the turn in A registers a, the second X is W2's spill (かぁ), so ぁぁ.
            assertEquals("$g", "xaxa", Word(g, "A").out("A", Key.UP).path("A").out("A", Key.UP).path("A").up())
        }
    }

    /**
     * What [aVowelKeysFlickOutAndBackAddsTheVowel] leaves as it was: the flick
     * consonant alone or on to another cell, Y's L and the consonant keys' flicks back
     * on the key (one visit, as W2's spills there), going back to the key the stroke
     * started on (decision 6), and かぁ.
     */
    @Test
    fun theFlickBackOnTheKeyChangesNothingElse() {
        for (g in both) {
            // The vowel key's flick consonant, lifted on or past the key, or on to I.
            assertEquals("$g", "x", Word(g, "A").by(0f, -30f).up())
            assertEquals("$g", "x", Word(g, "A").out("A", Key.UP, 0.4f).up())
            assertEquals("$g", "xi", Word(g, "A").by(0f, -30f).path("I").up())
            assertEquals("$g", "xi", Word(g, "A").out("A", Key.UP, 0.4f).path("I").up())
            assertEquals("$g", "qa", Word(g, "I").by(-30f, 0f).path("A").up())
            // Y's L back on Y: one visit ("ly" has no kana), then A = la (as S → Y → L → Y → A = sla).
            assertEquals("$g", "l", Word(g, "Y").out("Y", Key.LEFT).path("Y").up())
            assertEquals("$g", "la", Word(g, "Y").out("Y", Key.LEFT).path("YA").up())
            // The consonant keys' flicks out and back on the key (F, P, W, D): the flick consonant alone.
            assertEquals("$g", "f", Word(g, "K").out("K", Key.UP).path("K").up())
            assertEquals("$g", "p", Word(g, "H").out("H", Key.UP).path("H").up())
            assertEquals("$g", "w", Word(g, "R").out("R", Key.RIGHT).path("R").up())
            assertEquals("$g", "fa", Word(g, "K").out("K", Key.UP).path("KA").up())
            // Back on the key it started on (decision 6).
            assertEquals("$g", "ko", word(g, "K", "OK"))
            assertEquals("$g", "aka", word(g, "A", "KA"))
            assertEquals("$g", "koko", word(g, "K", "OKO"))
            // かぁ (W2, not the first letter's flick).
            assertEquals("$g", "kaxa", Word(g, "K").path("A").out("A", Key.UP).path("A").up())
        }
    }

    /** Below the keys there is no letter (the bottom row's flicks there are symbols); plain flicks never spill. */
    @Test
    fun noSpillBelowOrOnPlainFlicks() {
        for (g in both) {
            val below = Word(g, "K").path("E").out("E", Key.DOWN)
            assertEquals("$g", -1, below.engine.spillCell)
            assertEquals("$g", "ko", below.path("O").up())
            val plain = Word(g, "U").by(4 * g.w, 0f)
            assertEquals("$g", -1, plain.engine.spillCell)
            assertEquals("$g", KeyAction.MozcChar('.'.code), plain.release().action)
        }
    }

    /** The spill letters: the letter flicks facing the outside of the 12 keys, and O's ー; none inward (G z M J). */
    @Test
    fun theSpillLettersAreTheOuterFlicks() {
        for (g in both) {
            val found = HashMap<String, Char>()
            for (i in g.cells.indices) {
                for (side in Key.LEFT..Key.DOWN) {
                    val c = g.cells[i]
                    val w = Word(g, g.keys[i].label)
                    // Leave the key for another cell first, so the spill is allowed.
                    val other = g.cells.indices.first { it != i && g.cells[it].role == ArteRole.VOWEL }
                    w.to(g.cells[other].centerX, g.cells[other].centerY).to(c.centerX, c.centerY)
                    val d = 0.4f * g.w
                    when (side) {
                        Key.LEFT -> w.to(g.left - d, c.centerY)
                        Key.RIGHT -> w.to(g.right + d, c.centerY)
                        Key.UP -> w.to(c.centerX, g.top - d)
                        else -> w.to(c.centerX, g.bottom + d)
                    }
                    if (w.engine.spillCell == i && w.engine.spillDirection == side) {
                        val before = w.engine.items.size
                        w.to(c.centerX, c.centerY)
                        val last = w.engine.items.last()
                        assertEquals("$g ${g.keys[i].label} $side", side, last.spill)
                        assertTrue("$g", w.engine.items.size >= before)
                        found["${g.keys[i].label}$side"] = last.letter
                    }
                }
            }
            val l = Key.LEFT
            val u = Key.UP
            val r = Key.RIGHT
            assertEquals(
                "$g",
                mapOf(
                    "A$l" to 'c', "A$u" to 'x', "K$u" to 'f', "H$u" to 'p', "H$r" to 'b', "Y$l" to 'l',
                    "T$r" to 'd', "I$l" to 'q', "R$r" to 'w', "U$l" to 'v', "O$r" to '-',
                ),
                found,
            )
        }
    }

    /** One feedback for the letter; the guide's state while out (the cell, the side, ready) and after. */
    @Test
    fun spillGuideState() {
        for (g in both) {
            val w = Word(g, "T").path("AH")
            assertEquals("$g", -1, w.engine.spillCell)
            val before = w.engine.registrations
            w.out("H", Key.RIGHT, 0.2f)
            assertEquals("$g", g.index("H"), w.engine.spillCell)
            assertEquals("$g", Key.RIGHT, w.engine.spillDirection)
            assertFalse("$g", w.engine.spillReady)
            w.out("H", Key.RIGHT, 0.4f)
            assertTrue("$g", w.engine.spillReady)
            assertEquals("$g", before, w.engine.registrations)
            w.path("E")
            assertEquals("$g", before + 1, w.engine.registrations)
            assertEquals("$g", -1, w.engine.spillCell)
            assertFalse("$g", w.engine.spillReady)
            assertEquals("$g", "tabe", w.engine.romaji())
            // The b is in the word (it ends the fixed part only once a vowel follows).
            assertEquals("$g", "tab", w.engine.items.joinToString("") { it.letter.toString().repeat(it.count) })
            // The syllable being made after the spill: ば び ぶ べ ぼ.
            val b = Word(g, "T").path("AH").out("H", Key.RIGHT).by(-0.6f * g.w, 0f)
            val map = b.engine.syllableMap().associate { g.keys[it.first].label to it.second }
            assertEquals("$g", mapOf("A" to "ば", "I" to "び", "U" to "ぶ", "E" to "べ", "O" to "ぼ"), map)
        }
    }

    /**
     * Words with spills drawn off the middles (up to 20 % of the key), at 0.33–0.48 key
     * widths out, coming back at a slant, on the full-width and docked keys. ひー on
     * the docked keys: I → O → right often bends past 45° (O registered), the O on the
     * way to ー is replaced.
     */
    @Test
    fun spillWordsSurviveOffsets() {
        val plans = mapOf(
            "taberu" to listOf("T", "A", "H", "H>", "E", "R", "U"),
            "ido" to listOf("I", "T", "T>", "O"),
            "sofa" to listOf("S", "O", "K", "K^", "A"),
            "ko-hi-" to listOf("K", "O", "O>", "H", "I", "O", "O>", "O"),
            "obu" to listOf("O", "H", "H>", "U"),
        )
        val offsets = listOf(0f, 0.1f, -0.1f, 0.2f, -0.2f)
        var checked = 0
        for (g in both) {
            for ((expected, plan) in plans) {
                for ((n, off) in offsets.withIndex()) {
                    for (depth in listOf(0.33f, 0.4f, 0.48f)) {
                        for (slant in listOf(-0.25f, 0f, 0.25f)) {
                            val w = Word(g, plan[0])
                            for ((j, step) in plan.drop(1).withIndex()) {
                                val c = g.cell(step.substring(0, 1))
                                val d = depth * g.w
                                when {
                                    step.endsWith(">") -> w.to(g.right + d, c.centerY + slant * c.height)
                                    step.endsWith("^") -> w.to(c.centerX + slant * c.width, g.top - d)
                                    else -> {
                                        val sign = if ((j + n) % 2 == 0) 1 else -1
                                        w.to(c.centerX + sign * off * c.width, c.centerY - sign * off * c.height)
                                    }
                                }
                            }
                            assertEquals("$g $expected off $off depth $depth slant $slant", expected, w.up())
                            checked++
                        }
                    }
                }
            }
        }
        assertEquals(2 * 5 * 5 * 3 * 3, checked)
    }

    // ------------------------------------------------------------ resting out there (W2, §19.7)

    /**
     * らっぱ as the owner pictures it (2026-12-19): R → A → H, up out of the keys and
     * rest there (p on arrival, 250 ms: pp, 750 ms: ppp), then back to A.
     */
    @Test
    fun restingOutThereCountsTheFlickLetter() {
        for (g in both) {
            assertEquals("$g", "rapa", Word(g, "R").path("AH").out("H", Key.UP).rest(one).path("A").up())
            assertEquals("$g", "rappa", Word(g, "R").path("AH").out("H", Key.UP).rest(two).path("A").up())
            assertEquals("$g", "rapppa", Word(g, "R").path("AH").out("H", Key.UP).rest(three).path("A").up())
            assertEquals("$g", "らっぱ", RomajiComposer.compose(Word(g, "R").path("AH").out("H", Key.UP).rest(two).path("A").up()))
            // The rest back on H (the way so far) still doubles it.
            assertEquals("$g", "rappa", Word(g, "R").path("AH").out("H", Key.UP).path("H").rest(two).path("A").up())
            // Rested on H before going out (hh): stays pp, a rest out there makes the 3rd at 750 ms.
            assertEquals("$g", "rappa", Word(g, "R").path("AH").rest(two).out("H", Key.UP).rest(two).path("A").up())
            assertEquals("$g", "rapppa", Word(g, "R").path("AH").rest(two).out("H", Key.UP).rest(three).path("A").up())
            // Too short a stop (moving on before 150 ms): coming back puts in one.
            assertEquals("$g", "rapa", Word(g, "R").path("AH").out("H", Key.UP).rest(100).path("A").up())
        }
    }

    /** Every flick letter out of the 12 keys counts by resting there, as a cell does. */
    @Test
    fun restingOutThereWorksForEveryFlickLetter() {
        // start, through, spilled from, side, then, result
        val cases = listOf(
            listOf("T", "AH", "H", Key.RIGHT, "ERU", "tabberu"), // B
            listOf("I", "T", "T", Key.RIGHT, "O", "iddo"), // D
            listOf("A", "R", "R", Key.RIGHT, "A", "awwa"), // W
            listOf("S", "OK", "K", Key.UP, "A", "soffa"), // F
            listOf("T", "H", "H", Key.UP, "A", "tppa"), // P
            listOf("K", "O", "O", Key.RIGHT, "O", "ko--"), // ー: こーー
            listOf("K", "A", "A", Key.UP, "A", "kaxxa"), // X (the vowel after it is a new visit)
            listOf("K", "A", "A", Key.LEFT, "A", "kcca"), // c
            listOf("S", "Y", "Y", Key.LEFT, "YA", "slla"), // L
            listOf("N", "I", "I", Key.LEFT, "I", "nqqi"), // Q
            listOf("K", "EU", "U", Key.LEFT, "U", "kevvu"), // v
        )
        for (g in both) {
            for (depth in listOf(0.35f, 0.45f)) {
                for (c in cases) {
                    val w = Word(g, c[0] as String).path(c[1] as String).out(c[2] as String, c[3] as Int, depth).rest(two)
                    assertEquals("$g $depth $c", 2, w.engine.spillCount)
                    assertEquals("$g $depth $c", c[5], w.path(c[4] as String).up())
                }
            }
            assertEquals("$g", "こーーひー", RomajiComposer.compose(
                Word(g, "K").path("O").out("O", Key.RIGHT).rest(two).path("HIO").out("O", Key.RIGHT).path("O").up(),
            ))
        }
    }

    /**
     * The guide while resting out there: the count of the flick letter ([spillCount]
     * for the bubble "P×2" and the band "らPP"), the ring, the timer, one feedback per
     * count from the 2nd on (the 1st was the feedback of getting far enough out).
     */
    @Test
    fun restingOutThereGuideState() {
        for (g in both) {
            val w = Word(g, "R").path("AH").out("H", Key.UP)
            assertTrue("$g", w.engine.spillReady)
            assertEquals("$g", 0, w.engine.spillCount)
            assertEquals("$g", "ra", w.engine.registeredRomajiBeforeSpill())
            assertTrue("$g", w.engine.nextDeadline() != null)
            assertTrue("$g", w.engine.restProgress(w.time) >= 0f)
            val before = w.engine.registrations
            w.rest(one)
            assertEquals("$g", 1, w.engine.spillCount)
            assertEquals("$g", before, w.engine.registrations)
            assertEquals("$g", "rap", w.engine.items.joinToString("") { it.letter.toString().repeat(it.count) })
            assertEquals("$g", "ra", w.engine.registeredRomajiBeforeSpill())
            val ring = w.engine.restProgress(w.time)
            assertTrue("$g $ring", ring > 0f && ring < 1f)
            w.restUntil(w.time - one + two)
            assertEquals("$g", 2, w.engine.spillCount)
            assertEquals("$g", before + 1, w.engine.registrations)
            assertEquals("$g", "ra", w.engine.registeredRomajiBeforeSpill())
            assertEquals("$g", "rapp", w.engine.items.joinToString("") { it.letter.toString().repeat(it.count) })
            w.restUntil(w.time - two + three)
            assertEquals("$g", 3, w.engine.spillCount)
            assertEquals("$g", before + 2, w.engine.registrations)
            // Back in: the count stays with the letter, no feedback for coming back.
            w.path("H")
            assertEquals("$g", 0, w.engine.spillCount)
            assertEquals("$g", before + 2, w.engine.registrations)
            assertEquals("$g", "rappp", w.engine.items.joinToString("") { it.letter.toString().repeat(it.count) })
            // Out again on the same side: the same letter, its count goes on (no 2nd p).
            val again = Word(g, "T").path("AH").out("H", Key.RIGHT).path("H").out("H", Key.RIGHT)
            assertEquals("$g", 1, again.engine.spillCount)
            assertEquals("$g", "tabbe", again.rest(two).path("E").up())
        }
    }

    /**
     * Lifted out there after resting (design §19.7): the rules of the lift outside stay.
     * Past the cancel distance nothing is sent (the cancel always works, the band says
     * "× 取り消し 戻ると PP"); short of it, an overshoot ending with what was counted.
     */
    @Test
    fun liftedOutThereAfterRestingKeepsTheCancelAndTheOvershoot() {
        for (g in both) {
            val far = Word(g, "R").path("AH").out("H", Key.UP, 0.7f).rest(two)
            assertEquals("$g", 2, far.engine.spillCount)
            assertTrue("$g", far.engine.cancelPending)
            assertNull("$g", far.release().action)
            // Coming back from there instead: the counted letters stay.
            assertEquals("$g", "rappa", Word(g, "R").path("AH").out("H", Key.UP, 0.7f).rest(two).path("A").up())
            // Short of the cancel: the overshoot. A consonant at the end is not sent (ら), ー is (こーー).
            val over = Word(g, "R").path("AH").out("H", Key.UP, 0.4f).rest(two)
            assertFalse("$g", over.engine.cancelPending)
            assertEquals("$g", "ra", over.up())
            val long = Word(g, "K").path("O").out("O", Key.RIGHT, 0.4f).rest(two)
            assertFalse("$g", long.engine.cancelPending)
            assertEquals("$g", "ko--", long.engine.romaji())
            assertEquals("$g", "ko--", long.up())
            val farLong = Word(g, "K").path("O").out("O", Key.RIGHT, 0.7f).rest(two)
            assertNull("$g", farLong.release().action)
        }
    }

    // ------------------------------------------------------------ the loop in a cell (W3, design §20)

    private fun loopLetters(w: Word): String = w.engine.items.filter { it.loop >= 0 }.joinToString("") { it.letter.toString().repeat(it.count) }

    /** The inward flick letters (no spill reaches them) are the loop letters: K → G, S → z, N → M, R → J. */
    @Test
    fun theLoopLettersAreTheInwardFlicks() {
        for (g in both) {
            val found = HashMap<String, Pair<Char, Int>>()
            for (i in g.cells.indices) {
                val label = g.keys[i].label
                // From a vowel key in another part of the keys (U below, A above), so the word has begun.
                val w = Word(g, if (i < 6) "U" else "A").loopIn(label)
                w.engine.items.lastOrNull { it.loop >= 0 }?.let { found[label] = it.letter to it.loop }
            }
            assertEquals(
                "$g",
                mapOf("K" to ('g' to Key.RIGHT), "S" to ('z' to Key.RIGHT), "N" to ('m' to Key.RIGHT), "R" to ('j' to Key.UP)),
                found,
            )
        }
    }

    /**
     * A loop in K S N R puts in G z M J, either way round, on both key sizes, and the
     * word goes on to the vowel (か行 → が行 in one stroke): あご, かじ, あま, あじあ,
     * まんが (M latched on N, then N → K: loop → A).
     */
    @Test
    fun aLoopPutsInTheInwardFlickLetter() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                assertEquals(m, "ago", Word(g, "A").loopIn("K", clockwise = cw).path("O").up())
                assertEquals(m, "kazi", Word(g, "K").path("A").loopIn("S", clockwise = cw).path("I").up())
                assertEquals(m, "ama", Word(g, "A").loopIn("N", clockwise = cw).path("A").up())
                assertEquals(m, "ajia", Word(g, "A").loopIn("R", clockwise = cw).path("IA").up())
                val manga = Word(g, "N").flick(0.0, 25f).path("AN").loopIn("K", clockwise = cw).path("A").up()
                assertEquals(m, "manga", manga)
                assertEquals(m, "まんが", RomajiComposer.compose(manga))
            }
        }
    }

    /** On the key the stroke starts on, a loop is the first letter's flick (as the latch): がっこう, ざっし, じ. */
    @Test
    fun aLoopOnTheFirstKey() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                val gakkou = Word(g, "K").loopIn("K", clockwise = cw).path("A").path("K").rest(two).path("OU").up()
                assertEquals(m, "gakkou", gakkou)
                assertEquals(m, "がっこう", RomajiComposer.compose(gakkou))
                assertEquals(m, "zassi", Word(g, "S").loopIn("S", clockwise = cw).path("A").path("S").rest(two).path("I").up())
                assertEquals(m, "ji", Word(g, "R").loopIn("R", clockwise = cw).path("I").up())
                // Lifted right there (even at once: the loop is no slip to undo): the letter alone.
                assertEquals(m, "g", Word(g, "K").loopIn("K", clockwise = cw).up())
                assertEquals(m, "g", Word(g, "K").loopIn("K", clockwise = cw).up(0))
                val w = Word(g, "K").loopIn("K", clockwise = cw)
                assertEquals(m, Key.RIGHT, w.engine.latchedFlick)
                assertTrue(m, w.engine.leftOrigin)
                // Again on the same key later in the word: が, then が again.
                assertEquals(m, "gaga", Word(g, "K").loopIn("K", clockwise = cw).path("A").loopIn("K", clockwise = cw).path("A").up())
            }
        }
    }

    /**
     * The loop closes at Loop.TURN_DEG (300°: about 0.85 of a circle entered on its
     * tangent); drawn on, each further full circle is one more letter (gg = っg), so
     * one and a half times round is still one letter.
     *
     * Three quarters round is short of a loop, checked where the circle ends: the turn
     * on leaving it counts as well (as the turn into the cell does), and leaving
     * counterclockwise toward O turns on the same way (about 45°, past 300° in all),
     * so only clockwise (where leaving is a reversal) goes on to "ako". The test circle
     * turns in exact 20° steps, so 300° and 360° fall on a step: the closing must not
     * hang on the Float rounding of the sum (Loop.TURN_SLACK_DEG).
     */
    @Test
    fun aSecondLoopMakesTwo() {
        assertEquals(300f, WordStrokeEngine.Loop.TURN_DEG, 0f)
        assertEquals(360f, WordStrokeEngine.Loop.REPEAT_TURN_DEG, 0f)
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                val short = Word(g, "A").loopIn("K", turns = 0.75f, clockwise = cw)
                assertEquals(m, "", loopLetters(short))
                assertEquals(m, g.index("K"), short.engine.loopCell)
                assertTrue(m, short.engine.loopProgress < 1f)
                if (cw) assertEquals(m, "ako", short.path("O").up())
                assertEquals(m, "g", loopLetters(Word(g, "A").loopIn("K", turns = 1.5f, clockwise = cw)))
                assertEquals(m, "gg", loopLetters(Word(g, "A").loopIn("K", turns = 2f, clockwise = cw)))
                assertEquals(m, "ago", Word(g, "A").loopIn("K", turns = 0.9f, clockwise = cw).path("O").up())
                assertEquals(m, "ago", Word(g, "A").loopIn("K", turns = 1.25f, clockwise = cw).path("O").up())
                assertEquals(m, "ago", Word(g, "A").loopIn("K", turns = 1.5f, clockwise = cw).path("O").up())
                val aggo = Word(g, "A").loopIn("K", turns = 2f, clockwise = cw).path("O").up()
                assertEquals(m, "aggo", aggo)
                assertEquals(m, "あっご", RomajiComposer.compose(aggo))
            }
        }
    }

    /**
     * With resting (§18.7): after the loop, still in the cell, a rest counts on (250 ms:
     * gg, 750 ms: ggg); before it, the rested kk becomes gg. On N the n stays (ん + M:
     * さんま = S → A → N, rest, loop → A), without the rest the loop is M alone (さま).
     */
    @Test
    fun restingAroundALoop() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                assertEquals(m, "aggo", Word(g, "A").loopIn("K", clockwise = cw).rest(two).path("O").up())
                assertEquals(m, "agggo", Word(g, "A").loopIn("K", clockwise = cw).rest(three).path("O").up())
                assertEquals(m, "aggo", Word(g, "A").path("K").rest(two).loopIn("K", clockwise = cw).path("O").up())
                assertEquals(m, "ago", Word(g, "A").path("K").rest(one).loopIn("K", clockwise = cw).path("O").up())
                val sanma = Word(g, "S").path("AN").rest(one).loopIn("N", clockwise = cw).path("A").up()
                assertEquals(m, "sanma", sanma)
                assertEquals(m, "さんま", RomajiComposer.compose(sanma))
                assertEquals(m, "sama", Word(g, "S").path("A").loopIn("N", clockwise = cw).path("A").up())
            }
        }
    }

    /**
     * A loop drawn over the edge of its cell (off the middle by 20 % of the key, up to
     * 0.38 of the key's shorter side round) registers none of the cells next to it:
     * the corners it made there are dropped when it closes, those after it in its box
     * are none.
     */
    @Test
    fun aLoopOverTheCellsNextToItRegistersNone() {
        val offsets = listOf(0.2f to 0f, -0.2f to 0f, 0f to 0.2f, 0f to -0.15f, 0.2f to 0.2f, -0.2f to 0.2f)
        var checked = 0
        for (g in both) {
            for (cw in listOf(true, false)) {
                for ((ox, oy) in offsets) {
                    for (radius in listOf(0.3f, 0.38f)) {
                        val m = "$g clockwise $cw ($ox, $oy) $radius"
                        assertEquals(m, "ago", Word(g, "A").loopIn("K", clockwise = cw, radius = radius, ox = ox, oy = oy).path("O").up())
                        assertEquals(m, "kazi", Word(g, "K").path("A").loopIn("S", clockwise = cw, radius = radius, ox = ox, oy = oy).path("I").up())
                        assertEquals(m, "ama", Word(g, "A").loopIn("N", clockwise = cw, radius = radius, ox = ox, oy = oy).path("A").up())
                        checked += 3
                    }
                }
            }
        }
        assertEquals(2 * 2 * 6 * 2 * 3, checked)
    }

    /**
     * On the docked keys a loop in R or K may reach past the spill distance out of the
     * 12 keys (R → right = W, K → up = F): the loop wins, no spill (out there it still
     * counts as the cell next to it).
     */
    @Test
    fun aLoopOverTheEdgeOfTheKeysIsNoSpill() {
        val g = docked
        for (cw in listOf(true, false)) {
            for (inset in listOf(3f, 5f)) {
                val m = "clockwise $cw inset $inset"
                val r = g.cell("R")
                assertEquals(m, "ajia", Word(g, "A").loopIn("R", clockwise = cw, radius = 0.44f, ox = (g.right - inset - r.centerX) / r.width).path("IA").up())
                val k = g.cell("K")
                assertEquals(m, "tago", Word(g, "T").path("A").loopIn("K", clockwise = cw, radius = 0.44f, oy = (g.top + inset - k.centerY) / k.height).path("O").up())
            }
        }
    }

    /**
     * Back and forth between two cells, the hairpins rounded the same way round each
     * time (an oval): no loop, the box is a key long (K → A → K → A …).
     */
    @Test
    fun roundedHairpinsAreNoLoop() {
        for (g in both) {
            for (rr in listOf(4f, 8f, 12f)) {
                val ak = oval(g, "A", "K", 4, rr)
                assertEquals("$g $rr", "", loopLetters(ak))
                assertEquals("$g $rr", "akaka", ak.up())
                assertEquals("$g $rr", "", loopLetters(oval(g, "K", "H", 4, rr)))
            }
        }
    }

    /** Back and forth between [a] and [b] (one row) [n] times on two lanes [rr] apart, turning round half circles the same way each time. */
    private fun oval(g: Grid, a: String, b: String, n: Int, rr: Float): Word {
        val ca = g.cell(a)
        val cb = g.cell(b)
        val w = Word(g, a)
        val cy = ca.centerY
        w.to(ca.centerX, cy - rr)
        var lane = 0
        for (i in 0 until n) {
            val tx = if (i % 2 == 0) cb.centerX else ca.centerX
            w.to(tx, if (lane == 0) cy - rr else cy + rr)
            for (k in 1..12) {
                val angle = PI * k / 12
                val px = if (i % 2 == 0) tx + rr * sin(angle) else tx - rr * sin(angle)
                val py = if (i % 2 == 0) cy - rr * cos(angle) else cy + rr * cos(angle)
                w.time += 8
                w.x = px.toFloat()
                w.y = py.toFloat()
                w.engine.move(w.x, w.y, w.time)
            }
            lane = 1 - lane
        }
        return w
    }

    /** No loop in a cell without an inward flick letter, nor of the wrong size (a finger rolling, a circle wider than a key). */
    @Test
    fun noLoopWithoutALetterOrAtTheWrongSize() {
        for (g in both) {
            for (label in listOf("H", "T", "Y", "A", "E")) {
                assertEquals("$g $label", "", loopLetters(Word(g, "K").path("O").loopIn(label)))
            }
            assertEquals("$g", "", loopLetters(Word(g, "A").loopIn("K", radius = 0.06f)))
            assertEquals("$g", "", loopLetters(Word(g, "A").loopIn("K", radius = 0.55f)))
            assertEquals("$g", "g", loopLetters(Word(g, "A").loopIn("K", radius = 0.42f)))
        }
    }

    /**
     * The guide while a loop turns (§20): the cell, the progress growing toward 1, the
     * way round, the letter's side, how many it would make and the word before it
     * (band "あG"); closed, one feedback and the letter in the word; a second loop shows
     * ×2, as does a loop after a rested kk.
     */
    @Test
    fun loopGuideState() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                val w = Word(g, "A").loopIn("K", turns = 0.6f, clockwise = cw)
                val e = w.engine
                assertEquals(m, g.index("K"), e.loopCell)
                val p1 = e.loopProgress
                assertTrue("$m $p1", p1 >= WordStrokeEngine.Loop.SHOW_FRACTION && p1 < 1f)
                assertEquals(m, cw, e.loopClockwise)
                assertEquals(m, Key.RIGHT, e.loopSide)
                assertEquals(m, 1, e.loopCount)
                assertEquals(m, "a", e.registeredRomajiBeforeLoop())
                w.loopIn("K", turns = 0.1f, clockwise = cw)
                assertTrue(m, e.loopProgress > p1)
                val before = e.registrations
                w.loopIn("K", turns = 0.2f, clockwise = cw)
                assertEquals(m, -1, e.loopCell)
                assertEquals(m, -1f, e.loopProgress, 0f)
                assertEquals(m, before + 1, e.registrations)
                assertEquals(m, "ag", e.items.joinToString("") { it.letter.toString().repeat(it.count) })
                assertEquals(m, Key.RIGHT, e.items.last().loop)
                assertEquals(m, "a", e.registeredRomaji())
                // Round again: toward a second one.
                w.loopIn("K", turns = 0.7f, clockwise = cw)
                assertEquals(m, g.index("K"), e.loopCell)
                assertEquals(m, 2, e.loopCount)
                assertEquals(m, "a", e.registeredRomajiBeforeLoop())
                // After a rested kk: gg.
                val kk = Word(g, "A").path("K").rest(two).loopIn("K", turns = 0.5f, clockwise = cw)
                assertEquals(m, g.index("K"), kk.engine.loopCell)
                assertEquals(m, 2, kk.engine.loopCount)
                assertEquals(m, "a", kk.engine.registeredRomajiBeforeLoop())
                // On the first key, before it has left: the band shows the letter alone.
                val first = Word(g, "K").loopIn("K", turns = 0.6f, clockwise = cw)
                assertEquals(m, g.index("K"), first.engine.loopCell)
                assertFalse(m, first.engine.leftOrigin)
                assertEquals(m, "", first.engine.registeredRomajiBeforeLoop())
            }
        }
    }
}
