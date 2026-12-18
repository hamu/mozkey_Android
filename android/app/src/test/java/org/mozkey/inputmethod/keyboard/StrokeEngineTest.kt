package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Synthetic paths over the アルテ 12-key area in "pixels" with 1 px = 1 dp and the
 * default flick threshold (18 dp), unless a case says otherwise. The keys are placed
 * as KeyboardView.placeKeys does (5 equal columns, 3 dp gaps). Most cases run on the
 * full-width keyboard (keys about 70 × 54 dp) and the 60 % side dock (42 × 54 dp).
 */
class StrokeEngineTest {

    /** The アルテ keys of the real layout, placed with [w] × [h] key slots. */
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
    }

    /** A touch being drawn: straight lines in [step] px steps, [dt] ms apart. */
    private class Stroke(
        val grid: Grid, key: String, flick: Float = 18f, dx: Float = 0f, dy: Float = 0f, dwell: Boolean = false,
    ) {
        val engine: StrokeEngine
        var x: Float
        var y: Float
        var time = 1000L
        var everLatched = false
        val seen = HashSet<Int>()

        init {
            val origin = grid.index(key)
            engine = StrokeEngine(grid.cells, origin, StrokeEngine.Thresholds(flick, 1f, dwell))
            x = grid.cells[origin].centerX + dx
            y = grid.cells[origin].centerY + dy
            engine.down(x, y, time)
        }

        fun to(tx: Float, ty: Float, step: Float = 2f, dt: Long = 8): Stroke {
            val steps = ceil(hypot(tx - x, ty - y) / step).toInt().coerceAtLeast(1)
            val sx = x
            val sy = y
            for (i in 1..steps) {
                time += dt
                engine.move(sx + (tx - sx) * i / steps, sy + (ty - sy) * i / steps, time)
                if (engine.latchedFlick >= 0) everLatched = true
                if (engine.target >= 0) seen.add(engine.target)
            }
            x = tx
            y = ty
            return this
        }

        fun by(dx: Float, dy: Float, step: Float = 2f, dt: Long = 8) = to(x + dx, y + dy, step, dt)

        fun toCell(label: String, step: Float = 2f, dt: Long = 8): Stroke =
            grid.cell(label).let { to(it.centerX, it.centerY, step, dt) }

        /** A flick of [length] px at [degrees] (counterclockwise from east, y up). */
        fun flick(degrees: Double, length: Float = 30f): Stroke {
            val a = Math.toRadians(degrees)
            return by((length * cos(a)).toFloat(), (-length * sin(a)).toFloat())
        }

        /** The finger rests [ms] (the view's timer ticks the engine). */
        fun rest(ms: Long): Stroke {
            time += ms
            engine.tick(time)
            return this
        }

        /** The finger rests [ms] without a tick (no event until the next move). */
        fun still(ms: Long): Stroke {
            time += ms
            return this
        }

        /** Lifts the finger [afterMs] after the last point. */
        fun up(afterMs: Long = 100): String = engine.release(time + afterMs).romaji
    }

    private val standard = Grid(70f, 54f)
    private val docked = Grid(42f, 54f)
    private val both = listOf(standard, docked)

    private fun stroke(g: Grid, key: String, flick: Float = 18f, dwell: Boolean = false) =
        Stroke(g, key, flick, dwell = dwell)

    // ------------------------------------------------------------ taps and flicks

    @Test
    fun tapAndFlickConsonants() {
        for (g in both) {
            assertEquals("$g", "k", stroke(g, "K").by(5f, -4f).up())
            assertEquals("$g", "g", stroke(g, "K").by(30f, 0f).up())
            assertEquals("$g", "f", stroke(g, "K").by(0f, -30f).up())
            assertEquals("$g", "p", stroke(g, "H").by(0f, -30f).up())
            assertEquals("$g", "b", stroke(g, "H").by(30f, 0f).up())
            assertEquals("$g", "z", stroke(g, "S").by(30f, 0f).up())
            assertEquals("$g", "d", stroke(g, "T").by(30f, 0f).up())
            assertEquals("$g", "m", stroke(g, "N").by(30f, 0f).up())
            assertEquals("$g", "j", stroke(g, "R").by(0f, -30f).up())
            assertEquals("$g", "w", stroke(g, "R").by(30f, 0f).up())
            assertEquals("$g", "l", stroke(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "y", stroke(g, "Y").by(3f, 3f).up())
        }
    }

    @Test
    fun directionsWithoutAFlickFallBackToTheKey() {
        for (g in both) {
            // Released short of any vowel: the consonant (decision 4).
            assertEquals("$g", "s", stroke(g, "S").by(-25f, 0f).up())
            assertEquals("$g", "k", stroke(g, "K").by(0f, 25f).up())
        }
    }

    @Test
    fun tiltedFlicksStillLatch() {
        for (g in both) {
            for (tilt in listOf(-30.0, -20.0, -10.0, 10.0, 20.0, 30.0)) {
                assertEquals("$g $tilt", "g", stroke(g, "K").flick(tilt).up())
                assertEquals("$g $tilt", "f", stroke(g, "K").flick(90.0 + tilt).up())
                assertEquals("$g $tilt", "p", stroke(g, "H").flick(90.0 + tilt).up())
                assertEquals("$g $tilt", "w", stroke(g, "R").flick(tilt).up())
                assertEquals("$g $tilt", "d", stroke(g, "T").flick(tilt).up())
            }
            for (tilt in listOf(-10.0, 10.0)) assertEquals("$g $tilt", "m", stroke(g, "N").flick(tilt).up())
            // R up toward the left is bounded by the direction of A (128° on the docked keys).
            for (tilt in listOf(-30.0, -20.0, -10.0, 10.0)) assertEquals("$g $tilt", "j", stroke(g, "R").flick(90.0 + tilt).up())
        }
    }

    // ---------------------------------------------- strokes never start as flicks

    /**
     * Design §2.3, fixed as an invariant: a straight stroke from a consonant key (or Y)
     * toward any of its targets never latches a flick consonant, and enters
     * consonant + vowel (or + y). Checked on the full width, the 60 % dock, wider /
     * narrower and shorter / taller keys, from the middle of the key and from points
     * off the middle, with small, default and large flick thresholds.
     */
    @Test
    fun strokesTowardTargetsNeverLatchAFlick() {
        val grids = listOf(standard, docked, Grid(78f, 54f), Grid(56f, 54f), Grid(78f, 38f), Grid(42f, 81f))
        val offsets = listOf(
            0f to 0f, 0.25f to 0f, -0.25f to 0f, 0f to 0.25f, 0f to -0.25f,
            0.25f to 0.25f, -0.25f to -0.25f, 0.25f to -0.25f, -0.25f to 0.25f,
        )
        for (g in grids) {
            for (origin in g.cells.indices) {
                val start = g.cells[origin]
                if (start.role == ArteRole.VOWEL) continue
                val probe = StrokeEngine(g.cells, origin, StrokeEngine.Thresholds(18f, 1f))
                for (target in g.cells.indices) {
                    if (!probe.isTarget(target)) continue
                    // Y → I is a plain "i" (い), not "yi" (owner's decision of 2026-12-18).
                    val expected = if (start.letter == 'y' && g.cells[target].letter == 'i') "i"
                        else "${start.letter}${g.cells[target].letter}"
                    for ((ox, oy) in offsets) {
                        for (flick in listOf(6f, 18f, 27f)) {
                            val s = Stroke(g, g.keys[origin].label, flick, ox * g.w, oy * g.h)
                            s.toCell(g.keys[target].label)
                            val what = "$g ${g.keys[origin].label}→${g.keys[target].label} ($ox, $oy) flick $flick"
                            assertFalse(what, s.everLatched)
                            assertEquals(what, expected, s.up())
                        }
                    }
                }
            }
        }
    }

    /**
     * Why the target rule is needed: the plain 4-way rule (|dx| ≥ |dy| = sideways)
     * would take N → O for N's right flick (M) on wide keys and R → A for R's up flick
     * (J) on the docked keys.
     */
    @Test
    fun fourWayRuleAloneWouldTakeStrokesForFlicks() {
        fun fourWay(g: Grid, from: String, to: String): Int {
            val dx = g.cell(to).centerX - g.cell(from).centerX
            val dy = g.cell(to).centerY - g.cell(from).centerY
            return if (abs(dx) >= abs(dy)) (if (dx < 0) Key.LEFT else Key.RIGHT) else (if (dy < 0) Key.UP else Key.DOWN)
        }
        assertEquals(Key.RIGHT, fourWay(standard, "N", "O"))
        assertEquals(Key.UP, fourWay(docked, "R", "A"))
        for (g in both) {
            assertEquals("$g", "no", stroke(g, "N").toCell("O").up())
            assertEquals("$g", "ra", stroke(g, "R").toCell("A").up())
        }
    }

    // -------------------------------------------------- flick consonant + vowel

    @Test
    fun flickConsonantThenVowel() {
        for (g in both) {
            assertEquals("$g", "gi", stroke(g, "K").by(25f, 0f).toCell("I").up())
            assertEquals("$g", "fa", stroke(g, "K").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "mo", stroke(g, "N").by(25f, 0f).toCell("O").up())
            assertEquals("$g", "ja", stroke(g, "R").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "we", stroke(g, "R").by(25f, 0f).toCell("E").up())
            assertEquals("$g", "dy", stroke(g, "T").by(25f, 0f).toCell("Y").up())
            assertEquals("$g", "zu", stroke(g, "S").by(25f, 0f).toCell("U").up())
            assertEquals("$g", "gy", stroke(g, "K").by(25f, 0f).toCell("Y").up())
        }
    }

    @Test
    fun latchSurvivesPassingThroughTheTapZone() {
        for (g in both) {
            // §3.4-2: after a right flick, the way to I passes ~14 dp from the touch-down point.
            assertEquals("$g", "gi", stroke(g, "K").by(20f, 0f).by(-10f, 8f).toCell("I").up())
        }
    }

    @Test
    fun turningToAnotherFlickOnTheKeyMovesTheLatch() {
        for (g in both) {
            assertEquals("$g", "f", stroke(g, "K").by(22f, 0f).by(-20f, -22f).up())
            assertEquals("$g", "fa", stroke(g, "K").by(22f, 0f).by(-20f, -22f).toCell("A").up())
        }
    }

    @Test
    fun restingInTheTapZoneRemovesTheLatch() {
        for (g in both) {
            assertEquals("$g", "ki", stroke(g, "K").by(25f, 0f).by(-25f, 0f).rest(130).toCell("I").up())
            // Without a tick the next move applies it.
            assertEquals("$g", "ki", stroke(g, "K").by(25f, 0f).by(-25f, 0f).still(130).toCell("I").up())
            assertEquals("$g", "gi", stroke(g, "K").by(25f, 0f).by(-25f, 0f).rest(60).toCell("I").up())
            // Moving slowly through the tap zone is not resting.
            val k = g.cell("K")
            assertEquals("$g", "gi", stroke(g, "K").by(25f, 0f).to(k.centerX - 5f, k.centerY + 5f, step = 0.5f).toCell("I").up())
        }
    }

    @Test
    fun unlatchDeadlineForTheTimer() {
        val s = stroke(standard, "K").by(25f, 0f)
        assertNull(s.engine.nextDeadline()) // outside the tap zone: nothing pending
        s.by(-25f, 0f)
        val deadline = s.engine.nextDeadline()!!
        assertTrue(deadline in s.time..s.time + StrokeEngine.UNLATCH_DWELL_MS)
        assertFalse(s.engine.tick(deadline - 1))
        assertEquals(Key.RIGHT, s.engine.latchedFlick)
        assertTrue(s.engine.tick(deadline))
        assertEquals(-1, s.engine.latchedFlick)
        assertNull(s.engine.nextDeadline())
    }

    @Test
    fun releaseInTheTapZoneIsTheTap() {
        for (g in both) {
            assertEquals("$g", "k", stroke(g, "K").by(25f, 0f).by(-24f, 0f).up())
            assertEquals("$g", "k", stroke(g, "K").toCell("I").toCell("K").up())
        }
    }

    // ------------------------------------------------------------------- targets

    @Test
    fun consonantCellsAndOutsideAreNotTargets() {
        for (g in both) {
            assertEquals("$g", "g", stroke(g, "K").toCell("H").up())
            assertEquals("$g", "g", stroke(g, "K").by(60f, 0f).up())
            assertEquals("$g", "k", stroke(g, "K").toCell("S").up())
            assertEquals("$g", "k", stroke(g, "K").toCell("N").up())
            assertEquals("$g", "k", stroke(g, "K").by(-200f, 0f).up())
            assertEquals("$g", "k", stroke(g, "K").by(0f, 300f).up())
        }
    }

    @Test
    fun theReleaseCellDecides() {
        for (g in both) {
            // Diagonals over consonant cells (H → I crosses S).
            assertEquals("$g", "hi", stroke(g, "H").toCell("I").up())
            assertEquals("$g", "hu", stroke(g, "H").toCell("U").up())
            assertEquals("$g", "ta", stroke(g, "T").toCell("A").up())
            // K → U grazes the core of I on the way; only where the finger lifts counts.
            val s = stroke(g, "K").toCell("U")
            assertTrue("$g", g.index("I") in s.seen)
            assertEquals("$g", "ku", s.up())
        }
    }

    @Test
    fun everyConsonantWithEveryVowel() {
        for (g in both) {
            for (c in listOf("K", "H", "S", "T", "N", "R")) {
                for (v in listOf("A", "I", "U", "E", "O", "Y")) {
                    assertEquals("$g $c→$v", "${c.lowercase()}${v.lowercase()}", stroke(g, c).toCell(v).up())
                }
            }
            for (v in listOf("A", "I", "U", "E", "O")) {
                // Y → I is a plain "i" (い), not "yi" (owner's decision of 2026-12-18).
                val expected = if (v == "I") "i" else "y${v.lowercase()}"
                assertEquals("$g Y→$v", expected, stroke(g, "Y").toCell(v).up())
            }
        }
    }

    @Test
    fun hysteresisAtTheCellBorder() {
        for (g in both) {
            val i = g.cell("I")
            val u = g.cell("U")
            // In the gap below I: still I.
            stroke(g, "K").toCell("I").to(i.centerX, i.area.bottom + 2f).let {
                assertEquals("$g", g.index("I"), it.engine.target)
                assertEquals("$g", "ki", it.up())
            }
            // Past I's margin but short of U's core: no target.
            stroke(g, "K").toCell("I").to(i.centerX, u.area.top + 5f).let {
                assertEquals("$g", -1, it.engine.target)
                assertEquals("$g", "k", it.up())
            }
            // In U's core.
            stroke(g, "K").toCell("I").to(i.centerX, u.area.top + 15f).let {
                assertEquals("$g", g.index("U"), it.engine.target)
                assertEquals("$g", "ku", it.up())
            }
        }
    }

    @Test
    fun aStrokeThatJustArrivedIsKept() {
        for (g in both) {
            assertEquals("$g", "ku", stroke(g, "K").toCell("U", step = 6f).up(0))
            assertEquals("$g", "ki", stroke(g, "K").toCell("I", step = 6f).up(0))
            assertEquals("$g", "ku", stroke(g, "K").toCell("U").up(0))
        }
    }

    @Test
    fun aSlipWhileLiftingIsUndone() {
        for (g in both) {
            val i = g.cell("I")
            val u = g.cell("U")
            fun slipToU(after: Long) = stroke(g, "K").toCell("I").to(i.centerX, i.area.bottom - 2f)
                .rest(200).to(i.centerX, u.area.top + 12f, dt = 4).up(after)
            assertEquals("$g", "ki", slipToU(5))
            assertEquals("$g", "ku", slipToU(60))
            // Straight from K into the left part of I: going to I's middle first and then
            // left would be a corner in I, which registers I in Phase 2 (design §6.2).
            fun slipOff(after: Long) = stroke(g, "K").to(i.area.left + 3f, i.centerY)
                .rest(200).to(i.area.left - 8f, i.centerY, dt = 4).up(after)
            assertEquals("$g", "ki", slipOff(5))
            assertEquals("$g", "k", slipOff(60))
        }
    }

    // ------------------------------------------------------------------------- Y

    @Test
    fun yIsATargetAfterAConsonantOnly() {
        for (g in both) {
            val k = StrokeEngine(g.cells, g.index("K"), StrokeEngine.Thresholds(18f, 1f))
            assertEquals("$g", listOf("A", "Y", "I", "U", "E", "O").map(g::index), k.targets())
            val y = StrokeEngine(g.cells, g.index("Y"), StrokeEngine.Thresholds(18f, 1f))
            assertEquals("$g", listOf("A", "I", "U", "E", "O").map(g::index), y.targets())
            assertEquals("$g", "ky", stroke(g, "K").toCell("Y").up())
            assertEquals("$g", "ya", stroke(g, "Y").toCell("A").up())
            assertEquals("$g", "yo", stroke(g, "Y").toCell("O").up())
        }
    }

    @Test
    fun yToIIsAPlainI() {
        for (g in both) {
            // Owner's check 2026-12-18: Y → I enters い, not yい.
            val s = stroke(g, "Y").toCell("I")
            assertEquals("$g", g.index("I"), s.engine.target)
            assertEquals("$g", "i", s.engine.romaji())
            assertEquals("$g", "i", s.engine.romajiAt(g.index("I")))
            assertEquals("$g", "い", ArteKana.preview(s.engine.romajiAt(g.index("I"))))
            assertEquals("$g", "i", s.up())
            assertEquals("$g", "i", stroke(g, "Y").toCell("I").engine.release(null).romaji)
            assertEquals(
                "$g",
                KeyAction.MozcChar('i'.code),
                stroke(g, "Y").toCell("I").let { it.engine.release(it.time + 100).action },
            )
            // The other vowels, the Y tap and consonant → Y are unchanged.
            val y = StrokeEngine(g.cells, g.index("Y"), StrokeEngine.Thresholds(18f, 1f))
            assertEquals("$g", listOf("ya", "i", "yu", "ye", "yo"), y.targets().map(y::romajiAt))
            assertEquals("$g", "y", stroke(g, "Y").up())
            assertEquals("$g", "ky", stroke(g, "K").toCell("Y").up())
            assertEquals("$g", "ki", stroke(g, "K").toCell("I").up())
        }
    }

    @Test
    fun yLeftFlickDoesNotStroke() {
        for (g in both) {
            // Decision 6: Y's L is a plain flick, also when the finger then goes to a vowel.
            val s = stroke(g, "Y").by(-25f, 0f)
            assertEquals("$g", Key.LEFT, s.engine.latchedFlick)
            assertEquals("$g", emptyList<Int>(), s.engine.targets())
            assertEquals("$g", "l", s.toCell("A").up())
        }
    }

    // ---------------------------------------------------- dwell registration

    @Test
    fun dwellRegistrationIsOffByDefault() {
        for (g in both) {
            // Off I straight on downward (through U and off the keyboard): turning left in I
            // would be a corner, which registers I in Phase 2 without any dwelling.
            assertEquals("$g", "k", stroke(g, "K").toCell("I").rest(160).by(0f, 200f).up())
        }
    }

    @Test
    fun dwellRegistration() {
        for (g in both) {
            assertEquals("$g", "ki", stroke(g, "K", dwell = true).toCell("I").rest(160).by(-200f, 0f).up())
            assertEquals("$g", "ki", stroke(g, "K", dwell = true).toCell("I").rest(160).by(0f, 200f).up())
            // Without a corner (straight on downward), a short rest registers nothing.
            assertEquals("$g", "k", stroke(g, "K", dwell = true).toCell("I").rest(100).by(0f, 200f).up())
            // A release back on the key cancels it.
            assertEquals("$g", "k", stroke(g, "K", dwell = true).toCell("I").rest(160).toCell("K").up())
            // Phase 2: a registered vowel is vowel 1 of a swipe, so U is added (き + う).
            assertEquals("$g", "kiu", stroke(g, "K", dwell = true).toCell("I").rest(160).toCell("U").up())
        }
    }

    // ------------------------------------------------------- state and actions

    @Test
    fun stateShownByTheGuide() {
        val g = standard
        val s = stroke(g, "K")
        assertTrue(s.engine.atRest)
        assertEquals("k", s.engine.romaji())
        s.by(25f, 0f)
        assertEquals(Key.RIGHT, s.engine.latchedFlick)
        assertFalse(s.engine.leftOrigin)
        assertEquals('g', s.engine.consonant)
        assertEquals("g", s.engine.romaji())
        s.toCell("I")
        assertTrue(s.engine.leftOrigin)
        assertEquals(g.index("I"), s.engine.target)
        assertEquals("gi", s.engine.romaji())
        assertEquals("ga", s.engine.romajiAt(g.index("A")))
        assertEquals("gy", s.engine.romajiAt(g.index("Y")))
        assertEquals("ぎ", ArteKana.preview(s.engine.romaji()))
    }

    @Test
    fun anotherFingerCommitsWithoutTheReleaseUndo() {
        for (g in both) {
            val s = stroke(g, "K").toCell("I")
            assertEquals("$g", "ki", s.engine.release(null).romaji)
        }
    }

    @Test
    fun actions() {
        assertEquals(KeyAction.MozcChar('k'.code), stroke(standard, "K").engine.release(1100).action)
        assertEquals(
            KeyAction.MozcSequence(intArrayOf('k'.code, 'i'.code)),
            stroke(standard, "K").toCell("I").let { it.engine.release(it.time + 100).action },
        )
        assertEquals(KeyAction.MozcSequence(intArrayOf('g'.code, 'y'.code)), StrokeEngine.actionFor("gy"))
    }
}
