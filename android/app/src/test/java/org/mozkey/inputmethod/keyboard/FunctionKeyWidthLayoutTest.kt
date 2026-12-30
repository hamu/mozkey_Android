package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 機能キーの幅: the function key columns of the アルテ frames (アルテ, アルテ改, アルテ改2,
 * the 10-key) follow the scale; every other layout, and the standard scale, stay as before.
 * Widths as KeyboardView places the keys: all rows share the widest row's unit, 3 dp gaps.
 */
class FunctionKeyWidthLayoutTest {

    private val arteModes = listOf(
        KeyboardMode.KANA_ARTE, KeyboardMode.KANA_ARTE_KAI, KeyboardMode.KANA_ARTE_ZIGZAG, KeyboardMode.KANA_ARTE_ZIGZAG5,
        KeyboardMode.KANA_ARTE_NUMBER,
    )
    private val zigzagModes = setOf(KeyboardMode.KANA_ARTE_ZIGZAG, KeyboardMode.KANA_ARTE_ZIGZAG5)
    private val otherModes = KeyboardMode.entries - arteModes.toSet()
    private val scales = listOf(0.7f, 0.75f, 0.85f, 0.95f, 1.05f, 1.1f)

    private fun standardWeight(mode: KeyboardMode) =
        if (mode in zigzagModes) ArteLayout.ZIGZAG_FUNCTION_WEIGHT else 1f

    /** What a key is drawn and acts by, but its width (keys and flicks are built anew per call). */
    private fun look(key: Key): List<Any?> = listOf(
        key.label, key.action, key.functional, key.repeatable, key.arte, key.turnRoot != null,
        key.flicks.map { f -> f?.let { listOf(it.label, it.action, it.hint) } },
    )

    private fun sig(key: Key): List<Any?> = look(key) + key.weight

    private fun sig(layout: KeyboardLayout): List<Any?> = listOf(
        layout.rowHeightDp,
        layout.trim?.let { listOf(it.action, it.needsTurnFlick) },
        layout.rows.map { row -> row.map { sig(it) } },
    )

    private fun rowWeight(row: List<Key>) = row.sumOf { it.weight.toDouble() }.toFloat()

    /** Left / right edge of each key of [row] on a [width] dp row, as KeyboardView places them (no gaps). */
    private fun edges(layout: KeyboardLayout, row: List<Key>, width: Float): List<Pair<Float, Float>> {
        val unit = width / layout.rows.maxOf { rowWeight(it) }
        var left = (width - rowWeight(row) * unit) / 2f
        return row.map { key ->
            val e = left to left + key.weight * unit
            left += key.weight * unit
            e
        }
    }

    private fun mainKeyWidth(mode: KeyboardMode, scale: Float, width: Float): Float {
        val l = KeyboardLayouts.forMode(mode, functionKeyScale = scale)
        val row = l.rows[1]
        val i = row.indexOfFirst { !it.functional }
        return edges(l, row, width)[i].let { it.second - it.first }
    }

    private fun functionKeyWidth(mode: KeyboardMode, scale: Float, width: Float): Float {
        val l = KeyboardLayouts.forMode(mode, functionKeyScale = scale)
        return edges(l, l.rows[1], width)[0].let { it.second - it.first }
    }

