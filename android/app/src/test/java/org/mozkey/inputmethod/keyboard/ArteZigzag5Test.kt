package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * アルテローマ字改3 (design new-layout §8.9, §8.10): アルテ改2 (ArteZigzagTest) with a fifth
 * row on top, 4 × 5 keys of the same size: X P H B on top, N M K D below, then アルテ改2's
 * three bottom rows. H B P x are keys of their own, N is on the left end of the second row
 * with x above it. The same synthetic paths as ArteZigzagTest (1 px = 1 dp, 3 dp gaps) on
 * a 350 dp row (side-docked 210 dp). K D and the three bottom rows are where アルテ改2 has
 * them (one row lower on the keyboard).
 */
class ArteZigzag5Test {

    private class Grid(val w: Float, val h: Float, val mode: KeyboardMode = KeyboardMode.KANA_ARTE_ZIGZAG5, gap: Float = 3f) {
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
        override fun toString() = "$mode ${w.toInt()}×${h.toInt()}"

        val left get() = cells.minOf { it.area.left }
        val top get() = cells.minOf { it.area.top }
        val right get() = cells.maxOf { it.area.right }
        val bottom get() = cells.maxOf { it.area.bottom }
    }

    /** A word stroke being drawn: straight lines in 2 px steps, 8 ms apart (as ArteZigzagTest). */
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

        fun path(labels: String): Word {
            for (c in labels) grid.cell(c.toString()).let { to(it.centerX, it.centerY) }
            return this
        }

        fun rest(ms: Long): Word {
            time += ms
            engine.tick(time)
            return this
        }

