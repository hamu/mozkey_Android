package org.mozkey.inputmethod.keyboard

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * Content of a multi-row candidate bar: lays its children out with
 * [CandidatePacking] in [rows] rows of [rowHeight] px, page after page to the
 * right. Its width is a whole number of pages, so it sits in a horizontal
 * scroll view that scrolls freely across the pages (no snapping).
 *
 * [pageWidth] is the scroll view's viewport width, set by the scroll view
 * before it measures this layout.
 */
class CandidateFlowLayout(context: Context, private val rows: Int, private val rowHeight: Int) :
    ViewGroup(context) {

    var pageWidth = 0
        set(value) {
            if (field != value) {
                field = value
                // Set from the scroll view's onMeasure right before measuring this
                // layout: make sure that measure is not skipped, without asking the
                // whole tree for another layout pass.
                forceLayout()
            }
        }

    private var slots: List<CandidatePacking.Slot> = emptyList()

    /** Start x of the page [child] is on, or 0 when it is not placed. */
    fun pageStartOf(child: View): Int {
        var index = 0
        for (i in 0 until childCount) {
            val view = getChildAt(i)
            if (view.visibility == View.GONE) continue
            if (view === child) return slots.getOrNull(index)?.let { it.page * pageWidth } ?: 0
            index++
        }
        return 0
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val rowSpec = MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY)
        val visible = ArrayList<View>(childCount)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(unspecified, rowSpec)
            visible.add(child)
        }
        val widths = IntArray(visible.size) { visible[it].measuredWidth }
        val result = CandidatePacking.pack(widths, pageWidth, rows)
        slots = result.slots
        // A chip clipped to the page width is measured again at that width (it ellipsizes).
        visible.forEachIndexed { i, child ->
            val width = slots[i].width
            if (width != child.measuredWidth) {
                child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), rowSpec)
            }
        }
        val contentWidth = if (pageWidth > 0) {
            result.pages * pageWidth
        } else {
            slots.lastOrNull()?.let { it.x + it.width } ?: 0
        }
        setMeasuredDimension(
            resolveSize(contentWidth, widthMeasureSpec),
            resolveSize(rows * rowHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var index = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val slot = slots.getOrNull(index++) ?: break
            val left = slot.page * pageWidth + slot.x
            val top = slot.row * rowHeight
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
    }
}