    @Test
    fun theStandardScaleKeepsEveryLayout() {
        for (mode in KeyboardMode.entries) for (switchKey in listOf(true, false)) {
            assertEquals(
                "$mode",
                sig(KeyboardLayouts.forMode(mode, switchKey)),
                sig(KeyboardLayouts.forMode(mode, switchKey, 1f)),
            )
        }
        // The weights before the setting: アルテ改2 and アルテ改3 0.8 (rows of 4.6), the others 1 (rows of 5).
        for (mode in arteModes) {
            val l = KeyboardLayouts.forMode(mode)
            assertEquals("$mode", standardWeight(mode), KeyboardLayouts.functionKeyWeight(mode, 1f))
            for (row in l.rows) {
                assertTrue("$mode", row.filter { it.functional }.all { it.weight == standardWeight(mode) })
                assertEquals("$mode", if (mode in zigzagModes) 4.6f else 5f, rowWeight(row), 1e-5f)
            }
        }
        // On a 350 dp row: アルテ 70 dp keys, アルテ改2 57.07 dp keys behind 60.87 dp function keys.
        assertEquals(70f, mainKeyWidth(KeyboardMode.KANA_ARTE, 1f, 350f), 1e-3f)
        assertEquals(70f, functionKeyWidth(KeyboardMode.KANA_ARTE, 1f, 350f), 1e-3f)
        assertEquals(57.065f, mainKeyWidth(KeyboardMode.KANA_ARTE_ZIGZAG, 1f, 350f), 1e-3f)
        assertEquals(60.870f, functionKeyWidth(KeyboardMode.KANA_ARTE_ZIGZAG, 1f, 350f), 1e-3f)
        // アルテ改3: the same widths as アルテ改2 (the fifth row weighs the same).
        assertEquals(57.065f, mainKeyWidth(KeyboardMode.KANA_ARTE_ZIGZAG5, 1f, 350f), 1e-3f)
        assertEquals(60.870f, functionKeyWidth(KeyboardMode.KANA_ARTE_ZIGZAG5, 1f, 350f), 1e-3f)
    }

    @Test
    fun theScaleActsOnTheArteFunctionColumnsOnly() {
        for (scale in scales + listOf(0f, 3f)) {
            for (mode in otherModes) for (switchKey in listOf(true, false)) {
                assertEquals(
                    "$mode $scale",
                    sig(KeyboardLayouts.forMode(mode, switchKey)),
                    sig(KeyboardLayouts.forMode(mode, switchKey, scale)),
                )
                assertEquals(1f, KeyboardLayouts.functionKeyWeight(mode, scale))
            }
        }
        for (scale in scales) for (mode in arteModes) for (switchKey in listOf(true, false)) {
            val standard = KeyboardLayouts.forMode(mode, switchKey)
            val scaled = KeyboardLayouts.forMode(mode, switchKey, scale)
            val weight = standardWeight(mode) * scale
            assertEquals("$mode $scale", weight, KeyboardLayouts.functionKeyWeight(mode, scale), 1e-6f)
            assertEquals(standard.rowHeightDp, scaled.rowHeightDp)
            assertEquals(sig(standard)[1], sig(scaled)[1])
            assertEquals(standard.rows.size, scaled.rows.size)
            for ((a, b) in standard.rows.zip(scaled.rows)) {
                assertEquals(a.size, b.size)
                // One column each side, the main keys between them the very same keys.
                assertTrue(b.first().functional && b.last().functional)
                for ((x, y) in a.zip(b)) {
                    if (x.functional) {
                        assertEquals(look(x), look(y))
                        assertEquals("$mode $scale", weight, y.weight, 1e-6f)
                    } else {
                        assertSame(x, y)
                    }
                }
                assertEquals(
                    rowWeight(a) - 2 * standardWeight(mode) + 2 * weight, rowWeight(b), 1e-5f,
                )
            }
        }
    }

    @Test
    fun theScaleIsKeptWithinItsRange() {
        assertEquals(0.7f, ArteLayout.MIN_FUNCTION_SCALE)
        assertEquals(1.1f, ArteLayout.MAX_FUNCTION_SCALE)
        assertEquals(0.7f, ArteLayout.functionScale(0f))
        assertEquals(0.7f, ArteLayout.functionScale(-1f))
        assertEquals(1.1f, ArteLayout.functionScale(2f))
        assertEquals(1.1f, ArteLayout.functionScale(Float.POSITIVE_INFINITY))
        assertEquals(1f, ArteLayout.functionScale(Float.NaN))
        assertEquals(0.9f, ArteLayout.functionScale(0.9f))
        for (mode in arteModes) {
            assertEquals(sig(KeyboardLayouts.forMode(mode, functionKeyScale = 0.7f)), sig(KeyboardLayouts.forMode(mode, functionKeyScale = 0.1f)))
            assertEquals(sig(KeyboardLayouts.forMode(mode, functionKeyScale = 1.1f)), sig(KeyboardLayouts.forMode(mode, functionKeyScale = 9f)))
            assertEquals(sig(KeyboardLayouts.forMode(mode)), sig(KeyboardLayouts.forMode(mode, functionKeyScale = Float.NaN)))
        }
    }

