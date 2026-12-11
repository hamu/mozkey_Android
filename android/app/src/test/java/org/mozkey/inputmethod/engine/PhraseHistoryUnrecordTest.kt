package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The commit undo takes back the phrase-history record of the undone commit. */
class PhraseHistoryUnrecordTest {

    private fun history(): PhraseHistory {
        val file = File.createTempFile("phrase_history", ".tsv")
        file.delete()
        file.deleteOnExit()
        return PhraseHistory(file)
    }

    @Test
    fun recordReportsWhetherItRecorded() {
        val history = history()
        assertTrue(history.record("きょうは", "今日は", now = 1))
        assertFalse("too short", history.record("き", "木", now = 2))
        assertFalse("unconverted", history.record("きょう", "きょう", now = 3))
        assertEquals(1, history.size())
    }

    @Test
    fun unrecordForgetsAPhraseUsedOnce() {
        val history = history()
        history.record("きょうは", "今日は", now = 1)
        history.unrecord("きょうは", "今日は")
        assertEquals(0, history.size())
        assertTrue(history.suggest("きょ").isEmpty())
    }

    @Test
    fun unrecordLowersTheCountOfAPhraseUsedBefore() {
        val history = history()
        history.record("きょうは", "今日は", now = 1)
        history.record("きょうは", "今日は", now = 2)
        history.unrecord("きょうは", "今日は")
        assertEquals(1, history.suggest("きょ").single().count)
    }

    @Test
    fun unrecordOfAnUnknownPhraseDoesNothing() {
        val history = history()
        history.record("きょうは", "今日は", now = 1)
        history.unrecord("きょうは", "京は")
        assertEquals(1, history.size())
    }
}
