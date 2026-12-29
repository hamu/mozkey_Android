package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozkey.inputmethod.keyboard.WordStrokeEngine

/** 止まり連打の待ち時間 (design §24): the stored values, the sliders' steps and the help's seconds. */
class WordDwellSettingsTest {

    @Test
    fun rangesAndDefaultsAreTheEngines() {
        assertEquals(250, Prefs.DEFAULT_WORD_DWELL_SECOND_MS)
        assertEquals(150, Prefs.MIN_WORD_DWELL_SECOND_MS)
        assertEquals(600, Prefs.MAX_WORD_DWELL_SECOND_MS)
        assertEquals(500, Prefs.DEFAULT_WORD_DWELL_THIRD_MS)
        assertEquals(250, Prefs.MIN_WORD_DWELL_THIRD_MS)
        assertEquals(1000, Prefs.MAX_WORD_DWELL_THIRD_MS)
        assertEquals(50, Prefs.WORD_DWELL_STEP_MS)
        // The defaults are slider positions, and so are both ends (whole steps from the start).
        for ((min, max, default) in listOf(
            Triple(Prefs.MIN_WORD_DWELL_SECOND_MS, Prefs.MAX_WORD_DWELL_SECOND_MS, Prefs.DEFAULT_WORD_DWELL_SECOND_MS),
            Triple(Prefs.MIN_WORD_DWELL_THIRD_MS, Prefs.MAX_WORD_DWELL_THIRD_MS, Prefs.DEFAULT_WORD_DWELL_THIRD_MS),
        )) {
            assertEquals(0, (max - min) % Prefs.WORD_DWELL_STEP_MS)
            assertEquals(0, (default - min) % Prefs.WORD_DWELL_STEP_MS)
        }
        // The settings' defaults give the engine's default schedule.
        assertEquals(
            WordStrokeEngine.DwellTiming.DEFAULT,
            WordStrokeEngine.DwellTiming(
                Prefs.DEFAULT_WORD_DWELL_SECOND_MS.toLong(), Prefs.DEFAULT_WORD_DWELL_THIRD_MS.toLong(),
            ),
        )
    }

    /** 長押しで繰り返す（止まり連打）: on by default, as the engine without the setting. */
    @Test
    fun dwellRepeatIsOnByDefault() {
        assertEquals(true, Prefs.DEFAULT_WORD_DWELL_REPEAT)
        assertEquals("word_dwell_repeat", Prefs.KEY_WORD_DWELL_REPEAT)
    }

    @Test
    fun storedValuesAreKeptOnTheStepsWithinTheRange() {
        val min = Prefs.MIN_WORD_DWELL_SECOND_MS
        val max = Prefs.MAX_WORD_DWELL_SECOND_MS
        assertEquals(150, Prefs.dwellStep(150, min, max))
        assertEquals(600, Prefs.dwellStep(600, min, max))
        assertEquals(150, Prefs.dwellStep(0, min, max))
        assertEquals(150, Prefs.dwellStep(-100, min, max))
        assertEquals(600, Prefs.dwellStep(10_000, min, max))
        assertEquals(250, Prefs.dwellStep(260, min, max))
        assertEquals(300, Prefs.dwellStep(275, min, max))
        assertEquals(250, Prefs.dwellStep(274, min, max))
        assertEquals(250, Prefs.dwellStep(1000, Prefs.MIN_WORD_DWELL_THIRD_MS, 250))
        assertEquals(1000, Prefs.dwellStep(999, Prefs.MIN_WORD_DWELL_THIRD_MS, Prefs.MAX_WORD_DWELL_THIRD_MS))
        // Every slider position stays as it is.
        for (ms in min..max step Prefs.WORD_DWELL_STEP_MS) assertEquals(ms, Prefs.dwellStep(ms, min, max))
    }

    @Test
    fun helpSecondsHaveNoTrailingZeros() {
        assertEquals("0.25", dwellSecondsText(250))
        assertEquals("0.75", dwellSecondsText(750))
        assertEquals("0.4", dwellSecondsText(400))
        assertEquals("0.15", dwellSecondsText(150))
        assertEquals("1", dwellSecondsText(1000))
        assertEquals("1.15", dwellSecondsText(1150))
        assertEquals("1.6", dwellSecondsText(1600))
        // The help shows when the 2nd and the 3rd come: the default 0.25 / 0.75 s.
        val d = WordStrokeEngine.DwellTiming.DEFAULT
        assertEquals("0.25", dwellSecondsText(d.until(2)))
        assertEquals("0.75", dwellSecondsText(d.until(3)))
        val slow = WordStrokeEngine.DwellTiming(400L, 800L)
        assertEquals("0.4", dwellSecondsText(slow.until(2)))
        assertEquals("1.2", dwellSecondsText(slow.until(3)))
    }
}
