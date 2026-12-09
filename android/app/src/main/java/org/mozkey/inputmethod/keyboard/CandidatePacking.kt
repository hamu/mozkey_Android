package org.mozkey.inputmethod.keyboard

/**
 * Placement of candidate chips on a multi-row candidate bar: left to right,
 * wrapping to the next row when a row is full, and on to the next page (to the
 * right, one viewport width further) when all [rows] rows are full.
 *
 * Kept free of Android types so it can be tested on the host.
 */
object CandidatePacking {

    /** Where one chip goes. [x] is relative to the start of its [page]; [width] may be clipped. */
    data class Slot(val page: Int, val row: Int, val x: Int, val width: Int)

    class Result(val slots: List<Slot>, val pages: Int)

    /**
     * Places chips of [widths] on pages [pageWidth] wide with [rows] rows each.
     * A chip wider than a page is clipped to the page width and takes a row of
     * its own. Rows are left-aligned; the space at the end of a row stays empty.
     * A [pageWidth] of 0 or less (not measured yet) puts everything on one row.
     */
    fun pack(widths: IntArray, pageWidth: Int, rows: Int): Result {
        val rowCount = rows.coerceAtLeast(1)
        val slots = ArrayList<Slot>(widths.size)
        var page = 0
        var row = 0
        var x = 0
        for (raw in widths) {
            val width = if (pageWidth > 0) raw.coerceIn(0, pageWidth) else raw.coerceAtLeast(0)
            if (pageWidth > 0 && x > 0 && x + width > pageWidth) {
                x = 0
                row++
                if (row >= rowCount) {
                    row = 0
                    page++
                }
            }
            slots.add(Slot(page, row, x, width))
            x += width
        }
        return Result(slots, page + 1)
    }

    /**
     * Height of the whole candidate bar in dp for [rows] rows of [rowHeightDp] each.
     * One row keeps the original 44 dp and ignores [rowHeightDp].
     */
    fun barHeightDp(rows: Int, rowHeightDp: Float = MULTI_ROW_HEIGHT_DP): Float =
        if (rows <= 1) SINGLE_ROW_HEIGHT_DP else rows * rowHeightDp

    /** The one-row bar, unchanged from before multi-row support. */
    const val SINGLE_ROW_HEIGHT_DP = 44f

    /** Default height of each row when the bar has two or more rows (the setting can change it). */
    const val MULTI_ROW_HEIGHT_DP = 40f
}
