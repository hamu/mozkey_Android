package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * なぞり入力のデバッグ記録 (design stroke-debug): what the viewer derives from a record.
 * 1 px = 1 dp; three cells in a row (A K S, 60 × 50 with 4 px gaps) and one below A (O).
 */
class StrokeAnalysisTest {

    private val cells = listOf(
        CellBox(0f, 0f, 60f, 50f, 'a'),
        CellBox(64f, 0f, 124f, 50f, 'k'),
        CellBox(128f, 0f, 188f, 50f, 's'),
        CellBox(0f, 54f, 60f, 104f, 'o'),
    )

    private fun rec(
        points: List<TracePoint>,
        origin: Int = 1,
        outcome: StrokeOutcome = StrokeOutcome.STROKE,
        corners: List<CornerMark> = emptyList(),
        events: List<EventMark> = emptyList(),
        durationMs: Long = points.lastOrNull()?.t?.toLong() ?: 0L,
        romaji: String = "ka",
    ) = StrokeRecord(0L, StrokeMode.WORD, outcome, origin, durationMs, romaji, 1f, cells, points, corners, events)

    /** A polyline through [xy] (x0, y0, x1, y1 …) sampled every 2 px, 8 ms apart. */
    private fun line(vararg xy: Float): List<TracePoint> {
        val out = ArrayList<TracePoint>()
        var t = 0
        out.add(TracePoint(t, xy[0], xy[1]))
        for (k in 2 until xy.size step 2) {
            val ax = xy[k - 2]
            val ay = xy[k - 1]
            val bx = xy[k]
            val by = xy[k + 1]
            val n = (hypot(bx - ax, by - ay) / 2f).toInt().coerceAtLeast(1)
            for (i in 1..n) {
                t += 8
                out.add(TracePoint(t, ax + (bx - ax) * i / n, ay + (by - ay) * i / n))
            }
        }
        return out
    }

    @Test
    fun passedCellsInOrderGapsIgnoredOutsideMarked() {
        // K → (gap) → A → out to the left → back into A → down to O.
        val r = rec(line(94f, 25f, 30f, 25f, -20f, 25f, 30f, 25f, 30f, 80f))
        assertEquals(listOf(1, 0, StrokeAnalysis.OUTSIDE, 0, 3), StrokeAnalysis.passedCells(r))
        assertEquals("K → A → 外 → A → O", StrokeAnalysis.cellPath(r))
    }

    @Test
    fun registeredCellsComeFromCornersAndLetterEvents() {
        val r = rec(
            line(94f, 25f, 30f, 25f),
            corners = listOf(
                CornerMark(10, 30f, 25f, 90f, 0, CornerOutcome.REGISTERED),
                CornerMark(20, 150f, 25f, 60f, 2, CornerOutcome.SAME_CELL),
            ),
            events = listOf(
                EventMark(30, StrokeEventKind.REST, 3, 'o', 2),
                EventMark(40, StrokeEventKind.LOOP_MISS, 2, 's', 70),
            ),
        )
        assertEquals(setOf(1, 0, 3), StrokeAnalysis.registeredCells(r))
    }

    @Test
    fun aStraightPathHasNoNearMiss() {
        assertTrue(StrokeAnalysis.nearMisses(rec(line(94f, 25f, 160f, 25f))).isEmpty())
    }

    /**
     * From K left into A, then bent by [deg] (downward) at x = 40. 72 px before the
     * bend: a resampled node (every 4 px) falls on it.
     */
    private fun bent(deg: Float): List<TracePoint> {
        val a = Math.toRadians(deg.toDouble())
        val len = 50f
        return line(112f, 25f, 40f, 25f, 40f - len * cos(a).toFloat(), 25f + len * sin(a).toFloat())
    }

    @Test
    fun aGentleBendIsANearMissWithItsAngleAndCell() {
        val misses = StrokeAnalysis.nearMisses(rec(bent(30f)))
        assertEquals(1, misses.size)
        val m = misses[0]
        assertEquals(30f, m.bendDeg, 3f)
        assertEquals(0, m.cell)
        assertEquals(40f, m.x, 4f)
    }

    @Test
    fun belowTheMinimumNothingIsListed() {
        assertTrue(StrokeAnalysis.nearMisses(rec(bent(StrokeAnalysis.NEAR_MIN_DEG - 8f))).isEmpty())
    }

    @Test
    fun aBendTheEngineReportedIsNoNearMiss() {
        // A sharp bend the engine took (registered) or looked at and ignored: either way it is a corner.
        for (outcome in listOf(CornerOutcome.REGISTERED, CornerOutcome.SAME_CELL)) {
            val r = rec(bent(80f), corners = listOf(CornerMark(80, 40f, 25f, 80f, 0, outcome)))
            assertTrue("$outcome", StrokeAnalysis.nearMisses(r).isEmpty())
        }
        // Without it, the same bend is listed.
        assertEquals(1, StrokeAnalysis.nearMisses(rec(bent(80f))).size)
    }

