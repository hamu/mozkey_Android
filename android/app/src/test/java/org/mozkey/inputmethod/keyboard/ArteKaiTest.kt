package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * アルテローマ字改 (design new-layout §3.1 A0 + §4.1 D, "D-A0"): the アルテ keys where
 * they are, G = K up, F = K right, Z = Y left, M = I left (S → z and N → m kept for the
 * first letter), and N registered on entry in the word strokes. The same synthetic paths
 * as WordStrokeEngineTest (1 px = 1 dp, the default flick threshold, the keys placed as
 * KeyboardView does with 3 dp gaps, full width 70 × 54 and the 60 % dock 42 × 54); every
 * check that names アルテ (KANA_ARTE) shows that layout is unchanged.
 */
class ArteKaiTest {

    private class Grid(val w: Float, val h: Float, val mode: KeyboardMode = KeyboardMode.KANA_ARTE_KAI, gap: Float = 3f) {
        val keys = ArrayList<Key>()
        val cells = ArrayList<StrokeEngine.Cell>()

        init {
            KeyboardLayouts.forMode(mode).rows.forEachIndexed { r, row ->
                var left = 0f
                for (key in row) {
                    val keyWidth = key.weight * w
                    val area = TrimTracker.Area(left + gap / 2, r * h + gap / 2, left + keyWidth - gap / 2, (r + 1) * h - gap / 2)
                    ArteLayout.cell(key, area)?.let {
                        keys.add(key)
                        cells.add(it)
                    }
                    left += keyWidth
                }
            }
        }

        fun index(label: String): Int = keys.indexOfFirst { it.label == label }.also { require(it >= 0) { label } }
        fun cell(label: String): StrokeEngine.Cell = cells[index(label)]
        override fun toString() = "${if (mode == KeyboardMode.KANA_ARTE_KAI) "改" else "アルテ"} ${w.toInt()}×${h.toInt()}"

        val left get() = cells.minOf { it.area.left }
        val top get() = cells.minOf { it.area.top }
        val right get() = cells.maxOf { it.area.right }
        val bottom get() = cells.maxOf { it.area.bottom }
    }

    /** A word stroke being drawn: straight lines in 2 px steps, 8 ms apart (as WordStrokeEngineTest). */
    private class Word(val grid: Grid, key: String) {
        val engine: WordStrokeEngine
        var x: Float
        var y: Float
        var time = 1000L

        init {
            val origin = grid.index(key)
            engine = WordStrokeEngine(grid.cells, origin, StrokeEngine.Thresholds(18f, 1f))
            x = grid.cells[origin].centerX
            y = grid.cells[origin].centerY
            engine.down(x, y, time)
        }

        fun to(tx: Float, ty: Float, step: Float = 2f): Word {
            val steps = ceil(hypot(tx - x, ty - y) / step).toInt().coerceAtLeast(1)
            val sx = x
            val sy = y
            for (i in 1..steps) {
                time += 8
                engine.move(sx + (tx - sx) * i / steps, sy + (ty - sy) * i / steps, time)
            }
            x = tx
            y = ty
            return this
        }

        fun by(dx: Float, dy: Float) = to(x + dx, y + dy)

        /** A flick of [length] px at [degrees] (counterclockwise from east, y up). */
        fun flick(degrees: Double, length: Float = 30f): Word {
            val a = Math.toRadians(degrees)
            return by((length * cos(a)).toFloat(), (-length * sin(a)).toFloat())
        }

        /** Through the middles of the cells [labels], in order. */
        fun path(labels: String): Word {
            for (c in labels) grid.cell(c.toString()).let { to(it.centerX, it.centerY) }
            return this
        }

        /** To [label] off its middle by [fx] / [fy] of the cell's size. */
        fun via(label: String, fx: Float, fy: Float): Word {
            val c = grid.cell(label)
            return to(c.centerX + fx * c.width, c.centerY + fy * c.height)
        }

        /** Out of the 12 keys from the middle of [label] toward [side], [depth] × the key width past their edge (W2). */
        fun out(label: String, side: Int, depth: Float = 0.4f): Word {
            val c = grid.cell(label)
            val d = depth * grid.w
            return when (side) {
                Key.LEFT -> to(grid.left - d, c.centerY)
                Key.RIGHT -> to(grid.right + d, c.centerY)
                Key.UP -> to(c.centerX, grid.top - d)
                else -> to(c.centerX, grid.bottom + d)
            }
        }

