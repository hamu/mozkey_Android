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
import kotlin.random.Random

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

        /** Toward the middle of [label] in about 3 px steps, each point off by up to [amp] px. */
        fun toCellShaky(label: String, random: Random, amp: Float = 1f): Stroke {
            val c = grid.cell(label)
            val sx = x
            val sy = y
            val n = (hypot(c.centerX - sx, c.centerY - sy) / 3f).toInt().coerceAtLeast(1)
            for (i in 1..n) {
                to(
                    sx + (c.centerX - sx) * i / n + random.nextFloat() * 2f * amp - amp,
                    sy + (c.centerY - sy) * i / n + random.nextFloat() * 2f * amp - amp,
                    step = 10f,
                )
            }
            return this
        }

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

        /** Lifts the finger like [up] and returns the action. */
        fun upAction(afterMs: Long = 100): KeyAction = engine.release(time + afterMs).action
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

    // ------------------------- flick consonants of Y and the vowel keys (design §16)

    /**
     * Decision 6 revised (owner's request of 2026-12-18): Y's L goes on to a vowel like
     * the consonant keys' flicks (la = ぁ). Replaces Phase 1's `yLeftFlickDoesNotStroke`,
     * which fixed the old decision (Y → L → A = "l").
     */
    @Test
    fun yLeftFlickStrokes() {
        for (g in both) {
            val s = stroke(g, "Y").by(-25f, 0f)
            assertEquals("$g", Key.LEFT, s.engine.latchedFlick)
            assertEquals("$g", listOf("A", "I", "U", "E", "O").map(g::index), s.engine.targets())
            assertEquals("$g", "la", s.toCell("A").up())
            for (v in "AIUEO") {
                assertEquals("$g $v", "l${v.lowercaseChar()}", stroke(g, "Y").by(-30f, 0f).toCell(v.toString()).up())
            }
            // The L flick alone is as before.
            assertEquals("$g", "l", stroke(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "l", stroke(g, "Y").by(-200f, 0f).up())
            assertEquals("$g", "ぁ", ArteKana.preview(stroke(g, "Y").by(-30f, 0f).toCell("A").engine.romaji()))
        }
    }

    /** The vowel keys' taps and plain flicks are exactly what they were (the view's 4-way rule). */
    @Test
    fun vowelKeysPlainFlicksAreUnchanged() {
        val period = KeyAction.MozcChar('.'.code)
        val wave = KeyAction.MozcAsIs("〜")
        for (g in both) {
            assertEquals("$g", "a", stroke(g, "A").by(3f, 3f).up())
            assertEquals("$g", "x", stroke(g, "A").by(0f, -30f).up())
            assertEquals("$g", "x", stroke(g, "A").by(0f, -200f).up())
            assertEquals("$g", "c", stroke(g, "A").by(-30f, 0f).up())
            // Directions without a flick fall back to the vowel.
            assertEquals("$g", "a", stroke(g, "A").by(30f, 0f).up())
            assertEquals("$g", "a", stroke(g, "A").by(0f, 25f).up())
            assertEquals("$g", "q", stroke(g, "I").by(-30f, 0f).up())
            assertEquals("$g", "i", stroke(g, "I").by(0f, 30f).up())
            assertEquals("$g", "v", stroke(g, "U").by(-30f, 0f).up())
            assertEquals("$g", "u", stroke(g, "U").by(0f, -25f).up())
            assertEquals("$g", period, stroke(g, "U").by(30f, 0f).upAction())
            // U → E is the 。 flick (decision 3), also all the way to E's middle.
            assertEquals("$g", period, stroke(g, "U").toCell("E").upAction())
            assertEquals("$g", wave, stroke(g, "U").by(0f, 30f).upAction())
            // A plain flick never offers targets.
            val s = stroke(g, "U").by(30f, 0f)
            assertEquals("$g", Key.RIGHT, s.engine.plainDirection)
            assertEquals("$g", emptyList<Int>(), s.engine.targets())
            assertEquals("$g", -1, stroke(g, "U").by(3f, 3f).engine.plainDirection)
            assertEquals("$g", -1, stroke(g, "U").by(-30f, 0f).engine.plainDirection)
        }
    }

    /**
     * Every straight flick from A, I, U (all directions, short to long, several key sizes
     * and thresholds) enters what the plain flick did: a flick ending in no vowel cell
     * never becomes a stroke. Exactly diagonal angles are left out (|dx| = |dy|: the
     * 4-way rule's tie depends on rounding along the path), and so are the short
     * 78 × 38 keys, where a long diagonal left flick from I / U ends in the vowel cell
     * above or below (a stroke there by design).
     */
    @Test
    fun straightFlicksFromVowelKeysMatchThePlainRule() {
        for (g in listOf(standard, docked, Grid(78f, 54f), Grid(56f, 54f), Grid(42f, 81f))) {
            for (label in listOf("A", "I", "U")) {
                val index = g.index(label)
                val key = g.keys[index]
                for (flick in listOf(6f, 18f, 27f)) {
                    for (deg in 0 until 360 step 3) {
                        if (deg % 45 == 0) continue
                        for (length in listOf(4f, 10f, 17f, 25f, 40f, 90f, 220f)) {
                            val a = Math.toRadians(deg.toDouble())
                            val dx = (length * cos(a)).toFloat()
                            val dy = (-length * sin(a)).toFloat()
                            val expected = if (abs(dx) < flick && abs(dy) < flick) {
                                key.action
                            } else {
                                val dir = if (abs(dx) >= abs(dy)) (if (dx < 0) Key.LEFT else Key.RIGHT)
                                    else (if (dy < 0) Key.UP else Key.DOWN)
                                key.flicks.getOrNull(dir)?.action ?: key.action
                            }
                            val what = "$g $label flick $flick $deg° $length"
                            assertEquals(what, expected, Stroke(g, label, flick).by(dx, dy).upAction())
                        }
                    }
                }
            }
        }
    }

    @Test
    fun vowelKeyFlickConsonantThenVowel() {
        for (g in both) {
            val a = g.cell("A")
            val i = g.cell("I")
            val u = g.cell("U")
            // X: up out of A (over the candidate bar), then to a vowel; back to A = xa.
            for (v in "AIUEO") {
                val what = "$g X→$v"
                assertEquals(what, "x${v.lowercaseChar()}", stroke(g, "A").to(a.centerX, a.area.top - 15f).toCell(v.toString()).up())
            }
            assertEquals("$g", "ぁ", ArteKana.preview(stroke(g, "A").to(a.centerX, a.area.top - 15f).toCell("A").engine.romaji()))
            // c: left out of A.
            for (v in "AIUEO") {
                assertEquals("$g c→$v", "c${v.lowercaseChar()}", stroke(g, "A").to(a.area.left - 20f, a.centerY).toCell(v.toString()).up())
            }
            // Q from I, v from U (both their own cell once they have left it).
            for (v in "AIUEO") {
                assertEquals("$g Q→$v", "q${v.lowercaseChar()}", stroke(g, "I").to(i.area.left - 20f, i.centerY).toCell(v.toString()).up())
                assertEquals("$g v→$v", "v${v.lowercaseChar()}", stroke(g, "U").to(u.area.left - 20f, u.centerY).toCell(v.toString()).up())
            }
            // Y after the vowel keys' consonants: xy, cy, vy — not after Q (no "qy…" row).
            assertEquals("$g", "xy", stroke(g, "A").to(a.centerX, a.area.top - 15f).toCell("Y").up())
            assertEquals("$g", "cy", stroke(g, "A").to(a.area.left - 20f, a.centerY).toCell("Y").up())
            val q = stroke(g, "I").to(i.area.left - 20f, i.centerY)
            assertFalse("$g", g.index("Y") in q.engine.targets())
            assertEquals("$g", "q", q.toCell("Y").up())
        }
    }

    @Test
    fun vowelKeyOwnCellIsATargetOnlyAfterLeavingIt() {
        for (g in both) {
            // X latched while still on A: A is no target, and back in the middle = the tap.
            val s = stroke(g, "A").by(0f, -20f)
            assertEquals("$g", Key.UP, s.engine.latchedFlick)
            assertFalse("$g", s.engine.leftOrigin)
            assertFalse("$g", g.index("A") in s.engine.targets())
            assertEquals("$g", "a", s.by(0f, 20f).up())
            // Out of A and back: xa, also in the tap zone (A is the target then).
            val a = g.cell("A")
            val back = stroke(g, "A").to(a.centerX, a.area.top - 15f)
            assertTrue("$g", back.engine.leftOrigin)
            assertTrue("$g", g.index("A") in back.engine.targets())
            back.to(a.centerX, a.centerY)
            assertEquals("$g", g.index("A"), back.engine.target)
            assertEquals("$g", "xa", back.up())
            // Released over the candidate bar or beside the keys: the flick consonant alone.
            assertEquals("$g", "x", stroke(g, "A").to(a.centerX, a.area.top - 40f).up())
        }
    }

    @Test
    fun vowelKeyLatchFollowsThePlainRuleOnTheKey() {
        val period = KeyAction.MozcChar('.'.code)
        for (g in both) {
            // U: v, then toward 。 while still on U: the plain 。 flick again.
            assertEquals("$g", period, stroke(g, "U").by(-22f, 0f).by(44f, 0f).upAction())
            // A: X, then toward the right (no flick there): X stays (on the way to a vowel).
            val s = stroke(g, "A").by(0f, -22f).by(22f, 22f)
            assertEquals("$g", Key.UP, s.engine.latchedFlick)
            // A: X, then c while on A: the latch moves.
            assertEquals("$g", Key.LEFT, stroke(g, "A").by(0f, -22f).by(-22f, 22f).engine.latchedFlick)
            // Resting in the tap zone removes the latch (decision 5): the vowel.
            assertEquals("$g", "a", stroke(g, "A").by(0f, -22f).by(0f, 22f).rest(130).up())
        }
    }

    @Test
    fun vowelKeySwipes() {
        for (g in both) {
            val a = g.cell("A")
            val u = g.cell("U")
            assertEquals("$g", "lai", stroke(g, "Y").by(-30f, 0f).toCell("A").toCell("I").up())
            assertEquals("$g", "lenn", stroke(g, "Y").by(-30f, 0f).toCell("E").toCell("N").up())
            assertEquals("$g", "xyo", stroke(g, "A").to(a.centerX, a.area.top - 15f).toCell("Y").toCell("O").up())
            assertEquals("$g", "cyu", stroke(g, "A").to(a.area.left - 20f, a.centerY).toCell("Y").toCell("U").up())
            assertEquals("$g", "vai", stroke(g, "U").to(u.area.left - 20f, u.centerY).toCell("A").toCell("I").up())
            assertEquals("$g", "ゃ", ArteKana.preview("xya"))
        }
    }

    @Test
    fun eAndOAreNotStroked() {
        for (g in both) {
            assertFalse("$g", ArteLayout.strokes(g.cell("E")))
            assertFalse("$g", ArteLayout.strokes(g.cell("O")))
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

    // ======================================================== Phase 2: swipes

    /** A stroke from [key] through the middles of [cells], released on the last one. */
    private fun swipe(g: Grid, key: String, vararg cells: String, flick: Float = 18f): String {
        val s = stroke(g, key, flick)
        for (c in cells) s.toCell(c)
        return s.up()
    }

    /** What a swipe through the middles of [cells] spells when every middle cell counts. */
    private fun drawn(key: String, cells: List<String>): String {
        val out = StringBuilder(if (key == "Y" && cells[0] == "I") "" else key.lowercase())
        for (c in cells) out.append(if (c == "N") "nn" else c.lowercase())
        return out.toString()
    }

    @Test
    fun designExamples() {
        for (g in both) {
            // Design §6.2's table.
            assertEquals("$g", "kou", swipe(g, "K", "O", "U"))
            assertEquals("$g", "kyou", swipe(g, "K", "Y", "O", "U"))
            assertEquals("$g", "tenn", swipe(g, "T", "E", "N"))
            assertEquals("$g", "kenn", swipe(g, "K", "E", "N"))
            assertEquals("$g", "kau", swipe(g, "K", "A", "U"))
            assertEquals("$g", "ki", swipe(g, "K", "Y", "I"))
            assertEquals("$g", "kou", swipe(g, "K", "O", "U", "N"))
            assertEquals("$g", "ke", swipe(g, "K", "E", "S"))
        }
    }

    @Test
    fun vowelPairs() {
        for (g in both) {
            assertEquals("$g", "kai", swipe(g, "K", "A", "I"))
            assertEquals("$g", "koi", swipe(g, "K", "O", "I"))
            assertEquals("$g", "sae", swipe(g, "S", "A", "E"))
            assertEquals("$g", "hou", swipe(g, "H", "O", "U"))
            assertEquals("$g", "rio", swipe(g, "R", "I", "O"))
            // Flick consonants go on the same way.
            assertEquals("$g", "gou", stroke(g, "K").by(25f, 0f).toCell("O").toCell("U").up())
            assertEquals("$g", "zai", stroke(g, "S").by(25f, 0f).toCell("A").toCell("I").up())
            // Y as the consonant; Y → I stays a plain い.
            assertEquals("$g", "you", swipe(g, "Y", "O", "U"))
            assertEquals("$g", "yenn", swipe(g, "Y", "E", "N"))
            assertEquals("$g", "inn", swipe(g, "Y", "I", "N"))
        }
    }

    @Test
    fun punctuationPairsAreVowelPairsAfterAConsonant() {
        // Decision 3: E → O, E → U, U → E, O → E after a consonant are けお・けう・くえ・こえ.
        assertFalse(ArteLayout.PUNCTUATION_PAIRS_AFTER_CONSONANT)
        for ((from, to) in ArteLayout.VOWEL_PAIR_PUNCTUATION.keys) {
            assertTrue("$from$to", ArteLayout.isVowelPairAfterConsonant(from, to))
        }
        for (g in both) {
            assertEquals("$g", "keo", swipe(g, "K", "E", "O"))
            assertEquals("$g", "keu", swipe(g, "K", "E", "U"))
            assertEquals("$g", "kue", swipe(g, "K", "U", "E"))
            assertEquals("$g", "koe", swipe(g, "K", "O", "E"))
            assertEquals("$g", "goe", stroke(g, "K").by(25f, 0f).toCell("O").toCell("E").up())
        }
    }

    @Test
    fun vowelThenN() {
        for (g in both) {
            assertEquals("$g", "kann", swipe(g, "K", "A", "N"))
            assertEquals("$g", "honn", swipe(g, "H", "O", "N"))
            assertEquals("$g", "kyann", swipe(g, "K", "Y", "A", "N"))
            assertEquals("$g", "kyunn", swipe(g, "K", "Y", "U", "N"))
            assertEquals("$g", "menn", stroke(g, "N").by(25f, 0f).toCell("E").toCell("N").up())
            // From N: after vowel 1, N's own cell is ん (not the cancel).
            assertEquals("$g", "nann", swipe(g, "N", "A", "N"))
            assertEquals("$g", "nenn", swipe(g, "N", "E", "N"))
            // Before a vowel, N is not a target.
            assertEquals("$g", "k", swipe(g, "K", "N"))
            assertEquals(
                "$g", KeyAction.MozcSequence(intArrayOf('t'.code, 'e'.code, 'n'.code, 'n'.code)),
                stroke(g, "T").toCell("E").toCell("N").let { it.engine.release(it.time + 100).action },
            )
            assertEquals("$g", "てん", ArteKana.preview(swipe(g, "T", "E", "N")))
        }
    }

    @Test
    fun atMostTwoVowelsAndNoNAfterThem() {
        for (g in both) {
            // A third vowel and N after two vowels are ignored (the corner at U ends the swipe).
            assertEquals("$g", "kau", swipe(g, "K", "A", "U", "O", "A"))
            assertEquals("$g", "keu", swipe(g, "K", "E", "U", "N"))
            assertEquals("$g", "kou", swipe(g, "K", "O", "U", "N"))
            // Vowel + N ends it as well (the corner at N toward I).
            assertEquals("$g", "tenn", swipe(g, "T", "E", "N", "I"))
            val s = stroke(g, "K").toCell("O").toCell("U").by(10f, -14f)
            assertTrue("$g", s.engine.terminal)
            assertEquals("$g", emptyList<Int>(), s.engine.targets())
            assertEquals("$g", "kou", s.engine.romaji())
        }
    }

    @Test
    fun vowelsCrossedInAStraightLineAreIgnored() {
        for (g in both) {
            // O → U crosses E; A → U crosses Y and I; Y → O crosses N.
            val s = stroke(g, "K").toCell("O").toCell("U")
            assertTrue("$g", g.index("E") in s.seen)
            assertEquals("$g", "kou", s.up())
            assertEquals("$g", "kau", swipe(g, "K", "A", "U"))
            assertEquals("$g", "kyo", swipe(g, "K", "Y", "O"))
            // Nearly straight on through a vowel: not a corner (design §6.2 limit).
            assertEquals("$g", "ku", swipe(g, "K", "I", "U"))
            assertEquals("$g", "yu", swipe(g, "Y", "I", "U"))
        }
    }

    @Test
    fun aYStraightThroughIsDropped() {
        // From low on N, a straight stroke to A crosses Y's core: still な, not にゃ.
        val s = Stroke(standard, "N", dy = 0.25f * standard.h).toCell("A")
        assertTrue(standard.index("Y") in s.seen)
        assertEquals("na", s.up())
        for (g in both) {
            for (dy in listOf(0f, 0.25f, -0.25f)) {
                for (dx in listOf(0f, 0.25f, -0.25f)) {
                    assertEquals("$g $dx $dy", "na", Stroke(g, "N", dx = dx * g.w, dy = dy * g.h).toCell("A").up())
                }
            }
        }
    }

    @Test
    fun yoon() {
        for (g in both) {
            for (c in listOf("K", "H", "S", "T", "N", "R")) {
                for (v in listOf("A", "U", "O")) {
                    val expected = "${c.lowercase()}y${v.lowercase()}"
                    assertEquals("$g $c→Y→$v", expected, swipe(g, c, "Y", v))
                }
                // Y before I / E is dropped.
                assertEquals("$g $c→Y→I", "${c.lowercase()}i", swipe(g, c, "Y", "I"))
                assertEquals("$g $c→Y→E", "${c.lowercase()}e", swipe(g, c, "Y", "E"))
            }
            assertEquals("$g", "gyou", stroke(g, "K").by(25f, 0f).toCell("Y").toCell("O").toCell("U").up())
            // Phase 1 stays: released on Y = "ky"; Y and then nowhere = the consonant.
            assertEquals("$g", "ky", swipe(g, "K", "Y"))
            assertEquals("$g", "k", stroke(g, "K").toCell("Y").by(-200f, 0f).up())
            // N → Y → O crosses N on the way back: にょ.
            assertEquals("$g", "nyo", swipe(g, "N", "Y", "O"))
            assertEquals(
                "$g", KeyAction.MozcSequence(intArrayOf('k'.code, 'y'.code, 'o'.code, 'u'.code)),
                stroke(g, "K").toCell("Y").toCell("O").toCell("U").let { it.engine.release(it.time + 100).action },
            )
            assertEquals("$g", "きょう", ArteKana.preview(swipe(g, "K", "Y", "O", "U")))
        }
    }

    @Test
    fun backOnTheKey() {
        for (g in both) {
            // Released on the key: the consonant alone.
            assertEquals("$g", "k", swipe(g, "K", "O", "U", "K"))
            // Turning back on the key drops the elements (K → O, back to K, then A = か).
            assertEquals("$g", "ka", swipe(g, "K", "O", "K", "A"))
            // Crossing it keeps them (S → A → O crosses S).
            assertEquals("$g", "sao", swipe(g, "S", "A", "O"))
            assertEquals("$g", "yau", swipe(g, "Y", "A", "U"))
            // Resting on it drops them.
            assertEquals("$g", "so", stroke(g, "S").toCell("A").toCell("S").rest(130).toCell("O").up())
            assertEquals("$g", "sao", stroke(g, "S").toCell("A").toCell("S").rest(60).toCell("O").up())
        }
    }

    @Test
    fun cancelDeadlineForTheTimer() {
        val s = stroke(standard, "S").toCell("A").by(0f, 16f) // a corner in A: registered
        assertEquals(listOf(standard.index("A")), s.engine.elements)
        s.toCell("S")
        val deadline = s.engine.nextDeadline()!!
        assertFalse(s.engine.tick(deadline - 1))
        assertEquals(1, s.engine.elements.size)
        assertTrue(s.engine.tick(deadline))
        assertEquals(emptyList<Int>(), s.engine.elements)
    }

    @Test
    fun stateShownByTheSwipeGuide() {
        for (g in both) {
            val s = stroke(g, "K").toCell("O")
            assertEquals("$g", emptyList<Int>(), s.engine.elements)
            assertEquals("$g", 0, s.engine.registrations)
            // The corner in O registers it; the finger is still in O.
            s.by(-16f, 0f)
            assertEquals("$g", listOf(g.index("O")), s.engine.elements)
            assertEquals("$g", 1, s.engine.registrations)
            assertEquals("$g", g.index("O"), s.engine.target)
            assertEquals("$g", "ko", s.engine.romaji())
            assertEquals("$g", listOf("A", "I", "N", "U", "E").map(g::index), s.engine.targets())
            assertEquals("$g", "kou", s.engine.romajiAt(g.index("U")))
            assertEquals("$g", "konn", s.engine.romajiAt(g.index("N")))
            assertEquals("$g", "こん", ArteKana.preview(s.engine.romajiAt(g.index("N"))))
            assertFalse("$g", s.engine.terminal)
            s.toCell("U")
            assertEquals("$g", "kou", s.engine.romaji())
            assertEquals("$g", "こう", ArteKana.preview(s.engine.romaji()))
            // Y: registered on entry, targets are the vowels.
            val y = stroke(g, "K").toCell("Y")
            assertEquals("$g", listOf(g.index("Y")), y.engine.elements)
            assertEquals("$g", g.index("Y"), y.engine.target)
            assertEquals("$g", listOf("A", "I", "U", "E", "O").map(g::index), y.engine.targets())
            assertEquals("$g", listOf("kya", "ki", "kyu", "ke", "kyo"), y.engine.targets().map(y.engine::romajiAt))
            assertEquals("$g", "ky", y.engine.romaji())
        }
    }

    /**
     * Every swipe the rules allow (consonant or Y, then vowel + vowel / N, or Y + A / U /
     * O + vowel / N), drawn through the middles of the cells, spells what was drawn
     * whenever each middle cell is a real corner (50° or more, Y 20° or more). The few
     * nearly straight ones (K → I → U …) are left out; see
     * [vowelsCrossedInAStraightLineAreIgnored].
     */
    @Test
    fun everySwipeThroughRealCorners() {
        for (g in both) {
            var checked = 0
            for (c in listOf("K", "H", "S", "T", "N", "R", "Y")) {
                val swipes = ArrayList<List<String>>()
                for (v1 in listOf("A", "I", "U", "E", "O")) {
                    for (v2 in listOf("A", "I", "U", "E", "O", "N")) if (v2 != v1) swipes.add(listOf(v1, v2))
                    if (c != "Y" && v1 in listOf("A", "U", "O")) {
                        swipes.add(listOf("Y", v1))
                        for (v2 in listOf("A", "I", "U", "E", "O", "N")) if (v2 != v1) swipes.add(listOf("Y", v1, v2))
                    }
                }
                for (cells in swipes) {
                    val points = (listOf(c) + cells).map { g.cell(it).centerX to g.cell(it).centerY }
                    val corners = (1 until points.size - 1).all { k ->
                        val (px, py) = points[k - 1]
                        val (qx, qy) = points[k]
                        val (rx, ry) = points[k + 1]
                        val bend = TurnEngine.angleDiff(TurnEngine.angleOf(qx - px, qy - py), TurnEngine.angleOf(rx - qx, ry - qy))
                        bend >= if (cells[k - 1] == "Y") 20f else 50f
                    }
                    if (!corners) continue
                    checked++
                    assertEquals("$g $c→${cells.joinToString("→")}", drawn(c, cells), swipe(g, c, *cells.toTypedArray()))
                }
            }
            // 283 swipes per grid (6 consonants × 43 + Y × 25); the corner filter leaves
            // out only the nearly straight ones (3 on the full width, 5 on the dock).
            assertTrue("$g $checked", checked >= 275)
        }
    }

    @Test
    fun shakyFingers() {
        for (g in both) {
            for (seed in 0 until 6) {
                val r = Random(seed)
                assertEquals("$g $seed", "kyou", stroke(g, "K").toCellShaky("Y", r).toCellShaky("O", r).toCellShaky("U", r).up())
                assertEquals("$g $seed", "kou", stroke(g, "K").toCellShaky("O", r).toCellShaky("U", r).up())
                assertEquals("$g $seed", "tenn", stroke(g, "T").toCellShaky("E", r).toCellShaky("N", r).up())
                assertEquals("$g $seed", "ku", stroke(g, "K").toCellShaky("U", r).up())
                assertEquals("$g $seed", "na", stroke(g, "N").toCellShaky("A", r).up())
            }
        }
    }

    @Test
    fun swipesOnOtherKeySizesAndThresholds() {
        for (g in listOf(Grid(78f, 54f), Grid(56f, 54f), Grid(78f, 38f))) {
            for (flick in listOf(6f, 18f, 27f)) {
                assertEquals("$g $flick", "kyou", swipe(g, "K", "Y", "O", "U", flick = flick))
                assertEquals("$g $flick", "kou", swipe(g, "K", "O", "U", flick = flick))
                assertEquals("$g $flick", "tenn", swipe(g, "T", "E", "N", flick = flick))
                assertEquals("$g $flick", "kenn", swipe(g, "K", "E", "N", flick = flick))
                assertEquals("$g $flick", "nyo", swipe(g, "N", "Y", "O", flick = flick))
            }
        }
    }

    // ============================================ Phase 3: S → K, the 10-key digits

    private val toNumbers = KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER)

    @Test
    fun sToKSwitchesToTheNumbers() {
        for (g in both) {
            val s = stroke(g, "S").toCell("K")
            assertTrue("$g", s.engine.switchPending)
            assertEquals("$g", -1, s.engine.target)
            assertEquals("$g", toNumbers, s.upAction())
            assertEquals("$g", "", stroke(g, "S").toCell("K").up())
            // In K's core, on its upper part, and above it (a long flick overshooting into the candidate bar).
            val k = g.cell("K")
            assertEquals("$g", toNumbers, stroke(g, "S").to(k.area.left + 10f, k.area.bottom - 10f).upAction())
            assertEquals("$g", toNumbers, stroke(g, "S").to(k.area.right - 10f, k.area.bottom - 10f).upAction())
            assertEquals("$g", toNumbers, stroke(g, "S").to(k.area.right - 2f, k.area.top + 2f).upAction())
            assertEquals("$g", toNumbers, stroke(g, "S").to(k.area.left + 2f, k.area.top + 2f).upAction())
            assertEquals("$g", toNumbers, stroke(g, "S").by(0f, -200f).upAction())
            // K's lower corner next to A heads for A rather than up: the consonant alone.
            assertEquals("$g", "s", stroke(g, "S").to(k.area.left + 2f, k.area.bottom - 2f).up())
            // Another finger landing commits it the same way.
            assertEquals("$g", toNumbers, stroke(g, "S").toCell("K").engine.release(null).action)
        }
    }

    @Test
    fun shortUpFlickOnS() {
        for (g in both) {
            // Out of the tap zone, still on S, within 30° of straight up (toward the left,
            // only while nearer to up than to A: 26° on the full width, 19° on the dock).
            val tilts = if (g === standard) listOf(-25.0, -10.0, 0.0, 10.0, 25.0) else listOf(-25.0, -10.0, 0.0, 10.0, 15.0)
            for (tilt in tilts) {
                val s = stroke(g, "S").flick(90.0 + tilt, 22f)
                assertFalse("$g $tilt", s.engine.leftOrigin)
                assertTrue("$g $tilt", s.engine.switchPending)
                assertEquals("$g $tilt", toNumbers, s.upAction())
            }
            // Tilted more than 30°: the consonant alone, as before (decision 4).
            for (tilt in listOf(-40.0, 40.0)) {
                val s = stroke(g, "S").flick(90.0 + tilt, 24f)
                assertFalse("$g $tilt", s.engine.inTapZone)
                assertFalse("$g $tilt", s.engine.switchPending)
                assertEquals("$g $tilt", "s", s.up())
            }
            // In the tap zone: the tap.
            assertEquals("$g", "s", stroke(g, "S").by(0f, -12f).up())
        }
        // Docked, 25° to the left is nearer to A (128°) than to up: the consonant alone.
        assertEquals("s", stroke(docked, "S").flick(115.0, 22f).up())
    }

    /**
     * A straight stroke from S toward any target never shows the switch on the way
     * (no "123" flash, no extra tap of feedback): on six key sizes, from nine touch-down
     * points, with three flick thresholds. The result is checked by
     * [strokesTowardTargetsNeverLatchAFlick].
     */
    @Test
    fun strokesFromSNeverPassThroughTheSwitch() {
        val grids = listOf(standard, docked, Grid(78f, 54f), Grid(56f, 54f), Grid(78f, 38f), Grid(42f, 81f))
        val offsets = listOf(-0.25f, 0f, 0.25f)
        for (g in grids) {
            val probe = StrokeEngine(g.cells, g.index("S"), StrokeEngine.Thresholds(18f, 1f))
            for (target in g.cells.indices) {
                if (!probe.isTarget(target)) continue
                for (ox in offsets) for (oy in offsets) for (flick in listOf(6f, 18f, 27f)) {
                    val s = Stroke(g, "S", flick, ox * g.w, oy * g.h)
                    val c = g.cells[target]
                    val sx = s.x
                    val sy = s.y
                    val n = (hypot(c.centerX - sx, c.centerY - sy) / 2f).toInt().coerceAtLeast(1)
                    for (i in 1..n) {
                        s.to(sx + (c.centerX - sx) * i / n, sy + (c.centerY - sy) * i / n)
                        assertFalse("$g S→${g.keys[target].label} ($ox, $oy) flick $flick", s.engine.switchPending)
                    }
                }
            }
        }
    }

    /** Design §6.5: the switch never takes the place of a stroke or swipe from S. */
    @Test
    fun strokesFromSComeFirst() {
        for (g in both) {
            for (v in listOf("A", "I", "U", "E", "O", "Y")) {
                assertEquals("$g S→$v", "s${v.lowercase()}", stroke(g, "S").toCell(v).up())
            }
            // Through K on the way back to a target: the target.
            assertEquals("$g", "sa", stroke(g, "S").toCell("K").toCell("A").up())
            assertEquals("$g", "sy", stroke(g, "S").toCell("K").toCell("Y").up())
            // A vowel registered (the corner at A), then released on K: さ, not the 10-key.
            assertEquals("$g", "sa", swipe(g, "S", "A", "K"))
            assertEquals("$g", "sya", swipe(g, "S", "Y", "A", "K"))
            // The flick consonant z stays itself, even released on K.
            assertEquals("$g", "z", stroke(g, "S").by(25f, 0f).toCell("K").up())
            assertEquals("$g", "z", stroke(g, "S").by(25f, 0f).up())
            // Back on S: the consonant alone (the cancel).
            assertEquals("$g", "s", stroke(g, "S").toCell("K").toCell("S").up())
            // Sideways and down from S, released nowhere: the consonant alone.
            assertEquals("$g", "s", stroke(g, "S").by(0f, 200f).up())
            assertEquals("$g", "s", stroke(g, "S").toCell("N").up())
            // Toward T is S's right flick: z, as before.
            assertEquals("$g", "z", stroke(g, "S").toCell("T").up())
        }
    }

    @Test
    fun switchPendingFollowsTheFinger() {
        for (g in both) {
            val s = stroke(g, "S")
            assertFalse("$g", s.engine.switchPending)
            s.toCell("K")
            assertTrue("$g", s.engine.switchPending)
            s.toCell("A")
            assertFalse("$g", s.engine.switchPending)
            assertEquals("$g", g.index("A"), s.engine.target)
            assertEquals("$g", "sa", s.up())
        }
    }

    @Test
    fun onlySHasTheSwitch() {
        for (g in both) {
            // The cell above, or above the keyboard: the consonant (or its up flick) as before.
            assertEquals("$g", KeyAction.MozcChar('t'.code), stroke(g, "T").toCell("H").upAction())
            assertEquals("$g", KeyAction.MozcChar('n'.code), stroke(g, "N").toCell("S").upAction())
            assertEquals("$g", KeyAction.MozcChar('j'.code), stroke(g, "R").toCell("T").upAction())
            assertEquals("$g", KeyAction.MozcChar('f'.code), stroke(g, "K").by(0f, -200f).upAction())
            assertEquals("$g", KeyAction.MozcChar('p'.code), stroke(g, "H").by(0f, -200f).upAction())
            for (c in listOf("K", "H", "T", "N", "R", "Y")) {
                assertFalse("$g $c", stroke(g, c).by(0f, -22f).engine.switchPending)
            }
        }
    }

    @Test
    fun sToKOnOtherKeySizesAndThresholds() {
        for (g in listOf(Grid(78f, 54f), Grid(56f, 54f), Grid(78f, 38f), Grid(42f, 81f))) {
            for (flick in listOf(6f, 18f, 27f)) {
                val what = "$g $flick"
                assertEquals(what, toNumbers, Stroke(g, "S", flick).toCell("K").upAction())
                assertEquals(what, "sa", Stroke(g, "S", flick).toCell("A").up())
                assertEquals(what, "sy", Stroke(g, "S", flick).toCell("Y").up())
                // (A flick threshold wider than half the key cannot latch before leaving it.)
                if (flick < g.w / 2f) assertEquals(what, "z", Stroke(g, "S", flick).by(30f, 0f).up())
            }
        }
    }
}
