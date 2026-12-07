package org.mozkey.inputmethod.keyboard

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
 */
class CandidateBarView(context: Context) : LinearLayout(context) {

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
    private val scroll = HorizontalScrollView(context)
    private val strip = LinearLayout(context)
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
        })

        scroll.isHorizontalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        strip.orientation = HORIZONTAL
        strip.gravity = Gravity.CENTER_VERTICAL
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
            scroll.post { scroll.smoothScrollTo((focused.left - dp(24f)).coerceAtLeast(0), 0) }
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
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        gravity = Gravity.CENTER
        maxLines = 1
        minWidth = dp(44f)
        setPadding(dp(14f), 0, dp(14f), 0)
        isClickable = true
        setOnClickListener { view ->
            (view.tag as? Candidate)?.let { onCandidateSelected?.invoke(it) }
        }
    }

    companion object {
        /** Enough for several screens of scrolling without creating hundreds of views. */
        private const val MAX_CANDIDATES = 60
    }
}
