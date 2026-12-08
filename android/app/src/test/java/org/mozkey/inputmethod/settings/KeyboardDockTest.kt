package org.mozkey.inputmethod.settings

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardDockTest {

    @Test
    fun centerIsFullWidthWhateverTheWidthSetting() {
        assertArrayEquals(floatArrayOf(0f, 100f, 0f), KeyboardDock.CENTER.weights(75), 0f)
        assertArrayEquals(floatArrayOf(0f, 100f, 0f), KeyboardDock.CENTER.weights(60), 0f)
    }

    @Test
    fun leftAndRightLeaveTheRestOnTheOtherSide() {
        assertArrayEquals(floatArrayOf(0f, 75f, 25f), KeyboardDock.LEFT.weights(75), 0f)
        assertArrayEquals(floatArrayOf(25f, 75f, 0f), KeyboardDock.RIGHT.weights(75), 0f)
        assertArrayEquals(floatArrayOf(0f, 60f, 40f), KeyboardDock.LEFT.weights(60), 0f)
        assertArrayEquals(floatArrayOf(10f, 90f, 0f), KeyboardDock.RIGHT.weights(90), 0f)
    }

    @Test
    fun widthIsClampedToTheAllowedRange() {
        assertArrayEquals(floatArrayOf(0f, 60f, 40f), KeyboardDock.LEFT.weights(10), 0f)
        assertArrayEquals(floatArrayOf(10f, 90f, 0f), KeyboardDock.RIGHT.weights(100), 0f)
    }

    @Test
    fun weightsAlwaysAddUpToTheRowWeightSum() {
        for (dock in KeyboardDock.entries) {
            for (width in 0..120) assertEquals(100f, dock.weights(width).sum(), 0f)
        }
    }

    @Test
    fun storedValuesRoundTripAndUnknownReadsAsCenter() {
        for (dock in KeyboardDock.entries) assertEquals(dock, KeyboardDock.fromStored(dock.stored))
        assertEquals(KeyboardDock.CENTER, KeyboardDock.fromStored(null))
        assertEquals(KeyboardDock.CENTER, KeyboardDock.fromStored("top"))
    }
}
