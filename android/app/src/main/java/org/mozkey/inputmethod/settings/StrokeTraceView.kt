package org.mozkey.inputmethod.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import org.mozkey.inputmethod.keyboard.CornerOutcome
import org.mozkey.inputmethod.keyboard.StrokeAnalysis
import org.mozkey.inputmethod.keyboard.StrokeEventKind
import org.mozkey.inputmethod.keyboard.StrokeRecord
import kotlin.math.max
import kotlin.math.min

/**
 * One recorded stroke drawn over the 12 keys as they were (design stroke-debug): the
 * cells that got a letter filled with the accent, the cells only passed through
 * tinted, the path from blue (touch-down) to red (lift) with a dot every 100 ms, the
 * corners the engine found (filled = registered and numbered in order, hollow × =
 * ignored), the 惜しい曲がり (orange triangles with their angle) and the events
 * (止まり, 張り出し, 一周 …) as small tags. [play] replays it in real time (or slower).
 */
class StrokeTraceView(context: Context, private val ui: Ui) : View(context) {

    private var record: StrokeRecord? = null
    private var registered: Set<Int> = emptySet()
    private var passed: Set<Int> = emptySet()
    private var nearMisses: List<StrokeAnalysis.NearMiss> = emptyList()

    // Fit: record pixels → view pixels.
    private val bounds = RectF()
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    // Playback (not playing = the whole stroke shown).
    private var playStart = 0L
    private var playSpeed = 1f
    private var playing = false

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val path = Path()

    fun show(r: StrokeRecord) {
        record = r
        registered = StrokeAnalysis.registeredCells(r)
        passed = StrokeAnalysis.passedCells(r).filter { it >= 0 }.toSet()
        nearMisses = StrokeAnalysis.nearMisses(r)
        bounds.set(r.cells.minOf { it.left }, r.cells.minOf { it.top }, r.cells.maxOf { it.right }, r.cells.maxOf { it.bottom })
        for (p in r.points) bounds.union(p.x, p.y)
        val pad = 12f * r.density
        bounds.inset(-pad, -pad)
        playing = false
        requestLayout()
        invalidate()
    }

    /** Replays the stroke from the touch-down at [speed] (1 = real time). */
    fun play(speed: Float = 1f) {
        if (record == null) return
        playSpeed = speed
        playStart = SystemClock.uptimeMillis()
        playing = true
        postInvalidateOnAnimation()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val aspect = if (bounds.width() > 0f) bounds.height() / bounds.width() else 1.2f
        val height = (width * aspect.coerceIn(0.6f, 1.6f)).toInt()
        setMeasuredDimension(width, height)
    }

    private fun sx(x: Float) = offsetX + (x - bounds.left) * scale
    private fun sy(y: Float) = offsetY + (y - bounds.top) * scale