        fun rest(ms: Long): Word {
            time += ms
            engine.tick(time)
            return this
        }

        /** A loop (W3) round the middle of [label], as WordStrokeEngineTest.loopIn with its defaults. */
        fun loopIn(label: String, clockwise: Boolean = true): Word {
            val c = grid.cell(label)
            val r = 0.3 * minOf(c.width, c.height).toDouble()
            val cx = c.centerX.toDouble()
            val cy = c.centerY.toDouble()
            val sign = if (clockwise) -1.0 else 1.0
            val dx = x - cx
            val dy = -(y - cy)
            val d = hypot(dx, dy)
            val a0 = when {
                d > r * 1.05 -> atan2(dy, dx) + sign * acos(r / d)
                d > 1e-6 -> atan2(dy, dx)
                else -> -PI / 2
            }
            to((cx + r * cos(a0)).toFloat(), (cy - r * sin(a0)).toFloat())
            for (i in 1..36) {
                val a = a0 + sign * 2 * PI * i / 36
                time += 8
                x = (cx + r * cos(a)).toFloat()
                y = (cy - r * sin(a)).toFloat()
                engine.move(x, y, time)
            }
            return this
        }

        fun up(afterMs: Long = 100): String = engine.release(time + afterMs).romaji
    }

    /** A syllable stroke ([StrokeEngine]), as StrokeEngineTest's. */
    private class Syllable(val grid: Grid, key: String) {
        val engine: StrokeEngine
        var x: Float
        var y: Float
        var time = 1000L

        init {
            val origin = grid.index(key)
            engine = StrokeEngine(grid.cells, origin, StrokeEngine.Thresholds(18f, 1f))
            x = grid.cells[origin].centerX
            y = grid.cells[origin].centerY
            engine.down(x, y, time)
        }

        fun to(tx: Float, ty: Float): Syllable {
            val steps = ceil(hypot(tx - x, ty - y) / 2f).toInt().coerceAtLeast(1)
            val sx = x
            val sy = y
            for (i in 1..steps) {
                time += 8
                engine.move(sx + (tx - sx) * i / steps, sy + (ty - sy) * i / steps, time)
            }
            x = tx
            y = ty
            return this
        }

        fun by(dx: Float, dy: Float) = to(x + dx, y + dy)
        fun toCell(label: String) = grid.cell(label).let { to(it.centerX, it.centerY) }
        fun up(): String = engine.release(time + 100).romaji
    }

    private val standard = Grid(70f, 54f)
    private val docked = Grid(42f, 54f)
    private val both = listOf(standard, docked)
    private val arteStandard = Grid(70f, 54f, KeyboardMode.KANA_ARTE)
    private val arteDocked = Grid(42f, 54f, KeyboardMode.KANA_ARTE)
    private val arteBoth = listOf(arteStandard, arteDocked)

    private val one = WordStrokeEngine.dwellUntil(1) + 20
    private val two = WordStrokeEngine.dwellUntil(2) + 20

    private fun word(g: Grid, key: String, path: String) = Word(g, key).path(path).up()

    // ------------------------------------------------------------ the layout

    private fun flickLetters(key: Key): List<Char?> =
        (Key.LEFT..Key.DOWN).map { (key.flicks.getOrNull(it)?.action as? KeyAction.MozcChar)?.code?.toChar() }

