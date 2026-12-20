package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * なぞり入力のデバッグ記録 (design stroke-debug): [StrokeRecorder] on its own, and fed
 * by the engines as KeyboardView does. The engines must enter exactly the same with an
 * observer as without one (observation only). Keys placed as in WordStrokeEngineTest
 * (full width, about 70 × 54 dp, 1 px = 1 dp).
 */
class StrokeRecorderTest {

    private class Grid(w: Float, h: Float, gap: Float = 3f) {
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
    }

    private val grid = Grid(70f, 54f)

    private fun recorder(origin: Int = 0, downX: Float = 100f, downY: Float = 100f, mode: StrokeMode = StrokeMode.WORD) =
        StrokeRecorder(mode, grid.cells, origin, 1f, 12345L, 1000L, downX, downY, 18f)

    // ------------------------------------------------------------ the recorder alone

    @Test
    fun aTapIsNotRecorded() {
        val r = recorder()
        r.point(105f, 104f, 1008)
        r.point(110f, 90f, 1016)
        assertNull(r.finish(1100, "k", StrokeOutcome.KEY))
    }

    @Test
    fun timesAreFromTheTouchDown() {
        val r = recorder()
        r.point(110f, 100f, 1008)
        r.point(130f, 100f, 1016)
        val rec = r.finish(1100, "ka", StrokeOutcome.STROKE)!!
        assertEquals(12345L, rec.startedAt)
        assertEquals(100L, rec.durationMs)
        assertEquals(listOf(0, 8, 16), rec.points.map { it.t })
        assertEquals(TracePoint(0, 100f, 100f), rec.points.first())
        assertEquals(grid.cells.size, rec.cells.size)
        assertEquals(grid.cells[0].letter, rec.cells[0].letter)
        assertEquals(StrokeMode.WORD, rec.mode)
    }

    @Test
    fun anInterruptedTouchEndsAtItsLastPoint() {
        val r = recorder()
        r.point(130f, 100f, 1040)
        assertEquals(40L, r.finish(null, "ka", StrokeOutcome.INTERRUPTED)!!.durationMs)
    }

    @Test
    fun longPathsAreThinnedKeepingTheEnds() {
        val r = recorder()
        val n = StrokeRecorder.MAX_POINTS * 3
        for (i in 1..n) r.point(100f + i * 0.5f, 100f, 1000L + i)
        val rec = r.finish(1000L + n, "ka", StrokeOutcome.STROKE)!!
        assertTrue(rec.points.size <= StrokeRecorder.MAX_POINTS)
        assertTrue(rec.points.size >= StrokeRecorder.MAX_POINTS / 2)
        assertEquals(0, rec.points.first().t)
        assertEquals(n, rec.points.last().t)
        assertTrue(rec.points.zipWithNext().all { (a, b) -> a.t < b.t })
    }

    @Test
    fun aLoopShownThatNeverClosedIsLogged() {
        val r = recorder()
        r.point(130f, 100f, 1010)
        r.loopState(1020, 2, 0.5f)
        r.loopState(1030, 2, 0.8f)
        r.loopState(1040, 2, 0.7f)
        r.loopState(1050, -1, -1f)
        val miss = r.finish(1100, "ka", StrokeOutcome.STROKE)!!.events.single()
        assertEquals(StrokeEventKind.LOOP_MISS, miss.kind)
        assertEquals(2, miss.cell)
        assertEquals(80, miss.count)
        assertEquals(30, miss.t)
    }

    @Test
    fun aClosedLoopIsNoMiss() {
        val r = recorder()
        r.point(130f, 100f, 1010)
        r.loopState(1020, 2, 0.9f)
        r.onEvent(1030, StrokeEventKind.LOOP, 2, 'g', 1)
        r.loopState(1030, -1, -1f)
        assertEquals(listOf(StrokeEventKind.LOOP), r.finish(1100, "ga", StrokeOutcome.STROKE)!!.events.map { it.kind })
    }

    @Test
    fun aLoopUnderWayAtTheReleaseIsAMiss() {
        val r = recorder()
        r.point(130f, 100f, 1010)
        r.loopState(1020, 2, 0.6f)
        assertEquals(StrokeEventKind.LOOP_MISS, r.finish(1100, "ka", StrokeOutcome.STROKE)!!.events.single().kind)
    }

    @Test
    fun aSpillNotFarEnoughOutIsLogged() {
        val r = recorder()
        r.point(130f, 100f, 1010)
        r.spillState(1020, 3, false)
        r.spillState(1030, 3, false)
        r.spillState(1040, -1, false)
        // Far enough this time, the letter put in: no miss.
        r.spillState(1050, 3, true)
        r.onEvent(1060, StrokeEventKind.SPILL, 3, 'b', 1)
        r.spillState(1060, -1, false)
        // Still out at the release: the overshoot / cancel, no miss.
        r.spillState(1070, 4, false)
        val events = r.finish(1100, "tabe", StrokeOutcome.STROKE)!!.events
        assertEquals(listOf(StrokeEventKind.SPILL_MISS, StrokeEventKind.SPILL), events.map { it.kind })
        assertEquals(3, events[0].cell)
        assertEquals(40, events[0].t)
    }

    // ------------------------------------------------------------ fed by the engines

