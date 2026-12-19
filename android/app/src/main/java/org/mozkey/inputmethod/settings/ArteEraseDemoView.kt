package org.mozkey.inputmethod.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import kotlin.math.min

/**
 * The ⌫ flick on the help screen (design §22.5): the words of an [ArteEraseDemo] in a
 * small text field (one underline per stroke), under it the top row of the アルテ keys
 * with ⌫ at its right end. A finger presses ⌫, flicks to the left and lifts, and the
 * last stroke goes whole; then the one before it. The bubble above ⌫ is drawn as the
 * keyboard draws it.
 *
 * Colors from [Ui]; the size follows the width. Tapping pauses and resumes; with the
 * system's animations off it starts paused at the moment the flick is recognized.
 */
class ArteEraseDemoView(
    context: Context,
    private val demo: ArteEraseDemo,
    private val ui: Ui,
) : View(context) {

    private var keyWidth = 0f
    private var keyHeight = 0f
    private var rowLeft = 0f
    private var rowTop = 0f
    private var fieldTop = 0f
    private var fieldHeight = 0f
    private var captionTop = 0f
    private val gap = dp(4f)

    private var startedAt = SystemClock.uptimeMillis()
    private var paused = !ValueAnimator.areAnimatorsEnabled()
    private var pausedAt = -1L

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.divider }
    private val functionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (ui.secondary and 0x00FFFFFF) or 0x40000000
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.text
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val fieldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ui.divider
        strokeWidth = dp(1.5f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.text
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2f)
        strokeCap = Paint.Cap.ROUND
    }
    private val fingerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (ui.accent and 0x00FFFFFF) or 0x55000000 }
    private val fingerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ui.accent
        strokeWidth = dp(2f)
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = (ui.accent and 0x00FFFFFF) or 0xB0000000.toInt()
        strokeWidth = dp(4f)
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ui.accent
        strokeWidth = dp(1.5f)
    }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.secondary
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { togglePause() }
        updateDescription()
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    // ------------------------------------------------------------------ layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val key = keyWidthFor(width.toFloat())
        val height = key * ArteWordDemoView.KEY_ASPECT * (FIELD_ROWS + BUBBLE_ROWS + 1f) + gap * 3 + sp(NOTE_SP) * 2f
        setMeasuredDimension(width, height.toInt())
    }

    /** Four keys (three アルテ keys and ⌫) and a little room; never wider than a phone's keys. */
    private fun keyWidthFor(width: Float): Float = min(width / 4.6f, dp(ArteWordDemoView.MAX_KEY_DP))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        keyWidth = keyWidthFor(w.toFloat())
        keyHeight = keyWidth * ArteWordDemoView.KEY_ASPECT
        rowLeft = (w - keyWidth * 4) / 2
        fieldTop = gap
        fieldHeight = keyHeight * FIELD_ROWS
        rowTop = fieldTop + fieldHeight + gap + keyHeight * BUBBLE_ROWS
        captionTop = rowTop + keyHeight + gap
        labelPaint.textSize = min(keyHeight * 0.42f, sp(20f))
        textPaint.textSize = min(fieldHeight * 0.5f, sp(22f))
        bubbleText.textSize = min(keyHeight * 0.36f, sp(16f))
        notePaint.textSize = sp(NOTE_SP)
    }

    // ------------------------------------------------------------------ playback

    private fun elapsed(): Long {
        if (paused) {
            // Paused from the start (animations off): the flick recognized, the bubble armed.
            if (pausedAt < 0) pausedAt = demo.downTime(0) + ArteEraseDemo.LIFT_MS - 1
            return pausedAt
        }
        return (SystemClock.uptimeMillis() - startedAt) % demo.duration
    }

    private fun togglePause() {
        if (paused) {
            startedAt = SystemClock.uptimeMillis() - (if (pausedAt >= 0) pausedAt else 0L)
            paused = false
        } else {
            pausedAt = elapsed()
            paused = true
        }
        updateDescription()
        invalidate()
    }

    private fun updateDescription() {
        val state = if (paused) "停止中。タップで再生" else "再生中。タップで一時停止"
        contentDescription = "⌫ を左へはらって、なぞり1回分をまるごと消すアニメーション（$state）"
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val frame = demo.frame(elapsed())
        drawField(canvas, frame)
        drawKeys(canvas, frame)
        val back = backspaceRect()
        val cx = back.centerX() - frame.offset * keyWidth
        val cy = back.centerY()
        if (frame.down) {
            if (frame.offset > 0f) canvas.drawLine(back.centerX(), cy, cx, cy, trailPaint)
            val r = dp(ArteWordDemoView.FINGER_DP)
            canvas.drawCircle(cx, cy, r, fingerPaint)
            canvas.drawCircle(cx, cy, r, fingerEdge)
        }
        frame.bubble?.let { drawBubble(canvas, it) }
        drawCaption(canvas, frame)
        if (paused) drawPausedMark(canvas)
        if (!paused) postInvalidateOnAnimation()
    }

    private fun backspaceRect(): RectF {
        val l = rowLeft + 3 * keyWidth + gap / 2
        return RectF(l, rowTop + gap / 2, l + keyWidth - gap, rowTop + keyHeight - gap / 2)
    }

    /** The composition: each stroke underlined on its own; the one being erased in the accent color. */
    private fun drawField(canvas: Canvas, frame: ArteEraseDemo.Frame) {
        rect.set(rowLeft + gap / 2, fieldTop, rowLeft + keyWidth * 4 - gap / 2, fieldTop + fieldHeight)
        canvas.drawRoundRect(rect, dp(8f), dp(8f), fieldPaint)
        val text = frame.segments.joinToString("")
        val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2
        var x = rect.left + dp(12f)
        val lineY = baseline + textPaint.descent() + dp(1f)
        frame.segments.forEachIndexed { i, segment ->
            val w = textPaint.measureText(segment)
            val target = i == frame.target
            textPaint.color = if (target) ui.accent else ui.text
            canvas.drawText(segment, x, baseline, textPaint)
            underlinePaint.color = if (target) ui.accent else ui.secondary
            if (w > 0f) canvas.drawLine(x + dp(2f), lineY, x + w - dp(2f), lineY, underlinePaint)
            x += w + dp(3f)
        }
        // The caret after the text.
        underlinePaint.color = ui.accent
        canvas.drawLine(x, rect.centerY() - fieldHeight * 0.25f, x, rect.centerY() + fieldHeight * 0.25f, underlinePaint)
        if (text.isEmpty()) {
            notePaint.textAlign = Paint.Align.LEFT
            canvas.drawText("（入力中の文字なし）", x + dp(8f), baseline, notePaint)
            notePaint.textAlign = Paint.Align.CENTER
        }
    }

    /** The top row of the アルテ keys and ⌫ (pressed while the finger is on it). */
    private fun drawKeys(canvas: Canvas, frame: ArteEraseDemo.Frame) {
        val radius = dp(8f)
        val top = ArteWordDemo.KEYS[0]
        for (column in 0 until 3) {
            val l = rowLeft + column * keyWidth + gap / 2
            rect.set(l, rowTop + gap / 2, l + keyWidth - gap, rowTop + keyHeight - gap / 2)
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
            canvas.drawText(top[column].toString(), rect.centerX(), rect.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2, labelPaint)
        }
        val back = backspaceRect()
        canvas.drawRoundRect(back, radius, radius, if (frame.down) fingerPaint else functionPaint)
        canvas.drawText("⌫", back.centerX(), back.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2, labelPaint)
    }

    /** As on the keyboard: above ⌫, reaching left; accent-filled once the flick counts. */
    private fun drawBubble(canvas: Canvas, bubble: ArteEraseDemo.Bubble) {
        val label = if (bubble.armed) "${bubble.text} をまるごと消す" else "← まるごと ${bubble.text}"
        val back = backspaceRect()
        val w = (bubbleText.measureText(label) + dp(16f)).coerceAtMost(back.right - rowLeft)
        val h = keyHeight * BUBBLE_ROWS - gap
        rect.set(back.right - w, rowTop - h, back.right, rowTop - gap / 2)
        val radius = dp(8f)
        bubblePaint.color = if (bubble.armed) ui.accent else ui.divider
        canvas.drawRoundRect(rect, radius, radius, bubblePaint)
        if (!bubble.armed) canvas.drawRoundRect(rect, radius, radius, bubbleEdge)
        bubbleText.color = if (bubble.armed) ui.onAccent else ui.text
        canvas.drawText(label, rect.centerX(), rect.centerY() - (bubbleText.ascent() + bubbleText.descent()) / 2, bubbleText)
    }

    private fun drawCaption(canvas: Canvas, frame: ArteEraseDemo.Frame) {
        val note = when {
            frame.bubble?.armed == true -> "離すと「${frame.bubble.text}」がまるごと消える"
            frame.down -> "⌫ を押したまま左へはらう"
            frame.segments.isEmpty() -> "なぞり1回分ずつ消えました"
            else -> "下線1本＝なぞり1回（" + demo.strokes.joinToString("") { "「$it」" } + "）"
        }
        canvas.drawText(note, width / 2f, captionTop - notePaint.ascent(), notePaint)
    }

    private fun drawPausedMark(canvas: Canvas) {
        val s = dp(10f)
        val x = width - dp(16f) - s
        val y = dp(10f)
        path.reset()
        path.moveTo(x, y)
        path.lineTo(x + s, y + s / 2 * 1.15f)
        path.lineTo(x, y + s * 1.15f)
        path.close()
        bubblePaint.color = ui.accent
        bubblePaint.alpha = 180
        canvas.drawPath(path, bubblePaint)
        bubblePaint.alpha = 255
    }

    companion object {
        /** The text field and the bubble's room, in key heights. */
        const val FIELD_ROWS = 1.1f
        const val BUBBLE_ROWS = 0.9f
        const val NOTE_SP = 13f
    }
}
