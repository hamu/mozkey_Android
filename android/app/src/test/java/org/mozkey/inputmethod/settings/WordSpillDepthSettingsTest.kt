package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozkey.inputmethod.keyboard.WordStrokeEngine

/** はみ出しの深さ (W2, design §17.3 B): the stored percent, the slider's steps and the engine's depth. */
class WordSpillDepthSettingsTest {

    @Test
    fun rangeAndDefaultAreTheEngines() {
        assertEquals(30, Prefs.DEFAULT_WORD_SPILL_DEPTH_PERCENT)
        assertEquals(10, Prefs.MIN_WORD_SPILL_DEPTH_PERCENT)
        assertEquals(45, Prefs.MAX_WORD_SPILL_DEPTH_PERCENT)
        assertEquals(5, Prefs.WORD_SPILL_DEPTH_STEP_PERCENT)
        // The default and both ends are slider positions.
        val step = Prefs.WORD_SPILL_DEPTH_STEP_PERCENT
        assertEquals(0, (Prefs.MAX_WORD_SPILL_DEPTH_PERCENT - Prefs.MIN_WORD_SPILL_DEPTH_PERCENT) % step)
        assertEquals(0, (Prefs.DEFAULT_WORD_SPILL_DEPTH_PERCENT - Prefs.MIN_WORD_SPILL_DEPTH_PERCENT) % step)
        // The setting's default and ends are the engine's (the default is the old fixed 0.3).
        assertEquals(WordStrokeEngine.SPILL_DISTANCE_FACTOR, Prefs.spillDepthOf(Prefs.DEFAULT_WORD_SPILL_DEPTH_PERCENT))
        assertEquals(WordStrokeEngine.MIN_SPILL_DISTANCE_FACTOR, Prefs.spillDepthOf(Prefs.MIN_WORD_SPILL_DEPTH_PERCENT))
        assertEquals(WordStrokeEngine.MAX_SPILL_DISTANCE_FACTOR, Prefs.spillDepthOf(Prefs.MAX_WORD_SPILL_DEPTH_PERCENT))
        // Never as deep as the cancel.
        assertTrue(Prefs.spillDepthOf(Prefs.MAX_WORD_SPILL_DEPTH_PERCENT) < WordStrokeEngine.CANCEL_DISTANCE_FACTOR)
    }

    @Test
    fun storedValuesAreKeptOnTheStepsWithinTheRange() {
        assertEquals(10, Prefs.spillDepthStep(10))
        assertEquals(45, Prefs.spillDepthStep(45))
        assertEquals(10, Prefs.spillDepthStep(0))
        assertEquals(10, Prefs.spillDepthStep(-20))
        assertEquals(45, Prefs.spillDepthStep(50))
        assertEquals(45, Prefs.spillDepthStep(1000))
        assertEquals(30, Prefs.spillDepthStep(31))
        assertEquals(30, Prefs.spillDepthStep(32))
        assertEquals(35, Prefs.spillDepthStep(33))
        assertEquals(0.45f, Prefs.spillDepthOf(80))
        assertEquals(0.1f, Prefs.spillDepthOf(3))
        for (p in Prefs.MIN_WORD_SPILL_DEPTH_PERCENT..Prefs.MAX_WORD_SPILL_DEPTH_PERCENT step Prefs.WORD_SPILL_DEPTH_STEP_PERCENT) {
            assertEquals(p, Prefs.spillDepthStep(p))
        }
    }
}