        fun release(afterMs: Long = 100): WordStrokeEngine.Result = engine.release(time + afterMs)
        fun up(afterMs: Long = 100): String = release(afterMs).romaji
    }

    /** A syllable stroke ([StrokeEngine]), as ArteZigzagTest's. */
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

    private fun unit(rowWidth: Float): Float =
        rowWidth / KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG5).rows[0].sumOf { it.weight.toDouble() }.toFloat()

    private val standard = Grid(unit(350f), 54f)
    private val docked = Grid(unit(210f), 54f)
    private val both = listOf(standard, docked)

    private val two = WordStrokeEngine.dwellUntil(2) + 20

    private fun word(g: Grid, key: String, path: String) = Word(g, key).path(path).up()

    private fun flickLetters(key: Key): List<Char?> =
        (Key.LEFT..Key.DOWN).map { (key.flicks.getOrNull(it)?.action as? KeyAction.MozcChar)?.code?.toChar() }

    // ------------------------------------------------------------ the layout

    @Test
    fun theKeysOfArteZigzag5() {
        assertEquals(
            listOf(
                listOf("X", "P", "H", "B"),
                listOf("N", "M", "K", "D"),
                listOf("Y", "T", "R", "S"),
                listOf("E", "G", "Z", "W"),
                listOf("A", "U", "I", "O"),
            ),
            ArteLayout.ZIGZAG5_KEYS.map { row -> row.map { it.label } },
        )
        // The three bottom rows are アルテ改2's own.
        for (r in 1..3) assertSame("row $r", ArteLayout.ZIGZAG_KEYS[r], ArteLayout.ZIGZAG5_KEYS[r + 1])
        val keys = ArteLayout.ZIGZAG5_KEYS.flatten()
        assertEquals(20, keys.size)
        assertEquals(20, keys.map { it.label }.toSet().size)
        for (key in keys) {
            assertEquals(key.label, KeyAction.MozcChar(key.label.lowercase()[0].code), key.action)
            val role = when (key.label) {
                "A", "I", "U", "E", "O" -> ArteRole.VOWEL
                "Y" -> ArteRole.Y
                else -> ArteRole.CONSONANT
            }
            assertEquals(key.label, role, key.arte)
            assertEquals(key.label, ArteLayout.ZIGZAG_KEY_WEIGHT, key.weight)
        }
        // No D rule: N on the left end of the second row is a corner (design §8.10.3).
        assertTrue(keys.none { it.arteEntry })
        assertTrue(standard.cells.none { it.entryRegisters })
    }

    @Test
    fun theFlicksOfArteZigzag5() {
        val keys = ArteLayout.ZIGZAG5_KEYS.flatten().associateBy { it.label }
        // The new keys, N and M have no flicks; V is X's left (on the edge: M is no longer),
        // D keeps B (right); M's and K's up flicks are gone (P and H are keys now).
        for (label in listOf("P", "N", "H", "B", "M", "K", "T", "R", "G", "Z", "W")) {
            assertTrue(label, keys.getValue(label).flicks.all { it == null })
        }
        assertEquals(listOf('v', null, null, null), flickLetters(keys.getValue("X")))
        assertEquals(listOf(null, null, 'b', null), flickLetters(keys.getValue("D")))
        // アルテ改2's rows as they were.
        assertEquals(listOf('f', null, null, null), flickLetters(keys.getValue("Y")))
        assertEquals(listOf(null, null, 'f', null), flickLetters(keys.getValue("E")))
        assertEquals(listOf('x', null, null, null), flickLetters(keys.getValue("A")))
        assertEquals(listOf(null, null, '-', null), flickLetters(keys.getValue("O")))
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), keys.getValue("S").flicks[Key.UP]!!.action)
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), standard.cell("S").upSwitch)
        // Every letter of the romaji a word needs is on a key or a flick; h b p x on keys.
        val labels = keys.values.map { it.label.lowercase()[0] }
        for (c in "aiueokstnhmyrwgzdbpx") assertTrue("$c", c in labels)
        val letters = labels + keys.values.flatMap { flickLetters(it) }.filterNotNull()
        for (c in "aiueokstnhmyrwgzdbpfvx") assertTrue("$c", c in letters)
    }

    @Test
    fun theKeyboardOfArteZigzag5() {
        val zigzag = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG)
        val five = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG5)
        assertTrue(KeyboardMode.KANA_ARTE_ZIGZAG5.isKana)
        assertFalse(KeyboardMode.KANA_ARTE_ZIGZAG5.isAlphabet)
        assertEquals(20, five.rows.flatten().count { it.arte != null })
        // Keys of the same size, one row more: KeyboardView measures rows × row height, so the
        // keyboard is 5 × 54 = 270 dp where アルテ改2's is 216 dp.
        assertEquals(zigzag.rowHeightDp, five.rowHeightDp)
        assertEquals(54f, five.rowHeightDp)
        assertEquals(zigzag.rows.size + 1, five.rows.size)
        // The function columns: アルテ改2's counted from the bottom, 🌐 and ⌫ on the top row,
        // and between them 123 (the 10-key) and a second ⌫.
        val fnLabels = five.rows.map { row -> row.filter { it.functional }.map { it.label } }
        val zigzagLabels = zigzag.rows.map { row -> row.filter { it.functional }.map { it.label } }
        assertEquals(zigzagLabels[0], fnLabels[0])
        assertEquals(listOf(ArteLayout.NUMBER_SWITCH_LABEL, KeyboardLayouts.LABEL_BACKSPACE), fnLabels[1])
        assertEquals(zigzagLabels.drop(1), fnLabels.drop(2))
        val number = five.rows[1].first()
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), number.action)
        assertFalse(number.repeatable)
        val backspaces = five.rows.flatten().filter { it.action == KeyAction.Function(FunctionKey.BACKSPACE) }
        assertEquals(2, backspaces.size)
        assertTrue(backspaces.all { it.repeatable && it.functional })
        for (switchKey in listOf(true, false)) {
            val l = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG5, switchKey)
            assertEquals(List(5) { 6 }, l.rows.map { it.size })
            for (row in l.rows) {
                assertEquals(4.6, row.sumOf { it.weight.toDouble() }, 1e-6)
                assertTrue(row.first().functional && row.last().functional)
                assertTrue(row.filter { it.functional }.all { it.weight == ArteLayout.ZIGZAG_FUNCTION_WEIGHT })
            }
        }
        // アルテ's trim flick, with or without the turn flick.
        assertNotNull(five.trim)
        assertEquals(ArteLayout.TRIM_ACTION, five.trim!!.action)
        assertTrue(five.trimActive(turnFlickEnabled = false))
        assertTrue(five.trimActive(turnFlickEnabled = true))
        // The cells as KeyboardView places them: as wide as アルテ改2's, 54 dp rows.
        assertEquals(350f / 4.6f, standard.w, 1e-3f)
        assertEquals(54.065f, standard.cell("K").width, 1e-3f)
        assertEquals(31.239f, docked.cell("K").width, 1e-3f)
        assertEquals(62.370f, standard.cell("X").area.left, 1e-3f)
        assertEquals(287.630f, standard.cell("O").area.right, 1e-3f)
        assertEquals(1.5f, standard.cell("X").area.top, 1e-3f)
        assertEquals(54f + 1.5f, standard.cell("N").area.top, 1e-3f)
        assertEquals(62.370f, standard.cell("N").area.left, 1e-3f)
        assertEquals(54f + 1.5f, standard.cell("K").area.top, 1e-3f)
        assertEquals(270f - 1.5f, standard.cell("A").area.bottom, 1e-3f)
    }

    /** アルテ改2 keeps its 4 × 4 keys and flicks (P on M's up, H on K's up). */
    @Test
    fun arteZigzagIsUnchanged() {
        val zigzag = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG)
        assertEquals(4, zigzag.rows.size)
        assertEquals(16, zigzag.rows.flatten().count { it.arte != null })
        val keys = ArteLayout.ZIGZAG_KEYS.flatten().associateBy { it.label }
        assertEquals(listOf('v', 'p', null, null), flickLetters(keys.getValue("M")))
        assertEquals(listOf(null, 'h', null, null), flickLetters(keys.getValue("K")))
        assertEquals(listOf("M", "N", "K", "D"), ArteLayout.ZIGZAG_KEYS[0].map { it.label })
    }

    // ------------------------------------------------------------ taps, flicks, syllables

    @Test
    fun taps() {
        for (g in both) {
            for (label in listOf("P", "H", "B", "X", "K", "M", "D")) {
                assertEquals("$g $label", label.lowercase(), Word(g, label).by(3f, 3f).up())
            }
            assertEquals("$g", "va", Word(g, "X").by(-30f, 0f).path("A").up())
            assertEquals("$g", "ba", Word(g, "D").by(30f, 0f).path("A").up())
            assertEquals("$g", "x", Word(g, "A").by(-30f, 0f).up())
            assertEquals("$g", "fa", Word(g, "Y").by(-30f, 0f).path("A").up())
        }
    }

    @Test
    fun syllableStrokes() {
        for (g in both) {
            assertEquals("$g", "ha", Syllable(g, "H").toCell("A").up())
            assertEquals("$g", "hi", Syllable(g, "H").toCell("I").up())
            assertEquals("$g", "bo", Syllable(g, "B").toCell("O").up())
            assertEquals("$g", "ki", Syllable(g, "K").toCell("I").up())
            assertEquals("$g", "kya", Syllable(g, "K").toCell("Y").toCell("A").up())
            assertEquals("$g", "mo", Syllable(g, "M").toCell("O").up())
            assertEquals("$g", "sya", Syllable(g, "S").toCell("Y").toCell("A").up())
        }
    }

    // ------------------------------------------------------------ words

    /** は・ば・ぱ行 and ぁ are keys: a corner like any other, no spill. */
    @Test
    fun hBPXAreKeys() {
        val words = listOf(
            Triple("H", "A", "ha"),
            Triple("H", "I", "hi"), // straight down through K, R, Z
            Triple("H", "ANA", "hana"),
            Triple("H", "ITO", "hito"),
            Triple("B", "A", "ba"),
            Triple("B", "O", "bo"), // straight down through D, S, W
            Triple("B", "OKU", "boku"),
            Triple("P", "A", "pa"),
            Triple("P", "OKA", "poka"),
            Triple("X", "A", "xa"), // straight down through N, Y, E
        )
        for (g in both) {
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
            assertEquals("$g", "はな", RomajiComposer.compose(word(g, "H", "ANA")))
            assertEquals("$g", "ぁ", RomajiComposer.compose(word(g, "X", "A")))
        }
    }

    /**
     * ん before a consonant: N (second row, left end) is a corner and so is the key after it,
     * above (しんぱい, ぜんぶ) or to the right / below (げんき, ぎんこう, うんめい, かんそう;
     * with N on the top row N → K → I bent too little and K dropped, design §8.10.2).
     */
    @Test
    fun nBeforeAConsonant() {
        val words = listOf(
            Triple("S", "INPAI", "sinpai"),
            Triple("Z", "ENBU", "zenbu"),
            Triple("G", "ENKI", "genki"),
            Triple("G", "INKOU", "ginkou"),
            Triple("T", "ENKI", "tenki"),
            Triple("U", "NMEI", "unmei"),
            Triple("K", "ANSOU", "kansou"),
            Triple("S", "ANMA", "sanma"),
            Triple("K", "INMU", "kinmu"),
            Triple("H", "ANBAI", "hanbai"),
        )
        for (g in both) {
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
            assertEquals("$g", "しんぱい", RomajiComposer.compose(word(g, "S", "INPAI")))
            assertEquals("$g", "げんき", RomajiComposer.compose(word(g, "G", "ENKI")))
        }
    }

    /** A → N → P bends little (さんぽ): a rest on N makes P a corner (nn is still one ん). */
    @Test
    fun aRestOnNBeforeP() {
        for (g in both) {
            val sanpo = Word(g, "S").path("AN").rest(two).path("PO").up()
            assertEquals("$g", "sannpo", sanpo)
            assertEquals("$g", "さんぽ", RomajiComposer.compose(sanpo))
        }
    }

    /** N on the second row: となり・とれない, a rest on N counts on. */
    @Test
    fun wordsWithN() {
        for (g in both) {
            assertEquals("$g", "tonari", word(g, "T", "ONARI"))
            assertEquals("$g", "torenai", word(g, "T", "ORENAI"))
            assertEquals("$g", "kana", word(g, "K", "ANA"))
            assertEquals("$g", "kann", word(g, "K", "AN"))
            assertEquals("$g", "anata", word(g, "A", "NATA"))
            assertEquals("$g", "kensa", word(g, "K", "ENSA"))
            val kinen = Word(g, "K").path("IN").rest(two).path("EN").up()
            assertEquals("$g", "kinnenn", kinen)
        }
    }

    /** Everyday words, as on アルテ改2 (M one key to the right of where アルテ改2 has N). */
    @Test
    fun wordsAsOnArteZigzag() {
        val words = listOf(
            Triple("K", "YOU", "kyou"),
            Triple("K", "YOUTO", "kyouto"),
            Triple("T", "OUKYOU", "toukyou"),
            Triple("K", "AMI", "kami"),
            Triple("T", "EGAMI", "tegami"),
            Triple("K", "IMOTI", "kimoti"),
            Triple("K", "AZE", "kaze"),
            Triple("E", "IGA", "eiga"),
            Triple("Z", "YA", "zya"),
            Triple("W", "ATASI", "watasi"),
            Triple("S", "AKURA", "sakura"),
            Triple("D", "ARE", "dare"),
        )
        for (g in both) {
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
        }
    }

    // ------------------------------------------------------------ はみ出し (W2)

    /** The spill letters left: V on X's left, B on D's right, x on A's left, ー on O's right, F on Y's left. */
    @Test
    fun theSpillLettersOfArteZigzag5() {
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
            val r = Key.RIGHT
            assertEquals(
                "$g",
                mapOf("X$l" to 'v', "D$r" to 'b', "A$l" to 'x', "O$r" to '-', "Y$l" to 'f'),
                found,
            )
        }
    }
}
