package org.mozkey.inputmethod.keyboard

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * What the debug viewer shows of the records (design stroke-debug): the cells the path
 * went through, the cells that got a letter, the "惜しい角" (bends the corner rule did
 * not take) and a summary. Plain Kotlin, unit tested.
 */
object StrokeAnalysis {

    /** In [passedCells]: the path was outside the 12 keys. */
    const val OUTSIDE = -2

    /**
     * The cells the path went through, in order, each run once: the cell holding each
     * point, [OUTSIDE] for points outside the 12 keys; points in the gaps between cells
     * do not break a run.
     */
    fun passedCells(r: StrokeRecord): List<Int> {
        if (r.cells.isEmpty()) return emptyList()
        val left = r.cells.minOf { it.left }
        val top = r.cells.minOf { it.top }
        val right = r.cells.maxOf { it.right }
        val bottom = r.cells.maxOf { it.bottom }
        val out = ArrayList<Int>()
        for (p in r.points) {
            val cell = r.cells.indexOfFirst { it.inset(p.x, p.y) >= 0f }
            val c = when {
                cell >= 0 -> cell
                p.x < left || p.x > right || p.y < top || p.y > bottom -> OUTSIDE
                else -> continue
            }
            if (out.lastOrNull() != c) out.add(c)
        }
        return out
    }

    /**
     * The cells that got a letter: the start, corners registered, rests, spills, loops
     * and Y (アルテ改: S T N R) on entry (a Y dropped later as a straight pass is still listed: it was
     * registered for a while; the event list shows the drop).
     */
    fun registeredCells(r: StrokeRecord): Set<Int> {
        val out = LinkedHashSet<Int>()
        out.add(r.origin)
        for (c in r.corners) if (c.outcome == CornerOutcome.REGISTERED && c.cell >= 0) out.add(c.cell)
        for (e in r.events) {
            when (e.kind) {
                StrokeEventKind.REST, StrokeEventKind.SPILL, StrokeEventKind.LOOP, StrokeEventKind.Y_ENTER,
                StrokeEventKind.N_ENTER ->
                    if (e.cell >= 0) out.add(e.cell)
                else -> {}
            }
        }
        return out
    }

    /** A bend of the path the corner rule did not take (estimated from the points, not by the engine). */
    data class NearMiss(val t: Int, val x: Float, val y: Float, val bendDeg: Float, val cell: Int)

    /** Resampling step for [nearMisses], dp. */
    const val NEAR_STEP_DP = 4f

    /** The arms on each side of a bend, dp (about the corner distance of the engines). */
    const val NEAR_ARM_DP = 16f

    /** Bends from this many degrees are listed (the corner rule wants [StrokeEngine.CORNER_DEG] and a long enough arm). */
    const val NEAR_MIN_DEG = 20f

    /** A bend this close (dp) to a corner the engine reported is that corner, not a near miss. */
    const val NEAR_CORNER_DP = 14f

    /**
     * The bends of the path (the heading change between [NEAR_ARM_DP] before and after a
     * point, the path resampled every [NEAR_STEP_DP]) of [NEAR_MIN_DEG] or more that no
     * corner the engine reported (whatever became of it) is near: where the finger turned
     * but too gently or too briefly for the corner rule. Local maxima only, one per bend;
     * not on the start key before the finger first left it.
     */
    fun nearMisses(r: StrokeRecord): List<NearMiss> {
        val step = NEAR_STEP_DP * r.density
        val nodes = resample(r.points, step)
        val arm = (NEAR_ARM_DP / NEAR_STEP_DP).roundToInt().coerceAtLeast(1)
        if (nodes.size < 2 * arm + 1) return emptyList()
        val bends = FloatArray(nodes.size)
        for (i in arm until nodes.size - arm) {
            val a = nodes[i - arm]
            val b = nodes[i]
            val c = nodes[i + arm]
            bends[i] = TurnEngine.angleDiff(TurnEngine.angleOf(b.x - a.x, b.y - a.y), TurnEngine.angleOf(c.x - b.x, c.y - b.y))
        }
        // Still on the start key since the touch-down: no letter can be missed there.
        val startBox = r.cells.getOrNull(r.origin)
        var firstOff = 0
        if (startBox != null) {
            while (firstOff < nodes.size && startBox.inset(nodes[firstOff].x, nodes[firstOff].y) >= 0f) firstOff++
        }
        val near = NEAR_CORNER_DP * r.density
        val picks = ArrayList<Int>()
        for (i in maxOf(arm, firstOff) until nodes.size - arm) {
            val v = bends[i]
            if (v < NEAR_MIN_DEG || v < bends[i - 1] || v <= bends[i + 1]) continue
            val p = nodes[i]
            if (r.corners.any { hypot(it.x - p.x, it.y - p.y) <= near }) continue
            // One per bend: a stronger one within an arm on either side wins.
            val prev = picks.lastOrNull()
            if (prev != null && i - prev <= 2 * arm) {
                if (bends[prev] >= v) continue
                picks.removeAt(picks.size - 1)
            }
            picks.add(i)
        }
        return picks.map { i ->
            val p = nodes[i]
            NearMiss(p.t, p.x, p.y, bends[i], r.cells.indexOfFirst { it.inset(p.x, p.y) >= 0f })
        }
    }