    /**
     * The keys still fill the row from edge to edge, the columns alike on both sides, and
     * at the ends of the range neither the main keys nor the function keys get too small:
     * on 350 dp and side-docked on 210 dp, the widest function keys take under 4 % of the
     * main keys' width, and the narrowest function keys stay 28.5 dp (アルテ改2 docked).
     */
    @Test
    fun widthsAtTheEndsOfTheRange() {
        for (width in listOf(350f, 210f)) for (mode in arteModes) for (scale in scales + 1f) {
            val l = KeyboardLayouts.forMode(mode, functionKeyScale = scale)
            for (row in l.rows) {
                val e = edges(l, row, width)
                assertEquals(0f, e.first().first, 1e-3f)
                assertEquals(width, e.last().second, 1e-3f)
                assertEquals(e.first().second - e.first().first, e.last().second - e.last().first, 1e-3f)
            }
            // Narrower function keys give wider main keys, and the other way round.
            val main = mainKeyWidth(mode, scale, width)
            val standard = mainKeyWidth(mode, 1f, width)
            if (scale < 1f) assertTrue("$mode $scale", main > standard)
            if (scale > 1f) assertTrue("$mode $scale", main < standard)
            assertTrue("$mode $scale $width", main >= standard * 0.96f)
            assertTrue("$mode $scale $width", functionKeyWidth(mode, scale, width) >= 28.5f)
        }
        // アルテ改2 on 350 dp: 63.71 dp keys behind 47.57 dp function keys at 70 %,
        // 55.15 / 64.71 dp at 110 %; side-docked (210 dp) 38.23 / 28.54 and 33.09 / 38.82.
        val z = KeyboardMode.KANA_ARTE_ZIGZAG
        assertEquals(0.75f * 350f / 4.12f, mainKeyWidth(z, 0.7f, 350f), 1e-3f)
        assertEquals(63.714f, mainKeyWidth(z, 0.7f, 350f), 1e-3f)
        assertEquals(47.573f, functionKeyWidth(z, 0.7f, 350f), 1e-3f)
        assertEquals(55.147f, mainKeyWidth(z, 1.1f, 350f), 1e-3f)
        assertEquals(64.706f, functionKeyWidth(z, 1.1f, 350f), 1e-3f)
        assertEquals(38.228f, mainKeyWidth(z, 0.7f, 210f), 1e-3f)
        assertEquals(28.544f, functionKeyWidth(z, 0.7f, 210f), 1e-3f)
        assertEquals(33.088f, mainKeyWidth(z, 1.1f, 210f), 1e-3f)
        assertEquals(38.824f, functionKeyWidth(z, 1.1f, 210f), 1e-3f)
        // アルテ on 350 dp: 79.55 / 55.68 dp at 70 %, 67.31 / 74.04 dp at 110 %.
        val a = KeyboardMode.KANA_ARTE
        assertEquals(79.545f, mainKeyWidth(a, 0.7f, 350f), 1e-3f)
        assertEquals(55.682f, functionKeyWidth(a, 0.7f, 350f), 1e-3f)
        assertEquals(67.308f, mainKeyWidth(a, 1.1f, 350f), 1e-3f)
        assertEquals(74.038f, functionKeyWidth(a, 1.1f, 350f), 1e-3f)
    }

    /** The stroke cells (guide, stroke debug figures) are the placed keys: they move with the columns. */
    @Test
    fun theStrokeCellsFollowTheColumns() {
        val z = KeyboardMode.KANA_ARTE_ZIGZAG
        for (scale in scales) {
            val l = KeyboardLayouts.forMode(z, functionKeyScale = scale)
            val e = edges(l, l.rows[0], 350f)
            val cell = ArteLayout.cell(l.rows[0][1], TrimTracker.Area(e[1].first + 1.5f, 1.5f, e[1].second - 1.5f, 52.5f))
            assertTrue(cell != null)
            assertEquals(350f * 0.8f * scale / (3f + 1.6f * scale) + 1.5f, cell!!.area.left, 1e-3f)
        }
    }
}