    override fun onDraw(canvas: Canvas) {
        val r = record ?: return
        if (bounds.width() <= 0f || bounds.height() <= 0f) return
        scale = min(width / bounds.width(), height / bounds.height())
        offsetX = (width - bounds.width() * scale) / 2f
        offsetY = (height - bounds.height() * scale) / 2f

        val now = if (playing) ((SystemClock.uptimeMillis() - playStart) * playSpeed).toLong() else Long.MAX_VALUE
        if (playing && now >= r.durationMs + HOLD_MS) playing = false
        val until = if (playing) now else Long.MAX_VALUE

        // ---- cells
        val cellText = dp(15f)
        labelPaint.textSize = cellText
        for ((i, c) in r.cells.withIndex()) {
            rect.set(sx(c.left), sy(c.top), sx(c.right), sy(c.bottom))
            val reached = registeredBy(r, i, until)
            cellPaint.color = when {
                reached -> (ui.accent and 0x00FFFFFF) or 0x80000000.toInt()
                i in passed && passedBy(r, i, until) -> (PASSED_COLOR and 0x00FFFFFF) or (if (ui.night) 0x50000000 else 0x40000000)
                else -> ui.divider
            }
            canvas.drawRoundRect(rect, dp(6f), dp(6f), cellPaint)
            if (i == r.origin) {
                markPaint.style = Paint.Style.STROKE
                markPaint.strokeWidth = dp(2f)
                markPaint.color = ui.text
                canvas.drawRoundRect(rect, dp(6f), dp(6f), markPaint)
            }
            labelPaint.color = ui.text
            canvas.drawText(c.label, rect.centerX(), rect.centerY() + cellText / 3f, labelPaint)
        }

        // ---- path, colored by time
        val points = r.points.filter { it.t <= until }
        linePaint.strokeWidth = dp(3f)
        val total = max(1L, r.durationMs).toFloat()
        for (k in 1 until points.size) {
            val a = points[k - 1]
            val b = points[k]
            linePaint.color = timeColor(b.t / total)
            canvas.drawLine(sx(a.x), sy(a.y), sx(b.x), sy(b.y), linePaint)
        }
        // A dot every 100 ms, a number of tenths every 500 ms.
        textPaint.textSize = dp(9f)
        var tick = TICK_MS
        while (tick <= min(until, r.durationMs)) {
            val p = StrokeAnalysis.pointAt(r.points, tick.toInt()) ?: break
            dotPaint.color = timeColor(tick / total)
            canvas.drawCircle(sx(p.x), sy(p.y), dp(2.5f), dotPaint)
            if (tick % 500L == 0L) {
                textPaint.color = ui.secondary
                canvas.drawText("%.1f".format(tick / 1000f), sx(p.x) + dp(9f), sy(p.y) - dp(5f), textPaint)
            }
            tick += TICK_MS
        }
        r.points.firstOrNull()?.let {
            dotPaint.color = timeColor(0f)
            canvas.drawCircle(sx(it.x), sy(it.y), dp(5f), dotPaint)
        }

        // ---- corners: registered (numbered), ignored (hollow ×)
        var n = 0
        textPaint.textSize = dp(10f)
        for (c in r.corners) {
            if (c.t > until) continue
            val x = sx(c.x)
            val y = sy(c.y)
            if (c.outcome == CornerOutcome.REGISTERED) {
                n++
                markPaint.style = Paint.Style.FILL
                markPaint.color = ui.accent
                canvas.drawCircle(x, y, dp(8f), markPaint)
                textPaint.color = ui.onAccent
                canvas.drawText(n.toString(), x, y + dp(3.5f), textPaint)
            } else {
                markPaint.style = Paint.Style.STROKE
                markPaint.strokeWidth = dp(2f)
                markPaint.color = IGNORED_COLOR
                canvas.drawCircle(x, y, dp(7f), markPaint)
                canvas.drawLine(x - dp(4f), y - dp(4f), x + dp(4f), y + dp(4f), markPaint)
                canvas.drawLine(x - dp(4f), y + dp(4f), x + dp(4f), y - dp(4f), markPaint)
            }
        }

        // ---- near misses: an orange triangle with the angle
        for (m in nearMisses) {
            if (m.t > until) continue
            val x = sx(m.x)
            val y = sy(m.y)
            path.reset()
            path.moveTo(x, y - dp(7f))
            path.lineTo(x - dp(6f), y + dp(4f))
            path.lineTo(x + dp(6f), y + dp(4f))
            path.close()
            markPaint.style = Paint.Style.FILL
            markPaint.color = NEAR_COLOR
            canvas.drawPath(path, markPaint)
            textPaint.color = NEAR_COLOR
            canvas.drawText("${m.bendDeg.toInt()}°", x, y + dp(15f), textPaint)
        }

        // ---- events: tags at the finger's place then
        textPaint.textSize = dp(10f)
        for (e in r.events) {
            if (e.t > until) continue
            val p = StrokeAnalysis.pointAt(r.points, e.t) ?: continue
            val tag = StrokeAnalysis.eventTag(e.kind, e.letter, e.count) ?: continue
            textPaint.color = if (e.kind == StrokeEventKind.LOOP_MISS || e.kind == StrokeEventKind.SPILL_MISS) NEAR_COLOR else ui.text
            canvas.drawText(tag, sx(p.x), sy(p.y) - dp(11f), textPaint)
        }

        // ---- the finger while replaying
        if (playing) {
            StrokeAnalysis.pointAt(r.points, now.toInt().coerceAtMost(r.durationMs.toInt()))?.let {
                dotPaint.color = (ui.text and 0x00FFFFFF) or 0x60000000
                canvas.drawCircle(sx(it.x), sy(it.y), dp(12f), dotPaint)
            }
            postInvalidateOnAnimation()
        }
    }

    private fun registeredBy(r: StrokeRecord, cell: Int, until: Long): Boolean {
        if (cell !in registered) return false
        if (until == Long.MAX_VALUE || cell == r.origin) return true
        return r.corners.any { it.cell == cell && it.outcome == CornerOutcome.REGISTERED && it.t <= until } ||
            r.events.any { it.cell == cell && it.t <= until && it.kind in LETTER_EVENTS }
    }

    private fun passedBy(r: StrokeRecord, cell: Int, until: Long): Boolean =
        until == Long.MAX_VALUE || r.points.any { it.t <= until && r.cells[cell].inset(it.x, it.y) >= 0f }

    private fun timeColor(f: Float): Int {
        val t = f.coerceIn(0f, 1f)
        val red = (0x30 + (0xE0 - 0x30) * t).toInt()
        val blue = (0xE0 + (0x30 - 0xE0) * t).toInt()
        return (0xFF shl 24) or (red shl 16) or (0x60 shl 8) or blue
    }

    private fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    companion object {
        private const val TICK_MS = 100L
        private const val HOLD_MS = 600L
        private val PASSED_COLOR = 0xFF5A8DEE.toInt()
        private val IGNORED_COLOR = 0xFFD9534F.toInt()
        private val NEAR_COLOR = 0xFFF0932B.toInt()
        private val LETTER_EVENTS = setOf(StrokeEventKind.REST, StrokeEventKind.SPILL, StrokeEventKind.LOOP, StrokeEventKind.Y_ENTER, StrokeEventKind.N_ENTER)
    }
}
