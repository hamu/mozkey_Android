package org.mozkey.inputmethod.keyboard

import java.io.File
import java.util.Locale

/**
 * なぞり入力のデバッグ記録 (design stroke-debug): one stroke as recorded. Plain Kotlin
 * (unit tested). Coordinates are the keyboard view's pixels as the engine saw them,
 * [density] pixels per dp; times are milliseconds from the touch-down.
 */
data class StrokeRecord(
    /** Wall clock of the touch-down (System.currentTimeMillis). */
    val startedAt: Long,
    val mode: StrokeMode,
    val outcome: StrokeOutcome,
    /** The cell the touch started on (index into [cells]). */
    val origin: Int,
    val durationMs: Long,
    /** What the release sent as romaji ("" for a cancel, a symbol or the 10-key switch). */
    val romaji: String,
    val density: Float,
    val cells: List<CellBox>,
    val points: List<TracePoint>,
    val corners: List<CornerMark>,
    val events: List<EventMark>,
) {
    /** The kana the romaji becomes (as the word guide shows it), or "" for none. */
    val kana: String get() = if (romaji.isEmpty()) "" else RomajiComposer.compose(romaji)
}

/** The engine that tracked the touch. */
enum class StrokeMode(val code: Char, val label: String) {
    WORD('W', "単語"),
    SYLLABLE('S', "音節");

    companion object {
        fun of(code: Char): StrokeMode? = entries.firstOrNull { it.code == code }
    }
}

/** How the touch ended (codes stored in the log; do not renumber). */
enum class StrokeOutcome(val code: Char, val label: String) {
    /** Letters were sent after the finger left its key. */
    STROKE('S', "入力"),

    /** The finger moved (past the flick distance) but stayed on its key: a tap / flick letter. */
    KEY('K', "キー内（タップ/フリック扱い）"),

    /** Released outside the 12 keys: nothing was sent. */
    CANCEL('C', "取り消し（外で離した）"),

    /** A symbol flick of a vowel key or the 10-key switch: no letters. */
    SYMBOL('P', "記号・切替"),

    /** Another finger touched down and committed this touch. */
    INTERRUPTED('I', "別の指で確定");

    companion object {
        fun of(code: Char): StrokeOutcome? = entries.firstOrNull { it.code == code }
    }
}

/** A cell of the 12 keys at the time of the stroke, [letter] its own letter ('k', 'y', 'a' …). */
data class CellBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val letter: Char) {
    val label: String get() = letter.uppercaseChar().toString()

    /** Distance from (x, y) to the nearest border; negative outside (as TrimTracker.Area.inset). */
    fun inset(x: Float, y: Float): Float = minOf(x - left, right - x, y - top, bottom - y)
}

data class TracePoint(val t: Int, val x: Float, val y: Float)

data class CornerMark(val t: Int, val x: Float, val y: Float, val bendDeg: Float, val cell: Int, val outcome: CornerOutcome)

data class EventMark(val t: Int, val kind: StrokeEventKind, val cell: Int, val letter: Char, val count: Int)

/**
 * One record per line, fields separated by tabs, lists by ';' and values by ','.
 * Unknown versions or broken lines decode to null (skipped), so a later format never
 * crashes an older viewer.
 */
object StrokeRecordCodec {
    const val VERSION = "v1"

    fun encode(r: StrokeRecord): String = listOf(
        VERSION,
        r.startedAt.toString(),
        r.mode.code.toString(),
        r.outcome.code.toString(),
        r.origin.toString(),
        r.durationMs.toString(),
        escape(r.romaji),
        r.density.toString(),
        r.cells.joinToString(";") { "${num(it.left)},${num(it.top)},${num(it.right)},${num(it.bottom)},${escapeChar(it.letter)}" },
        r.points.joinToString(";") { "${it.t},${num(it.x)},${num(it.y)}" },
        r.corners.joinToString(";") { "${it.t},${num(it.x)},${num(it.y)},${num(it.bendDeg)},${it.cell},${it.outcome.code}" },
        r.events.joinToString(";") { "${it.t},${it.kind.code},${it.cell},${escapeChar(it.letter)},${it.count}" },
    ).joinToString("\t")

    fun decode(line: String): StrokeRecord? = try {
        val f = line.split('\t')
        if (f.size < 12 || f[0] != VERSION) {
            null
        } else {
            StrokeRecord(
                startedAt = f[1].toLong(),
                mode = StrokeMode.of(f[2].single()) ?: throw IllegalArgumentException(f[2]),
                outcome = StrokeOutcome.of(f[3].single()) ?: throw IllegalArgumentException(f[3]),
                origin = f[4].toInt(),
                durationMs = f[5].toLong(),
                romaji = unescape(f[6]),
                density = f[7].toFloat(),
                cells = list(f[8]) { v -> CellBox(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), unescape(v[4]).single()) },
                points = list(f[9]) { v -> TracePoint(v[0].toInt(), v[1].toFloat(), v[2].toFloat()) },
                corners = list(f[10]) { v ->
                    CornerMark(
                        v[0].toInt(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), v[4].toInt(),
                        CornerOutcome.of(v[5].single()) ?: throw IllegalArgumentException(v[5]),
                    )
                },
                events = list(f[11]) { v ->
                    EventMark(
                        v[0].toInt(), StrokeEventKind.of(v[1].single()) ?: throw IllegalArgumentException(v[1]),
                        v[2].toInt(), unescape(v[3]).single(), v[4].toInt(),
                    )
                },
            )
        }
    } catch (e: RuntimeException) {
        null
    }

    private inline fun <T> list(field: String, item: (List<String>) -> T): List<T> =
        if (field.isEmpty()) emptyList() else field.split(';').map { item(it.split(',')) }

    /** One decimal place, without a trailing ".0" (pixels: plenty for a finger). */
    internal fun num(v: Float): String {
        val s = String.format(Locale.ROOT, "%.1f", v)
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }

    /** Letters, digits and '-' as they are; anything else as %XXXX (so no separator ever appears). */
    internal fun escape(s: String): String {
        val out = StringBuilder()
        for (c in s) out.append(escapeChar(c))
        return out.toString()
    }

    private fun escapeChar(c: Char): String =
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-') c.toString()
        else "%" + String.format(Locale.ROOT, "%04x", c.code)

    internal fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 5 <= s.length) {
                out.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                i += 5
            } else {
                out.append(s[i])
                i++
            }
        }
        return out.toString()
    }
}

/**
 * The log file in the app's own storage (never sent anywhere): the latest [maxRecords]
 * records, oldest first. Not thread-safe by itself: the IME writes through one
 * background thread (StrokeDebugLog), the viewer reads and clears.
 */
class StrokeLogFile(private val file: File, private val maxRecords: Int = DEFAULT_MAX_RECORDS) {

    /** Adds [record], dropping the oldest beyond [maxRecords]. Written to a temporary file, then renamed. */
    fun append(record: StrokeRecord) {
        val lines = readLines()
        val next = trimmed(lines + StrokeRecordCodec.encode(record), maxRecords)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(next.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /** Every readable record, oldest first (broken lines skipped). */
    fun readAll(): List<StrokeRecord> = readLines().mapNotNull(StrokeRecordCodec::decode)

    fun clear() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }

    private fun readLines(): List<String> =
        if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList()

    companion object {
        const val DEFAULT_MAX_RECORDS = 200
        const val FILE_NAME = "stroke_debug.log"

        /** The last [max] lines (the newest). */
        fun trimmed(lines: List<String>, max: Int): List<String> = if (lines.size <= max) lines else lines.takeLast(max)
    }
}