    @Test
    fun aBendOnTheStartKeyBeforeLeavingItIsNotListed() {
        // Two bends inside K (the start) before the finger first left it, then straight on.
        val r = rec(line(70f, 10f, 100f, 10f, 120f, 40f, 0f, 40f))
        assertTrue(StrokeAnalysis.nearMisses(r).isEmpty())
    }

    @Test
    fun resampleSpacesThePointsEvenly() {
        val nodes = StrokeAnalysis.resample(line(0f, 0f, 10f, 0f, 10f, 10f), 4f)
        // 20 px of path: 0, 4, 8, (corner), 12, 16, 20.
        assertEquals(6, nodes.size)
        for (k in 1 until nodes.size) {
            val d = hypot(nodes[k].x - nodes[k - 1].x, nodes[k].y - nodes[k - 1].y)
            // Across the corner the chord is shorter than the step.
            assertTrue(d <= 4.01f)
        }
        assertEquals(10f, nodes[3].x, 0.01f)
        assertEquals(2f, nodes[3].y, 0.01f)
    }

    @Test
    fun pointAtInterpolates() {
        val pts = listOf(TracePoint(0, 0f, 0f), TracePoint(10, 10f, 20f), TracePoint(20, 10f, 40f))
        assertEquals(TracePoint(5, 5f, 10f), StrokeAnalysis.pointAt(pts, 5))
        assertEquals(pts[0], StrokeAnalysis.pointAt(pts, -3))
        assertEquals(pts[2], StrokeAnalysis.pointAt(pts, 99))
        assertNull(StrokeAnalysis.pointAt(emptyList(), 3))
    }

    @Test
    fun eventTags() {
        assertEquals("止K×2", StrokeAnalysis.eventTag(StrokeEventKind.REST, 'k', 2))
        assertEquals("張B", StrokeAnalysis.eventTag(StrokeEventKind.SPILL, 'b', 1))
        assertEquals("◯G", StrokeAnalysis.eventTag(StrokeEventKind.LOOP, 'g', 1))
        assertEquals("◯62%", StrokeAnalysis.eventTag(StrokeEventKind.LOOP_MISS, 'k', 62))
        assertNull(StrokeAnalysis.eventTag(StrokeEventKind.Y_ENTER, 'y', 1))
    }

    @Test
    fun timelineIsInTimeOrder() {
        val r = rec(
            line(94f, 25f, 30f, 25f),
            corners = listOf(CornerMark(50, 30f, 25f, 92.4f, 0, CornerOutcome.REGISTERED)),
            events = listOf(EventMark(20, StrokeEventKind.Y_ENTER, 2, 'y', 1), EventMark(90, StrokeEventKind.REST, 0, 'a', 2)),
        )
        assertEquals(
            listOf("20 ms  Y 進入 S", "50 ms  角 A 92° → 登録", "90 ms  止まり A ×2"),
            StrokeAnalysis.timeline(r),
        )
    }

    @Test
    fun listLineShowsTheResult() {
        assertTrue(StrokeAnalysis.listLine(rec(line(94f, 25f, 30f, 25f), romaji = "kyouto", durationMs = 640)).endsWith("きょうと (kyouto)  640 ms"))
        assertTrue(StrokeAnalysis.listLine(rec(line(94f, 25f, 30f, 25f), outcome = StrokeOutcome.CANCEL, romaji = "")).contains("× 取り消し"))
    }

    @Test
    fun summaryCountsAndRates() {
        val straight = line(94f, 25f, 160f, 25f)
        val records = listOf(
            rec(straight, durationMs = 400),
            rec(straight, durationMs = 600, outcome = StrokeOutcome.CANCEL, romaji = ""),
            rec(bent(30f), durationMs = 800, events = listOf(EventMark(10, StrokeEventKind.LOOP_MISS, 2, 's', 60))),
            rec(straight, durationMs = 5000, outcome = StrokeOutcome.KEY, romaji = "g"),
            rec(straight, durationMs = 100, corners = listOf(CornerMark(5, 150f, 25f, 60f, 2, CornerOutcome.SAME_CELL))),
        )
        val s = StrokeAnalysis.summarize(records)
        assertEquals(5, s.count)
        // Strokes and cancels only: (400 + 600 + 800 + 100) / 4.
        assertEquals(475L, s.averageMs)
        assertEquals(0.25f, s.cancelRate, 1e-6f)
        assertEquals(1, s.cancels)
        assertEquals(1, s.keyOnly)
        assertEquals(listOf("A" to 1), s.missedCells)
        assertEquals(1, s.loopMisses)
        assertEquals(0, s.spillMisses)
        assertEquals(listOf(CornerOutcome.SAME_CELL to 1), s.cornerOutcomes)
        val text = StrokeAnalysis.summaryText(s)
        assertTrue(text, text.contains("取り消し率 25 %"))
        assertTrue(text, text.contains("A 1"))
    }

    @Test
    fun summaryOfNothing() {
        val s = StrokeAnalysis.summarize(emptyList())
        assertEquals(0, s.count)
        assertEquals(0L, s.averageMs)
        assertEquals(0f, s.cancelRate, 0f)
        assertEquals("記録はまだありません。", StrokeAnalysis.summaryText(s))
    }
}
