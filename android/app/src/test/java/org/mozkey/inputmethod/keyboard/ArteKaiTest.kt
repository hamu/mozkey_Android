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
 * アルテローマ字改 (design new-layout §3.1 A0 + §4.1 D, "D-A0", improved by §9 without
 * s_TN): the アルテ keys where they are, G = K up, F = A left, Z = Y left, M = I left
 * (S → z and N → m kept for the first letter), S T N R registered on entry in the word
 * strokes, and a rest on I / A keeping the vowel before its M / F (rule R). The same synthetic paths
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

    /** アルテ's keys where they are (T and N swapped, design §9.2 s_TN, was tried and went back). */
    @Test
    fun theKeysStayWhereTheyAre() {
        assertEquals(
            listOf(listOf("A", "K", "H"), listOf("Y", "S", "T"), listOf("I", "N", "R"), listOf("U", "E", "O")),
            ArteLayout.KAI_KEYS.map { row -> row.map { it.label } },
        )
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.label } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.label } })
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.arte } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.arte } })
        assertEquals(ArteLayout.KEYS.map { row -> row.map { it.action } }, ArteLayout.KAI_KEYS.map { row -> row.map { it.action } })
    }

    @Test
    fun theFlicksOfArteKai() {
        val keys = ArteLayout.KAI_KEYS.flatten().associateBy { it.label }
        // left, up, right, down
        assertEquals(listOf('f', 'x', null, null), flickLetters(keys.getValue("A")))
        assertEquals(listOf(null, 'g', null, null), flickLetters(keys.getValue("K")))
        assertEquals(listOf(null, 'p', 'b', null), flickLetters(keys.getValue("H")))
        assertEquals(listOf('z', null, null, null), flickLetters(keys.getValue("Y")))
        assertEquals(listOf(null, null, 'z', null), flickLetters(keys.getValue("S")))
        assertEquals(listOf(null, null, 'd', null), flickLetters(keys.getValue("T")))
        assertEquals(listOf('m', null, null, null), flickLetters(keys.getValue("I")))
        assertEquals(listOf(null, null, 'm', null), flickLetters(keys.getValue("N")))
        assertEquals(listOf(null, 'j', 'w', null), flickLetters(keys.getValue("R")))
        assertEquals("G", keys.getValue("K").flicks[Key.UP]!!.label)
        assertNull(keys.getValue("K").flicks[Key.RIGHT])
        assertEquals("F", keys.getValue("A").flicks[Key.LEFT]!!.label)
        assertEquals("Z", keys.getValue("Y").flicks[Key.LEFT]!!.label)
        assertEquals("M", keys.getValue("I").flicks[Key.LEFT]!!.label)
        // だ行 is where it is on アルテ (T → right); N → right = m for the first letter.
        assertEquals("D", keys.getValue("T").flicks[Key.RIGHT]!!.label)
        assertEquals("m", keys.getValue("N").flicks[Key.RIGHT]!!.label)
        // S's up flick is the 10-key as on アルテ; the bottom row is アルテ's.
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), keys.getValue("S").flicks[Key.UP]!!.action)
        assertEquals(ArteLayout.KEYS[3], ArteLayout.KAI_KEYS[3])
        // L, Q and c are gone (no word is spelt with them); ぁ… stay on A → up = X, F is on A's left only.
        val letters = ArteLayout.KAI_KEYS.flatten().flatMap { flickLetters(it) }.filterNotNull()
        assertFalse('l' in letters)
        assertFalse('q' in letters)
        assertFalse('c' in letters)
        assertEquals(1, letters.count { it == 'f' })
        // アルテ itself is as it was.
        val arte = ArteLayout.KEYS.flatten().associateBy { it.label }
        assertEquals(listOf(null, 'f', 'g', null), flickLetters(arte.getValue("K")))
        assertEquals(listOf('l', null, null, null), flickLetters(arte.getValue("Y")))
        assertEquals(listOf('q', null, null, null), flickLetters(arte.getValue("I")))
    }

    /** D (design §4.1, §9.2 E): アルテ改's S T N R register on entry (not K H, nor the vowels); no key of アルテ does. */
    @Test
    fun arteKaisEntryKeys() {
        assertEquals(listOf("S", "T", "N", "R"), ArteLayout.KAI_KEYS.flatten().filter { it.arteEntry }.map { it.label })
        assertTrue(ArteLayout.KEYS.flatten().none { it.arteEntry })
        assertEquals(listOf("S", "T", "N", "R"), standard.keys.filterIndexed { i, _ -> standard.cells[i].entryRegisters }.map { it.label })
        assertTrue(arteStandard.cells.none { it.entryRegisters })
        // The other layouts have none either (the アルテ改 rules of WordStrokeEngine stay off there).
        for (keys in listOf(ArteLayout.ZIGZAG_KEYS, ArteLayout.ZIGZAG5_KEYS)) assertTrue(keys.flatten().none { it.arteEntry })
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
            assertEquals("$g", "ga", Word(g, "K").by(0f, -60f).path("A").up())
            // F: A → left (語頭の ふぁ = out and back onto A, ふぉ = on to O).
            assertEquals("$g", "f", Word(g, "A").by(-30f, 0f).up())
            assertEquals("$g", "fa", Word(g, "A").out("A", Key.LEFT).path("A").up())
            assertEquals("$g", "ふぁ", RomajiComposer.compose(Word(g, "A").out("A", Key.LEFT).path("A").up()))
            assertEquals("$g", "fo", Word(g, "A").by(-30f, 0f).path("O").up())
            assertEquals("$g", "z", Word(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "za", Word(g, "Y").by(-30f, 0f).path("A").up())
            assertEquals("$g", "y", Word(g, "Y").by(3f, 3f).up())
            // S → z and N → m stay for the first letter (the same letter in two places); T → D.
            assertEquals("$g", "za", Word(g, "S").flick(0.0, 25f).path("A").up())
            assertEquals("$g", "ma", Word(g, "N").flick(0.0, 25f).path("A").up())
            assertEquals("$g", "da", Word(g, "T").flick(0.0, 22f).path("A").up())
            assertEquals("$g", "m", Word(g, "I").by(-30f, 0f).up())
            assertEquals("$g", "i", Word(g, "I").by(3f, 3f).up())
            assertEquals("$g", "x", Word(g, "A").by(0f, -30f).up())
        }
    }

    /**
     * The inward first-letter flicks drawn into the next key's middle (S → right = z into
     * T, N → right = m into R; the owner's report of 2027-01-01: ず came out as zつ): T and
     * R are registered on entry in a word, but the key the latch reaches into is the
     * flick's way, no letter. The outward ones (T → D, R → W) as well.
     */
    @Test
    fun theInwardFlicksIntoTheNextKey() {
        for (g in both) {
            assertEquals("$g", "zu", Word(g, "S").path("TU").up())
            assertEquals("$g", "ず", RomajiComposer.compose(Word(g, "S").path("TU").up()))
            assertEquals("$g", "zo", Word(g, "S").path("TO").up())
            assertEquals("$g", "ma", Word(g, "N").path("RA").up())
            assertEquals("$g", "mu", Word(g, "N").path("RU").up())
            assertEquals("$g", "mo", Word(g, "N").path("RO").up())
            assertEquals("$g", "む", RomajiComposer.compose(Word(g, "N").path("RU").up()))
            assertEquals("$g", "z", Word(g, "S").path("T").up())
            assertEquals("$g", "m", Word(g, "N").path("R").up())
            assertEquals("$g", "da", Word(g, "T").flick(0.0, 22f).path("A").up())
            // R's flick out of R's hold, as WordStrokeEngineTest's わたし: a 22 px one stays in
            // it on the docked keys, the finger passes the tap zone again on its way to A,
            // heading 44.5° off up (within FLICK_HALF_DEG), and the latch moves to J ("ja").
            assertEquals("$g", "wa", Word(g, "R").flick(0.0, 25f).path("A").up())
            // Without the latch T is still a letter entered (すと).
            assertEquals("$g", "suto", word(g, "S", "UTO"))
        }
    }

    @Test
    fun syllableStrokes() {
        for (g in both) {
            assertEquals("$g", "ga", Syllable(g, "K").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "ki", Syllable(g, "K").toCell("I").up())
            for (v in "AIUEO") {
                assertEquals("$g Z→$v", "z${v.lowercaseChar()}", Syllable(g, "Y").by(-30f, 0f).toCell(v.toString()).up())
                val i = g.cell("I")
                assertEquals("$g M→$v", "m${v.lowercaseChar()}", Syllable(g, "I").to(i.area.left - 20f, i.centerY).toCell(v.toString()).up())
            }
            for (v in "AIEO") {
                val a = g.cell("A")
                assertEquals("$g F→$v", "f${v.lowercaseChar()}", Syllable(g, "A").to(a.area.left - 20f, a.centerY).toCell(v.toString()).up())
            }
            assertEquals("$g", "f", Syllable(g, "A").by(-30f, 0f).up())
            assertEquals("$g", "z", Syllable(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "m", Syllable(g, "I").by(-30f, 0f).up())
            assertEquals("$g", "za", Syllable(g, "S").by(25f, 0f).toCell("A").up())
            assertEquals("$g", "ma", Syllable(g, "N").by(25f, 0f).toCell("A").up())
        }
    }

    // ------------------------------------------------------------ が・ざ・ま行 in a word: spills (W2)

    /** G (K up), Z (Y left), M (I left), F (A left) out of the 12 keys and back: no loop for が・ざ・ま行・ふぁ any more. */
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
            listOf("S", "OA", "A", Key.LEFT, "A", "sofa"), // そふぁ: F replaces the A that led out
            listOf("K", "A", "A", Key.LEFT, "A", "kfa"), // A crossed straight: no a before the F
            // As on アルテ: the other spills, and A's X / U's v keep the vowel (かぁ).
            listOf("T", "AH", "H", Key.RIGHT, "ERU", "taberu"),
            listOf("I", "T", "T", Key.RIGHT, "O", "ido"),
            listOf("A", "R", "R", Key.RIGHT, "A", "awa"),
            listOf("T", "H", "H", Key.UP, "A", "tpa"),
            listOf("K", "A", "A", Key.UP, "A", "kaxa"),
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
            assertEquals("$g", "そふぁ", RomajiComposer.compose(Word(g, "S").path("OA").out("A", Key.LEFT).path("A").up()))
        }
    }

    /** The spill letters of アルテ改: G on K's top, F on A's left, Z on Y's left, M on I's left. */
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
                    "A$l" to 'f', "A$u" to 'x', "K$u" to 'g', "H$u" to 'p', "H$r" to 'b', "Y$l" to 'z',
                    "T$r" to 'd', "I$l" to 'm', "R$r" to 'w', "U$l" to 'v', "O$r" to '-',
                ),
                found,
            )
        }
    }

    /**
     * Rule R (design §9.2): I's M (A's F) replaces the vowel that led out, unless the
     * finger rested on the vowel first: きも = K → I, a short rest, out left, → O (no lift
     * any more); かふぁ = K → A, a rest, out left, back on A. Without the rest it is
     * replaced as before (km…). The lift still works (き, then I → left = M → O = も).
     */
    @Test
    fun aRestOnTheVowelKeepsItBeforeMOrF() {
        for (g in both) {
            val kimo = Word(g, "K").path("I").rest(one).out("I", Key.LEFT).path("O").up()
            assertEquals("$g", "kimo", kimo)
            assertEquals("$g", "きも", RomajiComposer.compose(kimo))
            assertEquals("$g", "kmo", Word(g, "K").path("I").out("I", Key.LEFT).path("O").up())
            assertEquals("$g", "kafa", Word(g, "K").path("A").rest(one).out("A", Key.LEFT).path("A").up())
            assertEquals("$g", "ki", word(g, "K", "I"))
            assertEquals("$g", "mo", Word(g, "I").by(-20f, 0f).path("O").up())
        }
        // アルテ: I's Q keeps the vowel with or without a rest (the rule is アルテ改's only).
        for (g in arteBoth) {
            assertEquals("$g", "kiqo", Word(g, "K").path("I").out("I", Key.LEFT).path("O").up())
        }
    }

    /** ふぁいる (語頭, A → left out and back onto A) and そふぁ (語中, the spill) as whole words. */
    @Test
    fun fInAWord() {
        for (g in both) {
            val fairu = Word(g, "A").out("A", Key.LEFT).path("AIRU").up()
            assertEquals("$g", "fairu", fairu)
            assertEquals("$g", "ふぁいる", RomajiComposer.compose(fairu))
            assertEquals("$g", "sofa", Word(g, "S").path("OA").out("A", Key.LEFT).path("A").up())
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

    // ------------------------------------------------------------ loops (W3): z m J for the first letter only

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
                mapOf("S" to ('z' to Key.RIGHT), "N" to ('m' to Key.RIGHT), "R" to ('j' to Key.UP)),
                found,
            )
        }
    }

    /** The inward flicks still loop (W3): かじ in S, あま in N; S and N were registered on entering them (D), the loop replaces them (no ん + M). */
    @Test
    fun loopsInSAndN() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                assertEquals(m, "kazi", Word(g, "K").path("A").loopIn("S", clockwise = cw).path("I").up())
                assertEquals(m, "ama", Word(g, "A").loopIn("N", clockwise = cw).path("A").up())
            }
        }
    }

    // ------------------------------------------------------------ D: S T N R registered on entry (design §4.1, §9.2)

    /**
     * The owner's words (design §0, §4.3): N crossed at a shallow angle is registered
     * on entry and kept (19°, 33°), drawn through the middles of the keys; on アルテ the
     * same paths lose the N (the reason for D), which shows アルテ is unchanged. N → A
     * runs between Y and S: whichever it crosses is dropped (straight from where it left
     * N), no んさ (the reason T and N went back, design §9.2 s_TN).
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

    /**
     * Design §9.1 / §9.2: the words アルテ改 lost before, now drawn straight through the
     * middles of the keys. あろう・だろう (A → R → O: R crossed at a shallow angle, kept by
     * E), あそこ (A → S → O), となり (N → A between Y and S, nothing added).
     */
    @Test
    fun theWeakWordsOfArteKai() {
        val words = listOf(
            "A" to "ROU", // あろう
            "A" to "SOKO", // あそこ
            "T" to "ONARI", // となり
            "O" to "KONAU", // おこなう
        )
        for (g in both) {
            for ((key, path) in words) assertEquals("$g $key$path", (key + path).lowercase(), word(g, key, path))
            assertEquals("$g", "となり", RomajiComposer.compose(word(g, "T", "ONARI")))
            assertEquals("$g", "あそこ", RomajiComposer.compose(word(g, "A", "SOKO")))
            // ほしゅう: S → Y → U, a rest on U for the second u.
            assertEquals("$g", "hosyuu", Word(g, "H").path("OSYU").rest(two).up())
            // だろう: D is T → right (the latch), then A → R → O → U.
            assertEquals("$g", "darou", Word(g, "T").flick(0.0, 22f).path("AROU").up())
        }
    }

    /**
     * A cell crossed in a straight line is still no letter: S T N R dropped on the way out
     * (15° rule), as Y. The crossings the owner asked about (design §9.5: A → N, H → I,
     * U → N …), N in the middle of the third row.
     */
    @Test
    fun entryKeysCrossedStraightAreDropped() {
        for (g in both) {
            assertEquals("$g", "uto", word(g, "U", "TO")) // U → T through N
            assertEquals("$g", "ko", word(g, "K", "O")) // through S, R
            assertEquals("$g", "ke", word(g, "K", "E")) // through S, N
            assertEquals("$g", "kevu", Word(g, "K").path("EU").out("U", Key.LEFT).path("U").up())
            assertEquals("$g", "yo", word(g, "Y", "O")) // through N
            assertEquals("$g", "hi", word(g, "H", "I")) // through S
            assertEquals("$g", "ki", word(g, "K", "I"))
            for (w in listOf("ANO", "INA", "AINA", "KINA", "SINA", "HINO", "NANOE", "NUNA", "HAI", "INU", "UNO", "UNAU")) {
                assertEquals("$g $w", w.lowercase(), word(g, w.take(1), w.drop(1)))
            }
            assertEquals("$g", "kyouto", word(g, "K", "YOUTO"))
            assertEquals("$g", "toukyou", word(g, "T", "OUKYOU"))
            assertEquals("$g", "kayo", word(g, "K", "AYO")) // Y → O through N: N judged from Y's entry
            assertEquals("$g", "kau", word(g, "K", "AYU"))
            // てんき (E → N → K, a true straight line, through S as well): still a rest on N (design §5.1).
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
     * Y stays (judged from the corner at E, N's bend counts); アルテ改 judges Y (and S)
     * from where the path left N, so it is a straight pass and N stays: とれない. On the
     * docked keys with N drawn at its upper right the line clips S's core; judged from
     * N's entry point (N's bend counted at S, 18°) that S stayed: とれんさい.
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

    /** The debug log's entry events (N_ENTER / N_DROP, named when N was the only entry key) carry the key's letter. */
    @Test
    fun theDebugLogTellsNInAndOut() {
        for (g in both) {
            val kept = Word(g, "T").also { it.engine.observer = Events() }
            kept.path("ONA")
            val keptEvents = (kept.engine.observer as Events).kinds
            assertTrue("$g", (StrokeEventKind.N_ENTER to 'n') in keptEvents)
            assertFalse("$g", keptEvents.any { it.first == StrokeEventKind.N_DROP && it.second == 'n' })
            val crossed = Word(g, "U").also { it.engine.observer = Events() }
            crossed.path("T")
            val crossedEvents = (crossed.engine.observer as Events).kinds
            assertTrue("$g", (StrokeEventKind.N_ENTER to 'n') in crossedEvents)
            assertTrue("$g", (StrokeEventKind.N_DROP to 'n') in crossedEvents)
            // K → E: straight down the middle, through S and N.
            val down = Word(g, "K").also { it.engine.observer = Events() }
            down.path("E")
            val downEvents = (down.engine.observer as Events).kinds
            for (c in "sn") {
                assertTrue("$g $c", (StrokeEventKind.N_ENTER to c) in downEvents)
                assertTrue("$g $c", (StrokeEventKind.N_DROP to c) in downEvents)
            }
            // あろう: R entered and kept.
            val arou = Word(g, "A").also { it.engine.observer = Events() }
            arou.path("ROU")
            val arouEvents = (arou.engine.observer as Events).kinds
            assertTrue("$g", (StrokeEventKind.N_ENTER to 'r') in arouEvents)
            assertFalse("$g", (StrokeEventKind.N_DROP to 'r') in arouEvents)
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
        assertEquals("S素通り", StrokeAnalysis.eventTag(StrokeEventKind.N_DROP, 's', 0))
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
