package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** なぞり入力のデバッグ記録 (design stroke-debug): the line format and the log file. */
class StrokeLogTest {

    private fun record(startedAt: Long = 1_766_300_000_000L, romaji: String = "kyouto") = StrokeRecord(
        startedAt = startedAt,
        mode = StrokeMode.WORD,
        outcome = StrokeOutcome.STROKE,
        origin = 1,
        durationMs = 640L,
        romaji = romaji,
        density = 2.75f,
        cells = listOf(CellBox(0f, 0f, 70.5f, 54f, 'a'), CellBox(70.5f, 0f, 141f, 54f, 'k'), CellBox(0f, 54f, 70.5f, 108f, '-')),
        points = listOf(TracePoint(0, 100f, 20f), TracePoint(8, 98.3f, 22.1f), TracePoint(16, 60f, 30f)),
        corners = listOf(
            CornerMark(16, 60f, 30f, 87.5f, 0, CornerOutcome.REGISTERED),
            CornerMark(24, -3f, 30f, 50f, -1, CornerOutcome.NO_CELL),
        ),
        events = listOf(
            EventMark(30, StrokeEventKind.REST, 0, 'a', 2),
            EventMark(40, StrokeEventKind.LOOP_MISS, 1, 'k', 62),
        ),
    )

    @Test
    fun aRecordSurvivesTheRoundTrip() {
        val r = record()
        val line = StrokeRecordCodec.encode(r)
        assertFalse(line.contains('\n'))
        assertEquals(r, StrokeRecordCodec.decode(line))
    }

    @Test
    fun emptyListsAndAnEmptyRomajiRoundTrip() {
        val r = record(romaji = "").copy(outcome = StrokeOutcome.CANCEL, corners = emptyList(), events = emptyList())
        assertEquals(r, StrokeRecordCodec.decode(StrokeRecordCodec.encode(r)))
    }

    @Test
    fun separatorsInTheRomajiAreEscaped() {
        val r = record(romaji = "a\tb;c,d%e。")
        val line = StrokeRecordCodec.encode(r)
        assertEquals(12, line.split('\t').size)
        assertEquals("a\tb;c,d%e。", StrokeRecordCodec.decode(line)!!.romaji)
        assertEquals("ko-", StrokeRecordCodec.escape("ko-"))
    }

    @Test
    fun numbersAreShort() {
        assertEquals("70", StrokeRecordCodec.num(70f))
        assertEquals("70.5", StrokeRecordCodec.num(70.5f))
        assertEquals("-3.3", StrokeRecordCodec.num(-3.26f))
    }

    @Test
    fun brokenOrUnknownLinesDecodeToNull() {
        assertNull(StrokeRecordCodec.decode(""))
        assertNull(StrokeRecordCodec.decode("garbage"))
        assertNull(StrokeRecordCodec.decode(StrokeRecordCodec.encode(record()).replaceFirst("v1", "v9")))
        // A field that is no number, an unknown outcome code.
        val fields = StrokeRecordCodec.encode(record()).split('\t').toMutableList()
        assertNull(StrokeRecordCodec.decode(fields.toMutableList().also { it[5] = "x" }.joinToString("\t")))
        assertNull(StrokeRecordCodec.decode(fields.toMutableList().also { it[3] = "?" }.joinToString("\t")))
    }

    @Test
    fun theCodesAreUnique() {
        assertEquals(CornerOutcome.entries.size, CornerOutcome.entries.map { it.code }.toSet().size)
        assertEquals(StrokeEventKind.entries.size, StrokeEventKind.entries.map { it.code }.toSet().size)
        assertEquals(StrokeOutcome.entries.size, StrokeOutcome.entries.map { it.code }.toSet().size)
        for (o in CornerOutcome.entries) assertEquals(o, CornerOutcome.of(o.code))
        for (k in StrokeEventKind.entries) assertEquals(k, StrokeEventKind.of(k.code))
    }

    @Test
    fun trimmedKeepsTheNewest() {
        assertEquals(listOf("a", "b"), StrokeLogFile.trimmed(listOf("a", "b"), 3))
        assertEquals(listOf("c", "d"), StrokeLogFile.trimmed(listOf("a", "b", "c", "d"), 2))
    }

    private fun tempFile(): File = File(Files.createTempDirectory("stroke-log").toFile(), StrokeLogFile.FILE_NAME)

    @Test
    fun theFileKeepsTheLatestRecordsOldestFirst() {
        val file = tempFile()
        val log = StrokeLogFile(file, maxRecords = 3)
        assertTrue(log.readAll().isEmpty())
        for (i in 1..5) log.append(record(startedAt = i.toLong()))
        assertEquals(listOf(3L, 4L, 5L), log.readAll().map { it.startedAt })
        assertEquals(3, file.readLines().count { it.isNotBlank() })
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
    }

    @Test
    fun theDefaultLimitIs200() {
        val log = StrokeLogFile(tempFile())
        for (i in 1..205) log.append(record(startedAt = i.toLong()))
        val all = log.readAll()
        assertEquals(200, all.size)
        assertEquals(6L, all.first().startedAt)
        assertEquals(205L, all.last().startedAt)
    }

    @Test
    fun brokenLinesAreSkippedAndClearDeletes() {
        val file = tempFile()
        val log = StrokeLogFile(file)
        log.append(record(startedAt = 1))
        file.appendText("broken line\n")
        log.append(record(startedAt = 2))
        assertEquals(listOf(1L, 2L), log.readAll().map { it.startedAt })
        log.clear()
        assertFalse(file.exists())
        assertTrue(log.readAll().isEmpty())
    }

    @Test
    fun theKanaFollowsTheRomaji() {
        assertEquals("きょうと", record().kana)
        assertEquals("", record(romaji = "").kana)
    }
}