    /** Drives [engine] and [recorder] as KeyboardView does: every point to both, in steps of 2 px, 8 ms apart. */
    private class WordDrive(val grid: Grid, key: String, val withRecorder: Boolean) {
        val origin = grid.index(key)
        val engine = WordStrokeEngine(grid.cells, origin, StrokeEngine.Thresholds(18f, 1f))
        var x = grid.cells[origin].centerX
        var y = grid.cells[origin].centerY
        var time = 1000L
        val recorder: StrokeRecorder? =
            if (withRecorder) StrokeRecorder(StrokeMode.WORD, grid.cells, origin, 1f, 0L, time, x, y, 18f) else null

        init {
            engine.down(x, y, time)
            engine.observer = recorder
        }

        fun to(tx: Float, ty: Float): WordDrive {
            val steps = ceil(hypot(tx - x, ty - y) / 2f).toInt().coerceAtLeast(1)
            val sx = x
            val sy = y
            for (i in 1..steps) {
                time += 8
                val px = sx + (tx - sx) * i / steps
                val py = sy + (ty - sy) * i / steps
                recorder?.point(px, py, time)
                engine.move(px, py, time)
                recorder?.loopState(time, engine.loopCell, engine.loopProgress)
                recorder?.spillState(time, engine.spillCell, engine.spillReady)
            }
            x = tx
            y = ty
            return this
        }

        fun path(labels: String): WordDrive {
            for (c in labels) grid.cell(c.toString()).let { to(it.centerX, it.centerY) }
            return this
        }

        fun rest(ms: Long): WordDrive {
            time += ms
            engine.tick(time)
            return this
        }

        fun release(): Pair<String, StrokeRecord?> {
            val result = engine.release(time + 100)
            return result.romaji to recorder?.finish(time + 100, result.romaji, StrokeOutcome.STROKE)
        }
    }

    private fun label(rec: StrokeRecord, cell: Int) = rec.cells[cell].label

    @Test
    fun theWordEngineReportsItsCornersAndEntersTheSame() {
        val plain = WordDrive(grid, "K", withRecorder = false).path("YOUTO").release().first
        val (romaji, rec) = WordDrive(grid, "K", withRecorder = true).path("YOUTO").release()
        assertEquals("kyouto", plain)
        assertEquals(plain, romaji)
        assertNotNull(rec)
        rec!!
        val registered = rec.corners.filter { it.outcome == CornerOutcome.REGISTERED }
        // The corner at Y finds Y registered on entry already (VISIT_HAS_LETTER), so not listed here.
        assertEquals(listOf("O", "U", "T"), registered.map { label(rec, it.cell) }.filter { it != "Y" })
        assertTrue(registered.all { it.bendDeg >= StrokeEngine.CORNER_DEG - 0.01f })
        assertTrue(rec.events.any { it.kind == StrokeEventKind.Y_ENTER && label(rec, it.cell) == "Y" })
        assertTrue(rec.corners.zipWithNext().all { (a, b) -> a.t <= b.t })
        assertEquals(setOf("K", "Y", "O", "U", "T"), StrokeAnalysis.registeredCells(rec).map { label(rec, it) }.toSet())
    }

    @Test
    fun theWordEngineReportsRests() {
        val two = WordStrokeEngine.dwellUntil(2) + 20
        val plain = WordDrive(grid, "K", withRecorder = false).path("A").rest(two).release().first
        val (romaji, rec) = WordDrive(grid, "K", withRecorder = true).path("A").rest(two).release()
        assertEquals(plain, romaji)
        assertEquals("kaa", romaji)
        val rests = rec!!.events.filter { it.kind == StrokeEventKind.REST }
        assertEquals(listOf(1, 2), rests.map { it.count })
        assertTrue(rests.all { label(rec, it.cell) == "A" })
    }

    @Test
    fun theSyllableEngineReportsItsCornersAndEntersTheSame() {
        fun run(withRecorder: Boolean): Pair<String, StrokeRecorder?> {
            val origin = grid.index("K")
            val engine = StrokeEngine(grid.cells, origin, StrokeEngine.Thresholds(18f, 1f))
            var x = grid.cells[origin].centerX
            var y = grid.cells[origin].centerY
            var time = 1000L
            val recorder = if (withRecorder) StrokeRecorder(StrokeMode.SYLLABLE, grid.cells, origin, 1f, 0L, time, x, y, 18f) else null
            engine.down(x, y, time)
            engine.observer = recorder
            for (label in listOf("O", "U")) {
                val c = grid.cell(label)
                val steps = ceil(hypot(c.centerX - x, c.centerY - y) / 2f).toInt().coerceAtLeast(1)
                val sx = x
                val sy = y
                for (i in 1..steps) {
                    time += 8
                    val px = sx + (c.centerX - sx) * i / steps
                    val py = sy + (c.centerY - sy) * i / steps
                    recorder?.point(px, py, time)
                    engine.move(px, py, time)
                }
                x = c.centerX
                y = c.centerY
            }
            return engine.release(time + 100).romaji to recorder
        }
        val (plain, _) = run(false)
        val (romaji, recorder) = run(true)
        assertEquals("kou", plain)
        assertEquals(plain, romaji)
        val rec = recorder!!.finish(2000, romaji, StrokeOutcome.STROKE)!!
        assertEquals(StrokeMode.SYLLABLE, rec.mode)
        assertEquals(listOf("O"), rec.corners.filter { it.outcome == CornerOutcome.REGISTERED }.map { label(rec, it.cell) })
    }
}