    /** The path every [step] pixels along its length (times interpolated). */
    internal fun resample(points: List<TracePoint>, step: Float): List<TracePoint> {
        if (points.isEmpty() || step <= 0f) return points
        val out = ArrayList<TracePoint>()
        out.add(points[0])
        var carry = 0f
        for (k in 1 until points.size) {
            val a = points[k - 1]
            val b = points[k]
            val len = hypot(b.x - a.x, b.y - a.y)
            if (len == 0f) continue
            var d = step - carry
            while (d <= len) {
                val f = d / len
                out.add(TracePoint((a.t + (b.t - a.t) * f).roundToInt(), a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f))
                d += step
            }
            carry = len - (d - step)
        }
        return out
    }

    /** The finger's place at [t] ms (interpolated between the points), or null without points. */
    fun pointAt(points: List<TracePoint>, t: Int): TracePoint? {
        if (points.isEmpty()) return null
        if (t <= points.first().t) return points.first()
        for (k in 1 until points.size) {
            val b = points[k]
            if (b.t >= t) {
                val a = points[k - 1]
                val f = if (b.t == a.t) 1f else (t - a.t).toFloat() / (b.t - a.t)
                return TracePoint(t, a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
            }
        }
        return points.last()
    }

    /** The tag the trace view draws for an event ("止K×2", "張B", "◯G", "◯62%"), or null for none. */
    fun eventTag(kind: StrokeEventKind, letter: Char, count: Int): String? = when (kind) {
        StrokeEventKind.REST -> "止${letter.uppercaseChar()}×$count"
        StrokeEventKind.SPILL -> "張${letter.uppercaseChar()}"
        StrokeEventKind.LOOP -> "◯${letter.uppercaseChar()}"
        StrokeEventKind.LOOP_MISS -> "◯$count%"
        StrokeEventKind.SPILL_MISS -> "張不足"
        StrokeEventKind.Y_DROP -> "Y素通り"
        // アルテ改's entry keys (S T N R): by the letter ("N素通り", "S素通り").
        StrokeEventKind.N_DROP -> "${letter.uppercaseChar()}素通り"
        StrokeEventKind.CLEAR -> "取消"
        StrokeEventKind.Y_ENTER, StrokeEventKind.N_ENTER -> null
    }

    /** One line per corner / event / near miss, in time order, for the detail screen. */
    fun timeline(r: StrokeRecord): List<String> {
        fun cell(i: Int) = r.cells.getOrNull(i)?.label ?: "外"
        val rows = ArrayList<Pair<Int, String>>()
        for (c in r.corners) rows.add(c.t to "角 ${cell(c.cell)} ${c.bendDeg.roundToInt()}° → ${c.outcome.label}")
        for (e in r.events) {
            val detail = when (e.kind) {
                StrokeEventKind.REST -> "${e.letter.uppercaseChar()} ×${e.count}"
                StrokeEventKind.LOOP_MISS -> "${cell(e.cell)} ${e.count}%"
                StrokeEventKind.SPILL, StrokeEventKind.LOOP -> "${cell(e.cell)} → ${e.letter.uppercaseChar()}" + if (e.count > 1) " ×${e.count}" else ""
                else -> cell(e.cell)
            }
            rows.add(e.t to "${e.kind.label} $detail")
        }
        for (m in nearMisses(r)) rows.add(m.t to "惜しい曲がり ${cell(m.cell)} ${m.bendDeg.roundToInt()}°（推定）")
        return rows.sortedBy { it.first }.map { "${it.first} ms  ${it.second}" }
    }

    /** "K → A → 外 → A" for [passedCells]. */
    fun cellPath(r: StrokeRecord, cells: List<Int> = passedCells(r)): String =
        cells.joinToString(" → ") { if (it == OUTSIDE) "外" else r.cells.getOrNull(it)?.label ?: "?" }

    /** The list row: "12/21 14:03:05  きょうと (kyouto)  640 ms". */
    fun listLine(r: StrokeRecord): String {
        val result = when (r.outcome) {
            StrokeOutcome.CANCEL -> "× 取り消し"
            StrokeOutcome.SYMBOL -> "記号・切替"
            else -> if (r.romaji.isEmpty()) "（なし）" else "${r.kana} (${r.romaji})"
        }
        return "${time(r.startedAt)}  $result  ${r.durationMs} ms"
    }

    fun time(wall: Long): String = SimpleDateFormat("MM/dd HH:mm:ss", Locale.JAPAN).format(Date(wall))

    /** The summary over many records. */
    data class Summary(
        val count: Int,
        /** Average duration of the records that were strokes or cancels (ms), 0 for none. */
        val averageMs: Long,
        /** Cancels among strokes + cancels (0..1). */
        val cancelRate: Float,
        val cancels: Int,
        /** Touches that moved but stayed on their key (a stroke meant, a letter got). */
        val keyOnly: Int,
        /** Cells by how often a bend there was not taken ([nearMisses]; "外" outside the cells), most first. */
        val missedCells: List<Pair<String, Int>>,
        /** Loops shown that never closed / spills not far enough out. */
        val loopMisses: Int,
        val spillMisses: Int,
        /** How the corners the engine found ended, most first (registered included). */
        val cornerOutcomes: List<Pair<CornerOutcome, Int>>,
    )

    fun summarize(records: List<StrokeRecord>): Summary {
        val strokes = records.filter { it.outcome == StrokeOutcome.STROKE || it.outcome == StrokeOutcome.CANCEL }
        val cancels = records.count { it.outcome == StrokeOutcome.CANCEL }
        val missed = HashMap<String, Int>()
        val outcomes = HashMap<CornerOutcome, Int>()
        var loopMisses = 0
        var spillMisses = 0
        for (r in records) {
            for (m in nearMisses(r)) {
                val label = r.cells.getOrNull(m.cell)?.label ?: "外"
                missed[label] = (missed[label] ?: 0) + 1
            }
            for (c in r.corners) outcomes[c.outcome] = (outcomes[c.outcome] ?: 0) + 1
            loopMisses += r.events.count { it.kind == StrokeEventKind.LOOP_MISS }
            spillMisses += r.events.count { it.kind == StrokeEventKind.SPILL_MISS }
        }
        return Summary(
            count = records.size,
            averageMs = if (strokes.isEmpty()) 0L else strokes.sumOf { it.durationMs } / strokes.size,
            cancelRate = if (strokes.isEmpty()) 0f else cancels.toFloat() / strokes.size,
            cancels = cancels,
            keyOnly = records.count { it.outcome == StrokeOutcome.KEY },
            missedCells = missed.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key to it.value },
            loopMisses = loopMisses,
            spillMisses = spillMisses,
            cornerOutcomes = outcomes.entries.sortedByDescending { it.value }.map { it.key to it.value },
        )
    }

    /** The summary as text lines for the viewer. */
    fun summaryText(s: Summary): String {
        if (s.count == 0) return "記録はまだありません。"
        val lines = ArrayList<String>()
        lines.add("記録 ${s.count} 件")
        lines.add("平均所要時間 ${s.averageMs} ms（入力・取り消しのみ）")
        lines.add("取り消し率 ${(s.cancelRate * 100f).roundToInt()} %（${s.cancels} 件）")
        lines.add("キー内で終わった（なぞりのつもりが1文字） ${s.keyOnly} 件")
        if (s.missedCells.isNotEmpty()) {
            lines.add("惜しい曲がりが多いセル: " + s.missedCells.take(5).joinToString("、") { "${it.first} ${it.second}" })
        }
        if (s.loopMisses > 0 || s.spillMisses > 0) {
            lines.add("一周に届かず ${s.loopMisses} 回・張り出し不足 ${s.spillMisses} 回")
        }
        if (s.cornerOutcomes.isNotEmpty()) {
            lines.add("角の扱い: " + s.cornerOutcomes.joinToString("、") { "${it.first.label} ${it.second}" })
        }
        return lines.joinToString("\n")
    }
}
