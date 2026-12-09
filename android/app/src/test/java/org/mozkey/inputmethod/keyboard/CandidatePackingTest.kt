package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class CandidatePackingTest {

    private fun slot(page: Int, row: Int, x: Int, width: Int) = CandidatePacking.Slot(page, row, x, width)

    @Test
    fun fillsRowsLeftToRightThenWraps() {
        val result = CandidatePacking.pack(intArrayOf(40, 40, 30, 50), pageWidth = 100, rows = 2)
        assertEquals(
            listOf(slot(0, 0, 0, 40), slot(0, 0, 40, 40), slot(0, 1, 0, 30), slot(0, 1, 30, 50)),
            result.slots,
        )
        assertEquals(1, result.pages)
    }

    @Test
    fun anExactFitStaysOnTheRow() {
        val result = CandidatePacking.pack(intArrayOf(60, 40, 10), pageWidth = 100, rows = 2)
        assertEquals(listOf(slot(0, 0, 0, 60), slot(0, 0, 60, 40), slot(0, 1, 0, 10)), result.slots)
    }

    @Test
    fun continuesOnTheNextPageWhenAllRowsAreFull() {
        val result = CandidatePacking.pack(intArrayOf(80, 80, 80, 80, 80), pageWidth = 100, rows = 2)
        assertEquals(
            listOf(slot(0, 0, 0, 80), slot(0, 1, 0, 80), slot(1, 0, 0, 80), slot(1, 1, 0, 80), slot(2, 0, 0, 80)),
            result.slots,
        )
        assertEquals(3, result.pages)
    }

    @Test
    fun threeRowsUseThreeRowsPerPage() {
        val result = CandidatePacking.pack(IntArray(4) { 60 }, pageWidth = 100, rows = 3)
        assertEquals(listOf(0, 1, 2, 0), result.slots.map { it.row })
        assertEquals(listOf(0, 0, 0, 1), result.slots.map { it.page })
        assertEquals(2, result.pages)
    }

    @Test
    fun aChipWiderThanThePageIsClippedAndTakesItsOwnRow() {
        val result = CandidatePacking.pack(intArrayOf(30, 250, 30), pageWidth = 100, rows = 3)
        assertEquals(listOf(slot(0, 0, 0, 30), slot(0, 1, 0, 100), slot(0, 2, 0, 30)), result.slots)
    }

    @Test
    fun aWideFirstChipDoesNotLeaveAnEmptyRow() {
        val result = CandidatePacking.pack(intArrayOf(250), pageWidth = 100, rows = 2)
        assertEquals(listOf(slot(0, 0, 0, 100)), result.slots)
        assertEquals(1, result.pages)
    }

    @Test
    fun noChipsIsOnePage() {
        val result = CandidatePacking.pack(IntArray(0), pageWidth = 100, rows = 2)
        assertEquals(emptyList<CandidatePacking.Slot>(), result.slots)
        assertEquals(1, result.pages)
    }

    @Test
    fun anUnmeasuredPageKeepsEverythingOnOneRow() {
        val result = CandidatePacking.pack(intArrayOf(80, 80), pageWidth = 0, rows = 2)
        assertEquals(listOf(slot(0, 0, 0, 80), slot(0, 0, 80, 80)), result.slots)
        assertEquals(1, result.pages)
    }

    @Test
    fun barHeights() {
        assertEquals(44f, CandidatePacking.barHeightDp(1), 0f)
        assertEquals(80f, CandidatePacking.barHeightDp(2), 0f)
        assertEquals(120f, CandidatePacking.barHeightDp(3), 0f)
    }

    @Test
    fun barHeightsFollowTheRowHeightOnlyWithSeveralRows() {
        assertEquals(44f, CandidatePacking.barHeightDp(1, 56f), 0f)
        assertEquals(64f, CandidatePacking.barHeightDp(2, 32f), 0f)
        assertEquals(168f, CandidatePacking.barHeightDp(3, 56f), 0f)
    }
}
