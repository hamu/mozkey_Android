package org.mozkey.inputmethod.keyboard

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.text.TextUtils
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Horizontal candidate strip with a small conversion-status dot on the left
 * (the Android counterpart of Mozkey's conversion status indicator).
 *
 * A trim flick may start here (design notes §12.2.4): a mostly downward drag is
 * taken away from the candidates before the strip starts scrolling and handed to
 * the [trimTarget] (the keyboard), which recognizes and draws the rest.
 *
 * With [rows] of 2 or 3 the candidates wrap over that many rows and continue on
 * the next page to the right, still scrolled sideways (freely, no snapping); a
 * fade at the right edge shows there is more. One row keeps the original strip.
 * The bar's height comes from [CandidatePacking.barHeightDp] and does not
 * shrink when there are few candidates, so empty rows still start trim flicks.
 *
 * [rowHeightDp] is the height of each row of a multi-row bar (unused with one
 * row); [fontSizeSp] is the candidates' text size for any number of rows.
 */
class CandidateBarView(
    context: Context,
    private val rows: Int = 1,
    private val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    rowHeightDp: Float = CandidatePacking.MULTI_ROW_HEIGHT_DP,
) : LinearLayout(context) {

    class Candidate(val id: Int, val value: String, val description: String?)

    enum class Status { NONE, ZENZ_PENDING, ZENZ_APPLIED }

    /** Receives trim flicks that start on the candidate bar (the keyboard implements it). */
    interface TrimTarget {
        /** False = the candidate bar behaves exactly as without trim flicks. */
        val trimAvailable: Boolean

        /**
         * A trim flick starts: pointer [pointerId] went down at ([x], [y]) in [source]'s
         * coordinates. Returns false when no trim flick can start now.
         */
        fun startExternalTrim(source: View, pointerId: Int, x: Float, y: Float): Boolean

        /** The rest of the touch, in [startExternalTrim]'s source coordinates. */
        fun onExternalTrimEvent(event: MotionEvent)
    }

    var onCandidateSelected: ((Candidate) -> Unit)? = null

    /** Set by the service when the views are created. */
    var trimTarget: TrimTarget? = null

    private var theme = Theme.from(context)
    private val statusDot = View(context)
    private val multiRow = rows > 1
    private val rowHeight = dp(rowHeightDp)
    private val scroll: HorizontalScrollView = if (multiRow) PagedScrollView(context) else HorizontalScrollView(context)

    /** Holds the chips: the original one-row strip, or the multi-row pages. */
    private val strip: ViewGroup =
        if (multiRow) CandidateFlowLayout(context, rows, rowHeight) else LinearLayout(context)
    private val chips = ArrayList<TextView>()
    private var candidates: List<Candidate> = emptyList()
    private var status = Status.NONE

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downPointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f

    /** True while this bar's touch belongs to a trim flick. */
    private var trimming = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL

        val dotSize = dp(8f)
        addView(statusDot, LayoutParams(dotSize, dotSize).apply {
            marginStart = dp(8f)
            marginEnd = dp(4f)
            if (multiRow) {
                // Level with the first row (the top candidate), not the middle of the bar.
                gravity = Gravity.TOP
                topMargin = (rowHeight - dotSize) / 2
            }
        })

        scroll.isHorizontalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        if (multiRow) {
            // Fades the right edge while more candidates follow (see PagedScrollView).
            scroll.isHorizontalFadingEdgeEnabled = true
            scroll.setFadingEdgeLength(dp(FADE_LENGTH_DP))
        } else {
            (strip as LinearLayout).orientation = HORIZONTAL
            strip.gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(strip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(scroll, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        applyTheme()
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    fun refreshTheme() {
        theme = Theme.from(context)
        applyTheme()
        setCandidates(candidates, -1)
    }

    private fun applyTheme() {
        setBackgroundColor(theme.background)
        updateStatusDot()
    }

    fun setStatus(newStatus: Status) {
        if (status != newStatus) {
            status = newStatus
            updateStatusDot()
        }
    }

    private fun updateStatusDot() {
        val color = when (status) {
            Status.NONE -> 0
            Status.ZENZ_PENDING -> Theme.ZENZ_PENDING
            Status.ZENZ_APPLIED -> Theme.ZENZ_APPLIED
        }
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        statusDot.contentDescription = when (status) {
            Status.NONE -> null
            Status.ZENZ_PENDING -> "Zenz 処理中"
            Status.ZENZ_APPLIED -> "Zenz 適用済み"
        }
    }

    /** Replaces the list. [focusedIndex] is highlighted when it is a valid index. */
    fun setCandidates(list: List<Candidate>, focusedIndex: Int) {
        val limited = if (list.size > MAX_CANDIDATES) list.subList(0, MAX_CANDIDATES) else list
        candidates = limited

        while (chips.size < limited.size) {
            val chip = createChip()
            chips.add(chip)
            strip.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        for (i in chips.indices) {
            val chip = chips[i]
            if (i < limited.size) {
                val candidate = limited[i]
                chip.text = candidate.value
                chip.contentDescription =
                    if (candidate.description.isNullOrEmpty()) candidate.value
                    else "${candidate.value} ${candidate.description}"
                chip.tag = candidate
                chip.setTextColor(theme.text)
                chip.setBackgroundColor(if (i == focusedIndex) theme.candidateFocus else 0)
                chip.visibility = View.VISIBLE
            } else {
                chip.tag = null
                chip.visibility = View.GONE
            }
        }
        if (focusedIndex in limited.indices) {
            val focused = chips[focusedIndex]
            val flow = strip as? CandidateFlowLayout
            scroll.post {
                // Multi-row: show the whole page the focused candidate is on.
                val x = flow?.pageStartOf(focused) ?: (focused.left - dp(24f)).coerceAtLeast(0)
                scroll.smoothScrollTo(x, 0)
            }
        } else {
            scroll.scrollTo(0, 0)
        }
    }

    // ---------------------------------------------------------------- trim flick

    private fun rememberDown(event: MotionEvent) {
        trimming = false
        downPointerId = event.getPointerId(0)
        downX = event.x
        downY = event.y
    }

    /**
     * Takes the touch for a trim flick when it moved at least the touch slop down
     * and within 45° of straight down. The strip only starts scrolling after the
     * same slop sideways, so a downward drag is always seen here first.
     */
    private fun tryStartTrim(event: MotionEvent): Boolean {
        val target = trimTarget ?: return false
        if (!target.trimAvailable) return false
        val index = event.findPointerIndex(downPointerId)
        if (index < 0) return false
        val dx = event.getX(index) - downX
        val dy = event.getY(index) - downY
        if (dy < touchSlop || dy < abs(dx)) return false
        if (!target.startExternalTrim(this, downPointerId, downX, downY)) return false
        trimming = true
        // Count the movement that started it.
        target.onExternalTrimEvent(event)
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> rememberDown(event)
            MotionEvent.ACTION_MOVE -> if (!trimming && tryStartTrim(event)) return true
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (trimming) {
            trimTarget?.onExternalTrimEvent(event)
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) trimming = false
            return true
        }
        when (event.actionMasked) {
            // A touch nothing else takes (the status dot): keep it so a trim flick
            // can start from there. A touch-down alone does nothing.
            MotionEvent.ACTION_DOWN -> {
                rememberDown(event)
                if (trimTarget?.trimAvailable == true) return true
            }
            MotionEvent.ACTION_MOVE -> if (tryStartTrim(event)) return true
        }
        return super.onTouchEvent(event)
    }

    private fun createChip(): TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
        gravity = Gravity.CENTER
        maxLines = 1
        // A multi-row chip wider than the bar is clipped to it; end it with "…".
        if (multiRow) ellipsize = TextUtils.TruncateAt.END
        minWidth = dp(44f)
        setPadding(dp(14f), 0, dp(14f), 0)
        isClickable = true
        setOnClickListener { view ->
            (view.tag as? Candidate)?.let { onCandidateSelected?.invoke(it) }
        }
    }

    /**
     * Scroll view of a multi-row bar. Hands its viewport width to the
     * [CandidateFlowLayout] as the page width before measuring it, and fades
     * only the right edge (the left one would hide the top candidate's start).
     */
    private class PagedScrollView(context: Context) : HorizontalScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            (getChildAt(0) as? CandidateFlowLayout)?.pageWidth =
                (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun getLeftFadingEdgeStrength(): Float = 0f
    }

    companion object {
        /** Enough for several screens of scrolling without creating hundreds of views. */
        private const val MAX_CANDIDATES = 60

        private const val FADE_LENGTH_DP = 32f

        /** Text size of the candidates before it became a setting. */
        const val DEFAULT_FONT_SIZE_SP = 18f
    }
}
