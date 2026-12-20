package org.mozkey.inputmethod.keyboard

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Collects one アルテ touch for the debug log (design stroke-debug): the path, what the
 * engine told its [StrokeObserver], and the loops / spills the guide showed but that
 * never closed. Created by KeyboardView only while the setting is on; plain Kotlin.
 *
 * [downTime] is the touch-down's event time (the engines' clock), [startedAt] the wall
 * clock of it; [flick] the flick distance in pixels (a touch that never leaves it is a
 * tap and not recorded).
 */
class StrokeRecorder(
    private val mode: StrokeMode,
    cells: List<StrokeEngine.Cell>,
    private val origin: Int,
    private val density: Float,
    private val startedAt: Long,
    private val downTime: Long,
    private val downX: Float,
    private val downY: Float,
    private val flick: Float,
) : StrokeObserver {

    private val boxes = cells.map { CellBox(it.area.left, it.area.top, it.area.right, it.area.bottom, it.letter) }
    private val points = ArrayList<TracePoint>()
    private val corners = ArrayList<CornerMark>()
    private val events = ArrayList<EventMark>()
    private var lastTime = downTime

    /** The finger went past the flick distance at some point (else: a tap, not recorded). */
    var moved = false
        private set

    // The loop the guide showed (W3) and how far it got; the spill shown but not deep enough (W2).
    private var loopCell = -1
    private var loopBest = 0f
    private var loopTime = 0
    private var spillCell = -1
    private var spillWasReady = false

    init {
        points.add(TracePoint(0, downX, downY))
    }

    private fun rel(time: Long): Int = (time - downTime).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    /** One touch point as fed to the engine. */
    fun point(x: Float, y: Float, time: Long) {
        lastTime = maxOf(lastTime, time)
        if (!moved && (abs(x - downX) >= flick || abs(y - downY) >= flick)) moved = true
        points.add(TracePoint(rel(time), x, y))
        if (points.size > MAX_POINTS) thin(points)
    }

    override fun onCorner(time: Long, x: Float, y: Float, bendDeg: Float, cell: Int, outcome: CornerOutcome) {
        if (corners.size < MAX_MARKS) corners.add(CornerMark(rel(time), x, y, bendDeg, cell, outcome))
    }

    override fun onEvent(time: Long, kind: StrokeEventKind, cell: Int, letter: Char, count: Int) {
        if (kind == StrokeEventKind.LOOP && cell == loopCell) loopCell = -1
        if (kind == StrokeEventKind.SPILL) spillCell = -1
        if (events.size < MAX_MARKS) events.add(EventMark(rel(time), kind, cell, letter, count))
    }

    /**
     * After each move of a word stroke: the loop the guide shows ([cell] -1 for none,
     * [progress] 0..1). A loop shown that disappears without closing is logged as
     * [StrokeEventKind.LOOP_MISS] with its best progress in percent.
     */
    fun loopState(time: Long, cell: Int, progress: Float) {
        if (cell == loopCell) {
            if (cell >= 0 && progress > loopBest) {
                loopBest = progress
                loopTime = rel(time)
            }
            return
        }
        flushLoop()
        loopCell = cell
        loopBest = if (cell >= 0) progress else 0f
        loopTime = rel(time)
    }

    private fun flushLoop() {
        if (loopCell >= 0 && events.size < MAX_MARKS) {
            events.add(EventMark(loopTime, StrokeEventKind.LOOP_MISS, loopCell, boxes[loopCell].letter, (loopBest * 100f).roundToInt()))
        }
        loopCell = -1
    }

    /**
     * After each move of a word stroke: the cell the finger is out of the 12 keys from
     * with a flick letter there ([cell] -1 for none), and whether it is far enough out.
     * Back in (the cell turns -1 while the finger still moves) without ever being far
     * enough: [StrokeEventKind.SPILL_MISS].
     */
    fun spillState(time: Long, cell: Int, ready: Boolean) {
        if (cell == spillCell) {
            spillWasReady = spillWasReady || ready
            return
        }
        if (spillCell >= 0 && !spillWasReady && events.size < MAX_MARKS) {
            events.add(EventMark(rel(time), StrokeEventKind.SPILL_MISS, spillCell, boxes[spillCell].letter, 0))
        }
        spillCell = cell
        spillWasReady = ready
    }

    /**
     * The touch ended at [time] (null: committed by another finger) sending [romaji].
     * Null when the touch was a tap (never past the flick distance): not recorded.
     */
    fun finish(time: Long?, romaji: String, outcome: StrokeOutcome): StrokeRecord? {
        if (!moved) return null
        // A loop still under way at the release did not close; a spill still out is the overshoot / cancel, not a miss.
        flushLoop()
        val end = time ?: lastTime
        return StrokeRecord(
            startedAt = startedAt,
            mode = mode,
            outcome = outcome,
            origin = origin,
            durationMs = (end - downTime).coerceAtLeast(0L),
            romaji = romaji,
            density = density,
            cells = boxes,
            points = points.toList(),
            corners = corners.toList(),
            events = events.sortedBy { it.t },
        )
    }

    companion object {
        /** Points kept per stroke; beyond it every other point is dropped (the first and last stay). */
        const val MAX_POINTS = 600

        /** Corners / events kept per stroke. */
        const val MAX_MARKS = 200

        internal fun thin(points: MutableList<TracePoint>) {
            if (points.size < 3) return
            val last = points.last()
            val kept = points.filterIndexed { i, _ -> i % 2 == 0 }.toMutableList()
            if (kept.last() != last) kept.add(last)
            points.clear()
            points.addAll(kept)
        }
    }
}
