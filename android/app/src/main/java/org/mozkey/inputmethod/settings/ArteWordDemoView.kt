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
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.FLICKS
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.KEYS
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.column
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.kana
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.letters
import org.mozkey.inputmethod.settings.ArteWordDemo.Companion.row
import kotlin.math.min

/**
 * The アルテ 12 keys in small with a finger drawing one [ArteWordDemo] over them, over
 * and over (a GIF-like loop): its path, the keys whose letters went in, a ring while
 * it rests, a bubble out of the keys or after a loop, and the word so far underneath.
 *
 * Colors come from [Ui] (follows light / dark); the size follows the width it gets.
 * Tapping pauses and resumes. With the system's animations off it starts paused on
 * the finished word. Off screen it is not drawn, so it costs nothing there.
 */
class ArteWordDemoView(
    context: Context,
    private val demo: ArteWordDemo,
    private val ui: Ui,
) : View(context) {

    // ---- geometry (laid out in onSizeChanged): the 12 keys' block starts at (blockLeft, blockTop)
    private var keyWidth = 0f
    private var keyHeight = 0f
    private var blockLeft = 0f
    private var blockTop = 0f
    private val gap = dp(4f)
    private var captionTop = 0f

    private val geometry = object : ArteWordDemo.Geometry {
        override fun centerX(key: Char): Float = blockLeft + (column(key) + 0.5f) * keyWidth
        override fun centerY(key: Char): Float = blockTop + (row(key) + 0.5f) * keyHeight
        override val left: Float get() = blockLeft + gap / 2
        override val top: Float get() = blockTop + gap / 2
        override val right: Float get() = blockLeft + keyWidth * 3 - gap / 2
        override val bottom: Float get() = blockTop + keyHeight * 4 - gap / 2
        override val keyWidth: Float get() = this@ArteWordDemoView.keyWidth
        override val keyHeight: Float get() = this@ArteWordDemoView.keyHeight
    }

    private var track: ArteWordDemo.Track? = null

    // ---- playback
    private var startedAt = SystemClock.uptimeMillis()
    private var paused = !ValueAnimator.areAnimatorsEnabled()
    /** Where a paused animation stands (ms into the loop). */
    private var pausedAt = -1L

    // ---- paints
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.divider }
    private val enteredPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.text
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val flickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.secondary
        textAlign = Paint.Align.CENTER
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = (ui.accent and 0x00FFFFFF) or 0xB0000000.toInt()
        strokeWidth = dp(4f)
    }
    private val fingerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (ui.accent and 0x00FFFFFF) or 0x55000000 }
    private val fingerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ui.accent
        strokeWidth = dp(2f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ui.accent
        strokeWidth = dp(3f)
    }
    private val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.accent
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.accent }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.onAccent
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val wordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.text
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.secondary
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    private val rect = RectF()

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
        val height = MARGIN_TOP * key + 4 * key * KEY_ASPECT + MARGIN_BOTTOM * key + captionHeight()
        setMeasuredDimension(width, height.toInt())
    }

    /** Room left and right for a spill and the cancel; never wider than a phone's keys. */
    private fun keyWidthFor(width: Float): Float = min(width / (3 + 2 * MARGIN_SIDE), dp(MAX_KEY_DP))

    private fun captionHeight(): Float = sp(WORD_SP) * 1.4f + sp(NOTE_SP) * 1.6f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        keyWidth = keyWidthFor(w.toFloat())
        keyHeight = keyWidth * KEY_ASPECT
        blockLeft = (w - keyWidth * 3) / 2
        blockTop = MARGIN_TOP * keyWidth
        captionTop = blockTop + keyHeight * 4 + MARGIN_BOTTOM * keyWidth
        labelPaint.textSize = min(keyHeight * 0.42f, sp(20f))
        flickPaint.textSize = min(keyHeight * 0.24f, sp(11f))
        bubbleText.textSize = min(keyHeight * 0.4f, sp(18f))
        wordPaint.textSize = sp(WORD_SP)
        notePaint.textSize = sp(NOTE_SP)
        track = demo.track(geometry)
    }

    // ------------------------------------------------------------------ playback

    private fun elapsed(t: ArteWordDemo.Track): Long {
        if (paused) {
            if (pausedAt < 0) pausedAt = t.liftTime + 1
            return pausedAt
        }
        return (SystemClock.uptimeMillis() - startedAt) % t.duration
    }

    private fun togglePause() {
        val t = track ?: return
        if (paused) {
            // Go on from where it stood.
            startedAt = SystemClock.uptimeMillis() - (if (pausedAt >= 0) pausedAt else 0L)
            paused = false
        } else {
            pausedAt = elapsed(t)
            paused = true
        }
        updateDescription()
        invalidate()
    }

    private fun updateDescription() {
        val state = if (paused) "停止中。タップで再生" else "再生中。タップで一時停止"
        contentDescription = if (demo.word.isEmpty()) "取り消しのなぞり方のアニメーション（$state）"
        else "「${demo.word}」のなぞり方のアニメーション（$state）"
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val t = track ?: return
        val now = elapsed(t)
        val down = t.fingerDown(now)
        val entered = t.enteredAt(now)

        drawKeys(canvas, entered)
        drawTrail(canvas, t, now)
        val fx = t.x(now)
        val fy = t.y(now)
        if (down) {
            val r = dp(FINGER_DP)
            canvas.drawCircle(fx, fy, r, fingerPaint)
            canvas.drawCircle(fx, fy, r, fingerEdge)
            t.restProgress(now)?.let { (progress, count) -> drawRing(canvas, fx, fy, progress, count) }
        }
        t.bubbleAt(now)?.let { drawBubble(canvas, fx, fy, it.text) }
        drawCaption(canvas, t, now, down)
        if (paused) drawPausedMark(canvas)
        // Next frame (only while on screen: a view scrolled away is not drawn).
        if (!paused) postInvalidateOnAnimation()
    }

    private fun drawKeys(canvas: Canvas, entered: Set<Char>) {
        val radius = dp(8f)
        enteredPaint.color = (ui.accent and 0x00FFFFFF) or 0x40000000
        for (row in 0 until 4) {
            for (column in 0 until 3) {
                val key = KEYS[row][column]
                val l = blockLeft + column * keyWidth + gap / 2
                val tp = blockTop + row * keyHeight + gap / 2
                rect.set(l, tp, l + keyWidth - gap, tp + keyHeight - gap)
                canvas.drawRoundRect(rect, radius, radius, keyPaint)
                if (key in entered) canvas.drawRoundRect(rect, radius, radius, enteredPaint)
                val cx = rect.centerX()
                val cy = rect.centerY()
                canvas.drawText(key.toString(), cx, cy - (labelPaint.ascent() + labelPaint.descent()) / 2, labelPaint)
                // The flick letters in small at their side (B D W ー c L Q v X F P outside, G z M J inside).
                val inset = flickPaint.textSize * 0.75f
                val mid = -(flickPaint.ascent() + flickPaint.descent()) / 2
                FLICKS[key]?.forEach { (side, letter) ->
                    when (side) {
                        ArteWordDemo.Side.LEFT -> canvas.drawText(letter, rect.left + inset, cy + mid, flickPaint)
                        ArteWordDemo.Side.RIGHT -> canvas.drawText(letter, rect.right - inset, cy + mid, flickPaint)
                        ArteWordDemo.Side.UP -> canvas.drawText(letter, cx, rect.top + inset + mid, flickPaint)
                        ArteWordDemo.Side.DOWN -> canvas.drawText(letter, cx, rect.bottom - inset + mid, flickPaint)
                    }
                }
            }
        }
    }

    private fun drawTrail(canvas: Canvas, t: ArteWordDemo.Track, now: Long) {
        val last = t.nodeBefore(now)
        if (last == 0 && now <= t.nodes[0].t) return
        path.reset()
        path.moveTo(t.nodes[0].x, t.nodes[0].y)
        for (i in 1..last) path.lineTo(t.nodes[i].x, t.nodes[i].y)
        path.lineTo(t.x(now), t.y(now))
        canvas.drawPath(path, trailPaint)
    }

    /** One turn of the ring = one more letter (the rest schedule). */
    private fun drawRing(canvas: Canvas, x: Float, y: Float, progress: Float, count: Int) {
        val r = dp(FINGER_DP + 6f)
        rect.set(x - r, y - r, x + r, y + r)
        canvas.drawArc(rect, -90f, 360f * progress, false, ringPaint)
        if (count >= 2) {
            countPaint.textSize = labelPaint.textSize
            canvas.drawText("×$count", x + r + dp(14f), y - r, countPaint)
        }
    }

    /** Above the finger, kept inside the view. */
    private fun drawBubble(canvas: Canvas, x: Float, y: Float, text: String) {
        val h = bubbleText.textSize * 1.7f
        val w = maxOf(h, bubbleText.measureText(text) + h * 0.6f)
        val cx = x.coerceIn(w / 2, width - w / 2)
        val bottomY = (y - dp(FINGER_DP + 6f)).coerceAtLeast(h)
        rect.set(cx - w / 2, bottomY - h, cx + w / 2, bottomY)
        canvas.drawRoundRect(rect, h / 2, h / 2, bubblePaint)
        canvas.drawText(text, cx, rect.centerY() - (bubbleText.ascent() + bubbleText.descent()) / 2, bubbleText)
    }

    private fun drawCaption(canvas: Canvas, t: ArteWordDemo.Track, now: Long, down: Boolean) {
        val cx = width / 2f
        val wordY = captionTop - wordPaint.ascent()
        val noteY = wordY + wordPaint.descent() + notePaint.textSize * 1.3f
        val cancel = t.bubbleAt(now)?.cancel == true
        val romaji = t.romajiAt(now)
        when {
            cancel && !down -> {
                canvas.drawText("取り消し", cx, wordY, wordPaint)
                canvas.drawText("外で離したので何も入りません", cx, noteY, notePaint)
            }
            cancel -> {
                canvas.drawText(kana(romaji), cx, wordY, wordPaint)
                canvas.drawText("× ここで離すと取り消し", cx, noteY, notePaint)
            }
            !down -> {
                canvas.drawText(demo.word, cx, wordY, wordPaint)
                canvas.drawText(letters(romaji), cx, noteY, notePaint)
            }
            else -> {
                canvas.drawText(kana(romaji), cx, wordY, wordPaint)
                canvas.drawText(letters(romaji), cx, noteY, notePaint)
            }
        }
    }

    /** ▶ in the corner while paused. */
    private fun drawPausedMark(canvas: Canvas) {
        val s = dp(10f)
        val x = width - dp(16f) - s
        val y = dp(10f)
        path.reset()
        path.moveTo(x, y)
        path.lineTo(x + s, y + s / 2 * 1.15f)
        path.lineTo(x, y + s * 1.15f)
        path.close()
        bubblePaint.alpha = 180
        canvas.drawPath(path, bubblePaint)
        bubblePaint.alpha = 255
    }

    companion object {
        /** Key height ÷ key width (the keyboard's keys are about 70 × 54 dp). */
        const val KEY_ASPECT = 0.72f
        /** Room around the 12 keys, in key widths: a spill goes 0.4 out, the cancel 0.7. */
        const val MARGIN_SIDE = 0.9f
        const val MARGIN_TOP = 0.75f
        const val MARGIN_BOTTOM = 0.2f
        const val MAX_KEY_DP = 72f
        const val FINGER_DP = 9f
        const val WORD_SP = 22f
        const val NOTE_SP = 13f
    }
}
