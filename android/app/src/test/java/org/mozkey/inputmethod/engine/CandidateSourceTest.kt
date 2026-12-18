package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozkey.inputmethod.engine.CandidateSource.Source

class CandidateSourceTest {

    private fun pick(live: Boolean = false, pending: Boolean = false, all: Boolean, window: Boolean) =
        CandidateSource.pick(live, pending, all, window)

    @Test
    fun withoutLiveConversionAllCandidateWordsComeFirst() {
        // Suggestion, prediction and explicit conversion: the whole list, as before.
        assertEquals(Source.ALL_CANDIDATE_WORDS, pick(all = true, window = true))
        assertEquals(Source.ALL_CANDIDATE_WORDS, pick(all = true, window = false))
        assertEquals(Source.CANDIDATE_WINDOW, pick(all = false, window = true))
        assertEquals(Source.NONE, pick(all = false, window = false))
    }

    @Test
    fun liveConversionShowsOnlyTheCandidateWindow() {
        // Reported 2026-12-18: テンキー 1945 → the bar showed the hidden conversion
        // list (… 19時45分) and a tap on a candidate outside the suggestion page
        // did nothing. Mozc resolves the tap against candidate_window only.
        assertEquals(Source.CANDIDATE_WINDOW, pick(live = true, all = true, window = true))
        assertEquals(Source.CANDIDATE_WINDOW, pick(pending = true, all = true, window = true))
        assertEquals(Source.CANDIDATE_WINDOW, pick(live = true, pending = true, all = true, window = true))
        assertEquals(Source.CANDIDATE_WINDOW, pick(live = true, all = false, window = true))
    }

    @Test
    fun liveConversionWithoutSuggestionsShowsNothing() {
        // Every id would be ignored by Mozc: no candidates rather than dead ones.
        assertEquals(Source.NONE, pick(live = true, all = true, window = false))
        assertEquals(Source.NONE, pick(pending = true, all = true, window = false))
        assertEquals(Source.NONE, pick(live = true, all = false, window = false))
    }
}