    @Test
    fun theKeysStayWhereTheyAre() {
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.label } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.label } })
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.arte } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.arte } })
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.action } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.action } })
    }

    @Test
    fun theFlicksOfArteKai() {
        val keys = ArteLayout.KAI_KEYS.flatten().associateBy { it.label }
        // left, up, right, down
        assertEquals(listOf('c', 'x', null, null), flickLetters(keys.getValue("A")))
        assertEquals(listOf(null, 'g', 'f', null), flickLetters(keys.getValue("K")))
        assertEquals(listOf(null, 'p', 'b', null), flickLetters(keys.getValue("H")))
        assertEquals(listOf('z', null, null, null), flickLetters(keys.getValue("Y")))
        assertEquals(listOf(null, null, 'z', null), flickLetters(keys.getValue("S")))
        assertEquals(listOf(null, null, 'd', null), flickLetters(keys.getValue("T")))
        assertEquals(listOf('m', null, null, null), flickLetters(keys.getValue("I")))
        assertEquals(listOf(null, null, 'm', null), flickLetters(keys.getValue("N")))
        assertEquals(listOf(null, 'j', 'w', null), flickLetters(keys.getValue("R")))
        assertEquals(listOf("G", "F"), listOf(keys.getValue("K").flicks[Key.UP]!!.label, keys.getValue("K").flicks[Key.RIGHT]!!.label))
        assertEquals("Z", keys.getValue("Y").flicks[Key.LEFT]!!.label)
        assertEquals("M", keys.getValue("I").flicks[Key.LEFT]!!.label)
        // S's up flick is the 10-key as on アルテ; the bottom row is アルテ's.
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), keys.getValue("S").flicks[Key.UP]!!.action)
        assertEquals(ArteLayout.KEYS[3], ArteLayout.KAI_KEYS[3])
        // L and Q are gone (no word is spelt with them); ぁ… stay on A → up = X.
        val letters = ArteLayout.KAI_KEYS.flatten().flatMap { flickLetters(it) }.filterNotNull()
        assertFalse('l' in letters)
        assertFalse('q' in letters)
        // アルテ itself is as it was.
        val arte = ArteLayout.KEYS.flatten().associateBy { it.label }
        assertEquals(listOf(null, 'f', 'g', null), flickLetters(arte.getValue("K")))
        assertEquals(listOf('l', null, null, null), flickLetters(arte.getValue("Y")))
        assertEquals(listOf('q', null, null, null), flickLetters(arte.getValue("I")))
    }

    /** D (design §4.1): only アルテ改's N registers on entry; no key of アルテ does. */
    @Test
    fun onlyArteKaisNRegistersOnEntry() {
        assertEquals(listOf("N"), ArteLayout.KAI_KEYS.flatten().filter { it.arteEntry }.map { it.label })
        assertTrue(ArteLayout.KEYS.flatten().none { it.arteEntry })
        assertEquals(listOf("N"), standard.keys.filterIndexed { i, _ -> standard.cells[i].entryRegisters }.map { it.label })
        assertTrue(arteStandard.cells.none { it.entryRegisters })
    }

    @Test
    fun theKeyboardOfArteKai() {
        val kai = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_KAI)
        val arte = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE)
        assertTrue(KeyboardMode.KANA_ARTE_KAI.isKana)
        assertFalse(KeyboardMode.KANA_ARTE_KAI.isAlphabet)
        assertEquals(12, kai.rows.flatten().count { it.arte != null })
        // The same function key columns and height as アルテ.
        assertEquals(arte.rowHeightDp, kai.rowHeightDp)
        assertEquals(arte.rows.map { row -> row.filter { it.functional }.map { it.label } }, kai.rows.map { row -> row.filter { it.functional }.map { it.label } })
        // アルテ's trim flick, with or without the turn flick.
        assertNotNull(kai.trim)
        assertEquals(ArteLayout.TRIM_ACTION, kai.trim!!.action)
        assertTrue(kai.trimActive(turnFlickEnabled = false))
        assertTrue(kai.trimActive(turnFlickEnabled = true))
        for (switchKey in listOf(true, false)) assertNotNull(KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_KAI, switchKey))
    }

    // ------------------------------------------------------------ taps, flicks, the first letter

    @Test
    fun theFirstLettersFlicks() {
        for (g in both) {
            assertEquals("$g", "k", Word(g, "K").by(5f, -4f).up())
            assertEquals("$g", "g", Word(g, "K").by(0f, -30f).up())
            assertEquals("$g", "f", Word(g, "K").by(30f, 0f).up())
            assertEquals("$g", "ga", Word(g, "K").by(0f, -60f).path("A").up())
            assertEquals("$g", "fa", Word(g, "K").flick(0.0, 30f).path("A").up())
            assertEquals("$g", "z", Word(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "za", Word(g, "Y").by(-30f, 0f).path("A").up())
            assertEquals("$g", "y", Word(g, "Y").by(3f, 3f).up())
            // S → z and N → m stay for the first letter (the same letter in two places).
            assertEquals("$g", "za", Word(g, "S").flick(0.0, 25f).path("A").up())
            assertEquals("$g", "ma", Word(g, "N").flick(0.0, 25f).path("A").up())
            assertEquals("$g", "m", Word(g, "I").by(-30f, 0f).up())
            assertEquals("$g", "i", Word(g, "I").by(3f, 3f).up())
            assertEquals("$g", "x", Word(g, "A").by(0f, -30f).up())
        }
    }

    @Test
    fun syllableStrokes() {
        for (g in both) {
            assertEquals("$g", "fi", Syllable(g, "K").by(25f, 0f).toCell("I").up())
            assertEquals("$g", "ga", Syllable(g, "K").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "ki", Syllable(g, "K").toCell("I").up())
            for (v in "AIUEO") {
                assertEquals("$g Z→$v", "z${v.lowercaseChar()}", Syllable(g, "Y").by(-30f, 0f).toCell(v.toString()).up())
                val i = g.cell("I")
                assertEquals("$g M→$v", "m${v.lowercaseChar()}", Syllable(g, "I").to(i.area.left - 20f, i.centerY).toCell(v.toString()).up())
            }
            assertEquals("$g", "z", Syllable(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "m", Syllable(g, "I").by(-30f, 0f).up())
            assertEquals("$g", "za", Syllable(g, "S").by(25f, 0f).toCell("A").up())
            assertEquals("$g", "ma", Syllable(g, "N").by(25f, 0f).toCell("A").up())
        }
    }

    // ------------------------------------------------------------ が・ざ・ま行 in a word: spills (W2)

    /** G (K up), Z (Y left), M (I left) out of the 12 keys and back: no loop for が・ざ・ま行 any more. */
    @Test
    fun gZMSpillInAWord() {
        // start, through, spilled from, side, then, result
        val cases = listOf(
            listOf("S", "OK", "K", Key.UP, "A", "soga"), // そが
            listOf("A", "K", "K", Key.UP, "O", "ago"), // あご
            listOf("N", "AK", "K", Key.UP, "ARE", "nagare"), // ながれ
            listOf("T", "AK", "K", Key.UP, "I", "tagi"), // たぎ
            listOf("K", "AY", "Y", Key.LEFT, "U", "kazu"), // かず
            listOf("K", "AY", "Y", Key.LEFT, "E", "kaze"), // かぜ
            listOf("S", "UY", "Y", Key.LEFT, "U", "suzu"), // すず
            listOf("S", "Y", "Y", Key.LEFT, "YA", "sza"), // Y crossed straight is dropped, then Z
            listOf("H", "AI", "I", Key.LEFT, "A", "hama"), // はま: M replaces the I that led out
            listOf("K", "AI", "I", Key.LEFT, "E", "kame"), // かめ
            listOf("K", "UI", "I", Key.LEFT, "O", "kumo"), // くも
            listOf("T", "AI", "I", Key.LEFT, "I", "tami"), // たみ: back on I, the vowel is a new letter
            listOf("N", "I", "I", Key.LEFT, "I", "nmi"), // んみ
            // As on アルテ: the other spills, and A's X / U's v keep the vowel (かぁ).
            listOf("T", "AH", "H", Key.RIGHT, "ERU", "taberu"),
            listOf("I", "T", "T", Key.RIGHT, "O", "ido"),
            listOf("A", "R", "R", Key.RIGHT, "A", "awa"),
            listOf("T", "H", "H", Key.UP, "A", "tpa"),
            listOf("K", "A", "A", Key.UP, "A", "kaxa"),
            listOf("K", "A", "A", Key.LEFT, "A", "kca"),
            listOf("K", "EU", "U", Key.LEFT, "U", "kevu"),
            listOf("O", "H", "H", Key.RIGHT, "U", "obu"),
        )
        for (g in both) {
            for (depth in listOf(0.35f, 0.4f, 0.45f)) {
                for (c in cases) {
                    val w = Word(g, c[0] as String).path(c[1] as String).out(c[2] as String, c[3] as Int, depth)
                    assertEquals("$g $depth $c", c[5], w.path(c[4] as String).up())
                }
            }
            assertEquals("$g", "ながれ", RomajiComposer.compose(Word(g, "N").path("AK").out("K", Key.UP).path("ARE").up()))
            assertEquals("$g", "かぜ", RomajiComposer.compose(Word(g, "K").path("AY").out("Y", Key.LEFT).path("E").up()))
            assertEquals("$g", "はま", RomajiComposer.compose(Word(g, "H").path("AI").out("I", Key.LEFT).path("A").up()))
        }
    }

    /** The spill letters of アルテ改: G on K's top, Z on Y's left, M on I's left; F is inward (a loop). */
    @Test
    fun theSpillLettersOfArteKai() {
        for (g in both) {
            val found = HashMap<String, Char>()
            for (i in g.cells.indices) {
                for (side in Key.LEFT..Key.DOWN) {
                    val c = g.cells[i]
                    val w = Word(g, g.keys[i].label)
                    val other = g.cells.indices.first { it != i && g.cells[it].role == ArteRole.VOWEL }
                    w.to(g.cells[other].centerX, g.cells[other].centerY).to(c.centerX, c.centerY)
                    val d = 0.4f * g.w
                    when (side) {
                        Key.LEFT -> w.to(g.left - d, c.centerY)
                        Key.RIGHT -> w.to(g.right + d, c.centerY)
                        Key.UP -> w.to(c.centerX, g.top - d)
                        else -> w.to(c.centerX, g.bottom + d)
                    }
                    if (w.engine.spillCell == i && w.engine.spillDirection == side) {
                        w.to(c.centerX, c.centerY)
                        val last = w.engine.items.last()
                        assertEquals("$g ${g.keys[i].label} $side", side, last.spill)
                        found["${g.keys[i].label}$side"] = last.letter
                    }
                }
            }
            val l = Key.LEFT
            val u = Key.UP
            val r = Key.RIGHT
            assertEquals(
                "$g",
                mapOf(
                    "A$l" to 'c', "A$u" to 'x', "K$u" to 'g', "H$u" to 'p', "H$r" to 'b', "Y$l" to 'z',
                    "T$r" to 'd', "I$l" to 'm', "R$r" to 'w', "U$l" to 'v', "O$r" to '-',
                ),
                found,
            )
        }
    }

    /**
     * き + も: I's M replaces the I that led out, so a word with I right before M takes a
     * lift (design §5.1): き, then I → left = M (the latch) → O = も.
     */
    @Test
    fun iThenMTakesALift() {
        for (g in both) {
            assertEquals("$g", "ki", word(g, "K", "I"))
            assertEquals("$g", "mo", Word(g, "I").by(-20f, 0f).path("O").up())
        }
    }

    /**
     * 語中の じゃ (design §3.1 A0: Z → Y is the same cell): Z out of Y and back, rest on Y
     * = the y. On アルテ a rest there doubles L as before.
     */
    @Test
    fun aRestBackOnYAfterZIsTheY() {
        for (g in both) {
            assertEquals("$g", "kaza", Word(g, "K").path("AY").out("Y", Key.LEFT).path("YA").up())
            val kazya = Word(g, "K").path("AY").out("Y", Key.LEFT).path("Y").rest(two).path("A").up()
            assertEquals("$g", "kazya", kazya)
            assertEquals("$g", "かじゃ", RomajiComposer.compose(kazya))
        }
        for (g in arteBoth) {
            assertEquals("$g", "kalla", Word(g, "K").path("AY").out("Y", Key.LEFT).path("Y").rest(two).path("A").up())
        }
    }

    // ------------------------------------------------------------ loops (W3): F, and z m J as before

    @Test
    fun theLoopLettersOfArteKai() {
        for (g in both) {
            val found = HashMap<String, Pair<Char, Int>>()
            for (i in g.cells.indices) {
                val label = g.keys[i].label
                val w = Word(g, if (i < 6) "U" else "A").loopIn(label)
                w.engine.items.lastOrNull { it.loop >= 0 }?.let { found[label] = it.letter to it.loop }
            }
            assertEquals(
                "$g",
                mapOf("K" to ('f' to Key.RIGHT), "S" to ('z' to Key.RIGHT), "N" to ('m' to Key.RIGHT), "R" to ('j' to Key.UP)),
                found,
            )
        }
    }

    /** ふぁ系 by the loop in K: あふぉ, ふぁ (on the first key, as the latch); あま with N registered on entry first. */
    @Test
    fun aLoopInKIsF() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                assertEquals(m, "afo", Word(g, "A").loopIn("K", clockwise = cw).path("O").up())
                assertEquals(m, "fa", Word(g, "K").loopIn("K", clockwise = cw).path("A").up())
                assertEquals(m, "ふぁ", RomajiComposer.compose(Word(g, "K").loopIn("K", clockwise = cw).path("A").up()))
                assertEquals(m, "kazi", Word(g, "K").path("A").loopIn("S", clockwise = cw).path("I").up())
                // N was registered on entering it (D): the loop replaces it, no ん + M.
                assertEquals(m, "ama", Word(g, "A").loopIn("N", clockwise = cw).path("A").up())
            }
        }
    }

    // ------------------------------------------------------------ D: N registered on entry (design §4.1)

    /**
     * The owner's words (design §0, §4.3): N crossed at a shallow angle is registered
     * on entry and kept (19°, 33°), drawn through the middles of the keys; on アルテ the
     * same paths lose the N (the reason for D), which shows アルテ is unchanged.
     */
    @Test
    fun nIsRegisteredOnEntry() {
        val words = listOf(
            Triple("T", "ONARI", "toari"), // となり
            Triple("T", "ORENAI", "toreai"), // とれない
            Triple("O", "NA", "oa"), // おな(じ)
            Triple("A", "NO", "ao"), // あの
            Triple("I", "KENAI", "ikeai"), // いけない
            Triple("O", "KONAU", "okoau"), // おこなう
            Triple("K", "OTONA", "kotoa"), // こ(と)な
        )
        for (g in both) {
            for ((key, path, _) in words) {
                assertEquals("$g $key$path", (key + path).lowercase(), word(g, key, path))
            }
            assertEquals("$g", "となり", RomajiComposer.compose(word(g, "T", "ONARI")))
            assertEquals("$g", "とれない", RomajiComposer.compose(word(g, "T", "ORENAI")))
        }
        for (g in arteBoth) {
            for ((key, path, arte) in words) assertEquals("$g $key$path", arte, word(g, key, path))
        }
    }

    /** A cell crossed in a straight line is still no letter: N dropped on the way out (15° rule), as Y. */
    @Test
    fun nCrossedStraightIsDropped() {
        for (g in both) {
            assertEquals("$g", "uto", word(g, "U", "TO")) // U → T through N
            assertEquals("$g", "ko", word(g, "K", "O")) // through S, R
            assertEquals("$g", "ke", word(g, "K", "E")) // through S, N
            assertEquals("$g", "yo", word(g, "Y", "O")) // through N
            assertEquals("$g", "ki", word(g, "K", "I"))
            assertEquals("$g", "kyouto", word(g, "K", "YOUTO"))
            assertEquals("$g", "toukyou", word(g, "T", "OUKYOU"))
            assertEquals("$g", "kayo", word(g, "K", "AYO")) // Y → O through N: N judged from Y's entry
            assertEquals("$g", "kau", word(g, "K", "AYU"))
            // てんき (E → N → K, a true straight line): still a rest on N (design §5.1).
            assertEquals("$g", "teki", word(g, "T", "ENKI"))
            assertEquals("$g", "tenki", Word(g, "T").path("EN").rest(one).path("KI").up())
        }
        assertEquals("kesa", Word(standard, "K").path("EN").path("SA").up())
        assertEquals("kensa", Word(standard, "K").path("EN").rest(one).path("SA").up())
    }

    @Test
    fun nAsBefore() {
        for (g in both) {
            assertEquals("$g", "kann", word(g, "K", "AN"))
            assertEquals("$g", "kana", word(g, "K", "ANA"))
            assertEquals("$g", "nann", word(g, "N", "AN"))
            assertEquals("$g", "kounn", word(g, "K", "OUN"))
            assertEquals("$g", "unn", word(g, "U", "N"))
            assertEquals("$g", "anata", word(g, "A", "NATA"))
            assertEquals("$g", "sono", word(g, "S", "ONO"))
            // ん before a vowel: rest on N until 2.
            val kinen = Word(g, "K").path("IN").rest(two).path("EN").up()
            assertEquals("$g", "kinnenn", kinen)
            assertEquals("$g", "きんえん", RomajiComposer.compose(kinen))
        }
    }

    /**
     * とれやい / とれにゃい (design §2.2): N → A crossing Y's core off the middle. On アルテ
     * Y stays (judged from the corner at E, N's bend counts); アルテ改 judges Y from N's
     * entry point, so it is a straight pass and N stays: とれない.
     */
    @Test
    fun noToreyai() {
        // (key size, N off its middle, A off its middle) as fractions of the cell
        val paths = listOf(
            Triple(70f, 0f to -0.1f, -0.2f to 0f),
            Triple(70f, 0f to 0f, -0.2f to 0.2f),
            Triple(70f, 0f to -0.2f, -0.2f to 0f),
            Triple(42f, 0.2f to -0.1f, -0.2f to 0.2f),
            Triple(42f, 0.2f to -0.2f, -0.2f to 0.2f),
        )
        fun draw(g: Grid, n: Pair<Float, Float>, a: Pair<Float, Float>): String =
            Word(g, "T").path("ORE").via("N", n.first, n.second).via("A", a.first, a.second).path("I").up()
        for ((width, n, a) in paths) {
            val kai = if (width == 70f) standard else docked
            val arte = if (width == 70f) arteStandard else arteDocked
            assertEquals("$kai $n $a", "torenai", draw(kai, n, a))
            assertEquals("$arte $n $a", "toreyai", draw(arte, n, a))
        }
    }

    // ------------------------------------------------------------ the debug log

    private class Events : StrokeObserver {
        val kinds = ArrayList<Pair<StrokeEventKind, Char>>()
        override fun onCorner(time: Long, x: Float, y: Float, bendDeg: Float, cell: Int, outcome: CornerOutcome) {}
        override fun onEvent(time: Long, kind: StrokeEventKind, cell: Int, letter: Char, count: Int) {
            kinds.add(kind to letter)
        }
    }

    @Test
    fun theDebugLogTellsNInAndOut() {
        for (g in both) {
            val kept = Word(g, "T").also { it.engine.observer = Events() }
            kept.path("ONA")
            val keptEvents = (kept.engine.observer as Events).kinds
            assertTrue("$g", (StrokeEventKind.N_ENTER to 'n') in keptEvents)
            assertFalse("$g", keptEvents.any { it.first == StrokeEventKind.N_DROP })
            val crossed = Word(g, "U").also { it.engine.observer = Events() }
            crossed.path("T")
            val crossedEvents = (crossed.engine.observer as Events).kinds
            assertTrue("$g", (StrokeEventKind.N_ENTER to 'n') in crossedEvents)
            assertTrue("$g", (StrokeEventKind.N_DROP to 'n') in crossedEvents)
        }
        // アルテ: no N events.
        val arte = Word(arteStandard, "U").also { it.engine.observer = Events() }
        arte.path("T")
        assertTrue((arte.engine.observer as Events).kinds.none { it.first == StrokeEventKind.N_ENTER || it.first == StrokeEventKind.N_DROP })
    }

    @Test
    fun nEventsInTheLog() {
        assertEquals(StrokeEventKind.N_ENTER, StrokeEventKind.of('N'))
        assertEquals(StrokeEventKind.N_DROP, StrokeEventKind.of('D'))
        assertEquals("N素通り", StrokeAnalysis.eventTag(StrokeEventKind.N_DROP, 'n', 0))
        assertNull(StrokeAnalysis.eventTag(StrokeEventKind.N_ENTER, 'n', 1))
        val r = StrokeRecord(
            startedAt = 1L, mode = StrokeMode.WORD, outcome = StrokeOutcome.STROKE, origin = 0, durationMs = 300L,
            romaji = "tonari", density = 1f,
            cells = listOf(CellBox(0f, 0f, 10f, 10f, 't'), CellBox(10f, 0f, 20f, 10f, 'n')),
            points = listOf(TracePoint(0, 1f, 1f)), corners = emptyList(),
            events = listOf(EventMark(10, StrokeEventKind.N_ENTER, 1, 'n', 1), EventMark(20, StrokeEventKind.N_DROP, 1, 'n', 0)),
        )
        assertEquals(r, StrokeRecordCodec.decode(StrokeRecordCodec.encode(r)))
        assertTrue(1 in StrokeAnalysis.registeredCells(r))
    }
}
