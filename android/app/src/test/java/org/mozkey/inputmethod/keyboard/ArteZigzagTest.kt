package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * アルテローマ字改2 (design new-layout §8.7 "g44p2", §8.8): 4 × 4 keys, the vowels A U I O
 * along the bottom and E above A, G Z M keys of their own, P V (M up / left), H (K up),
 * B (D right), x (A left), ー (O right) and F (Y left) out of the keys, F also the only loop (E right).
 * The same synthetic paths as ArteKaiTest (1 px = 1 dp, the default flick threshold, the
 * keys placed as KeyboardView does with 3 dp gaps) on a 350 dp row (side-docked 210 dp):
 * the function keys weigh [ArteLayout.ZIGZAG_FUNCTION_WEIGHT] (0.8), so a row weighs 4.6,
 * the function keys are 60.9 dp wide and the keys 57.1 × 54 (side-docked 36.5 dp and
 * 34.2 × 54). [narrow] keeps the former side-docked size (31.5 dp keys) for the narrow-key
 * checks. The checks on アルテ / アルテ改 show those layouts are unchanged.
 */
class ArteZigzagTest {

    private class Grid(val w: Float, val h: Float, val mode: KeyboardMode = KeyboardMode.KANA_ARTE_ZIGZAG, gap: Float = 3f) {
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

    /** A word stroke being drawn: straight lines in 2 px steps, 8 ms apart (as WordStrokeEngineTest). */
    private class Word(val grid: Grid, key: String) {
        val engine: WordStrokeEngine
        var x: Float
        var y: Float
        var time = 1000L

        /** Fed every point as KeyboardView does (the debug log), when set. */
        var recorder: StrokeRecorder? = null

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
                val px = sx + (tx - sx) * i / steps
                val py = sy + (ty - sy) * i / steps
                recorder?.point(px, py, time)
                engine.move(px, py, time)
            }
            x = tx
            y = ty
            return this
        }

        fun by(dx: Float, dy: Float) = to(x + dx, y + dy)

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

        /** Out of the keys from the middle of [label] toward [side], [depth] × the unit width (アルテ's key) past their edge (W2). */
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

        /** A loop (W3) round the middle of [label], as ArteKaiTest.loopIn. */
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

        fun release(afterMs: Long = 100): WordStrokeEngine.Result = engine.release(time + afterMs)
        fun up(afterMs: Long = 100): String = release(afterMs).romaji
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
        fun release(): StrokeEngine.Result = engine.release(time + 100)
        fun up(): String = release().romaji
    }

    /** The unit width KeyboardView gives a row of [rowWidth] dp (all アルテ改2 rows weigh the same). */
    private fun unit(rowWidth: Float): Float =
        rowWidth / KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG).rows[0].sumOf { it.weight.toDouble() }.toFloat()

    private val standard = Grid(unit(350f), 54f)
    private val docked = Grid(unit(210f), 54f)

    /** Keys of 31.5 dp (28.5 dp cells, less the gaps), as side-docked before the function keys slimmed. */
    private val narrow = Grid(42f, 54f)
    private val both = listOf(standard, docked)

    private val two = WordStrokeEngine.dwellUntil(2) + 20

    private fun word(g: Grid, key: String, path: String) = Word(g, key).path(path).up()

    private fun flickLetters(key: Key): List<Char?> =
        (Key.LEFT..Key.DOWN).map { (key.flicks.getOrNull(it)?.action as? KeyAction.MozcChar)?.code?.toChar() }

    // ------------------------------------------------------------ the layout

    @Test
    fun theKeysOfArteZigzag() {
        assertEquals(
            listOf(listOf("M", "N", "K", "D"), listOf("Y", "T", "R", "S"), listOf("E", "G", "Z", "W"), listOf("A", "U", "I", "O")),
            ArteLayout.ZIGZAG_KEYS.map { row -> row.map { it.label } },
        )
        val keys = ArteLayout.ZIGZAG_KEYS.flatten()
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
        // No D rule (design §8.6: N is never crossed straight on this layout).
        assertTrue(keys.none { it.arteEntry })
        assertTrue(standard.cells.none { it.entryRegisters })
    }

    @Test
    fun theFlicksOfArteZigzag() {
        val keys = ArteLayout.ZIGZAG_KEYS.flatten().associateBy { it.label }
        // left, up, right, down: the letters (MozcChar a-z and the symbols sent through the table)
        assertEquals(listOf('v', 'p', null, null), flickLetters(keys.getValue("M")))
        assertEquals(listOf(null, 'h', null, null), flickLetters(keys.getValue("K")))
        assertEquals(listOf(null, null, 'b', null), flickLetters(keys.getValue("D")))
        assertEquals(listOf(null, null, 'f', null), flickLetters(keys.getValue("E")))
        assertEquals(listOf('f', null, null, null), flickLetters(keys.getValue("Y")))
        assertEquals(listOf('x', null, null, null), flickLetters(keys.getValue("A")))
        assertEquals(listOf(null, null, null, ','), flickLetters(keys.getValue("U")))
        assertEquals(listOf(null, null, null, '.'), flickLetters(keys.getValue("I")))
        assertEquals(listOf(null, null, '-', null), flickLetters(keys.getValue("O")))
        for (label in listOf("N", "T", "R", "G", "Z", "W")) {
            assertTrue(label, keys.getValue(label).flicks.all { it == null })
        }
        assertEquals(listOf("V", "P"), listOf(keys.getValue("M").flicks[Key.LEFT]!!.label, keys.getValue("M").flicks[Key.UP]!!.label))
        assertEquals("H", keys.getValue("K").flicks[Key.UP]!!.label)
        assertEquals("B", keys.getValue("D").flicks[Key.RIGHT]!!.label)
        assertEquals("F", keys.getValue("E").flicks[Key.RIGHT]!!.label)
        assertEquals("F", keys.getValue("Y").flicks[Key.LEFT]!!.label)
        assertEquals("X", keys.getValue("A").flicks[Key.LEFT]!!.label)
        // The symbols typed as is.
        assertEquals(KeyAction.MozcAsIs("〜"), keys.getValue("E").flicks[Key.LEFT]!!.action)
        assertEquals(KeyAction.MozcAsIs("？"), keys.getValue("A").flicks[Key.DOWN]!!.action)
        assertEquals(KeyAction.MozcAsIs("！"), keys.getValue("O").flicks[Key.DOWN]!!.action)
        // S's up flick (toward D) is the 10-key, as on アルテ.
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), keys.getValue("S").flicks[Key.UP]!!.action)
        assertEquals(KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER), standard.cell("S").upSwitch)
        // The cells: E's F is its stroke consonant, the symbols are plain flicks.
        assertEquals(listOf(null, null, 'f', null), standard.cell("E").flicks)
        // Y keeps its role (a target after a consonant) with F as its stroke consonant.
        assertEquals(listOf('f', null, null, null), standard.cell("Y").flicks)
        assertEquals(ArteRole.Y, standard.cell("Y").role)
        assertEquals(KeyAction.MozcChar('-'.code), standard.cell("O").plain[Key.RIGHT])
        assertEquals(KeyAction.MozcChar('.'.code), standard.cell("I").plain[Key.DOWN])
        // Every letter of the romaji a word needs is on a key or a flick (no L, Q, C, J).
        val letters = keys.values.map { it.label.lowercase()[0] } + keys.values.flatMap { flickLetters(it) }.filterNotNull()
        for (c in "aiueokstnhmyrwgzdbpfvx") assertTrue("$c", c in letters)
    }

    @Test
    fun theKeyboardOfArteZigzag() {
        val zigzag = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG)
        val arte = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE)
        assertTrue(KeyboardMode.KANA_ARTE_ZIGZAG.isKana)
        assertFalse(KeyboardMode.KANA_ARTE_ZIGZAG.isAlphabet)
        assertEquals(16, zigzag.rows.flatten().count { it.arte != null })
        // The same function key columns and height as アルテ, the columns slimmer (0.8 for 1):
        // the four keys take the width of three, so a row weighs 4.6 where アルテ's weighs 5.
        assertEquals(0.8f, ArteLayout.ZIGZAG_FUNCTION_WEIGHT)
        assertEquals(arte.rowHeightDp, zigzag.rowHeightDp)
        assertEquals(arte.rows.size, zigzag.rows.size)
        assertEquals(
            arte.rows.map { row -> row.filter { it.functional }.map { it.label } },
            zigzag.rows.map { row -> row.filter { it.functional }.map { it.label } },
        )
        for ((a, z) in arte.rows.zip(zigzag.rows)) {
            assertTrue(a.filter { it.functional }.all { it.weight == 1f })
            assertTrue(z.filter { it.functional }.all { it.weight == ArteLayout.ZIGZAG_FUNCTION_WEIGHT })
            assertEquals(5.0, a.sumOf { it.weight.toDouble() }, 1e-6)
            assertEquals(4.6, z.sumOf { it.weight.toDouble() }, 1e-6)
            assertTrue(z.first().functional && z.last().functional)
        }
        // アルテ's trim flick, with or without the turn flick.
        assertNotNull(zigzag.trim)
        assertEquals(ArteLayout.TRIM_ACTION, zigzag.trim!!.action)
        assertTrue(zigzag.trimActive(turnFlickEnabled = false))
        assertTrue(zigzag.trimActive(turnFlickEnabled = true))
        for (switchKey in listOf(true, false)) {
            val l = KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE_ZIGZAG, switchKey)
            assertEquals(arte.rows.map { it.size + 1 }, l.rows.map { it.size })
            for (row in l.rows) assertEquals(4.6, row.sumOf { it.weight.toDouble() }, 1e-6)
        }
        // The cells as KeyboardView places them on 350 dp: 57.07 dp keys behind 60.87 dp
        // function keys (side-docked on 210 dp: 34.24 / 36.52 dp), less the gaps.
        assertEquals(350f / 4.6f, standard.w, 1e-3f)
        assertEquals(54.065f, standard.cell("K").width, 1e-3f)
        assertEquals(31.239f, docked.cell("K").width, 1e-3f)
        assertEquals(62.370f, standard.cell("M").area.left, 1e-3f)
        assertEquals(287.630f, standard.cell("O").area.right, 1e-3f)
        assertEquals(350f - 1.5f - standard.cell("O").area.right, standard.cell("M").area.left - 1.5f, 1e-3f)
    }

    /** アルテ and アルテ改 keep their 12 keys of weight 1, and none of their vowel keys has an inward letter flick. */
    @Test
    fun theOtherArteLayoutsAreUnchanged() {
        for (mode in listOf(KeyboardMode.KANA_ARTE, KeyboardMode.KANA_ARTE_KAI)) {
            val layout = KeyboardLayouts.forMode(mode)
            assertEquals(mode.name, 12, layout.rows.flatten().count { it.arte != null })
            assertTrue(mode.name, layout.rows.flatten().filter { it.arte != null }.all { it.weight == 1f })
            assertTrue(mode.name, layout.rows.flatten().filter { it.functional }.all { it.weight == 1f })
            for (w in listOf(70f, 42f)) {
                val g = Grid(w, 54f, mode)
                for (c in g.cells.filter { it.role == ArteRole.VOWEL }) {
                    for (side in Key.LEFT..Key.DOWN) {
                        if (c.flicks[side] == null) continue
                        val d = Dir8.ofFlick(side)
                        val tx = c.centerX + d.dx * c.width
                        val ty = c.centerY + d.dy * c.height
                        assertTrue("$g ${c.letter} $side", g.cells.none { it.area.inset(tx, ty) >= 0f })
                    }
                }
            }
        }
        assertEquals(3, ArteLayout.KEYS[0].size)
        assertEquals(3, ArteLayout.KAI_KEYS[0].size)
    }

    // ------------------------------------------------------------ taps, flicks, the first letter

    @Test
    fun theFirstLettersFlicks() {
        for (g in both) {
            assertEquals("$g", "k", Word(g, "K").by(5f, -4f).up())
            assertEquals("$g", "h", Word(g, "K").by(0f, -30f).up())
            assertEquals("$g", "ha", Word(g, "K").by(0f, -60f).path("A").up())
            assertEquals("$g", "p", Word(g, "M").by(0f, -30f).up())
            assertEquals("$g", "pa", Word(g, "M").by(0f, -60f).path("A").up())
            assertEquals("$g", "va", Word(g, "M").by(-30f, 0f).path("A").up())
            assertEquals("$g", "b", Word(g, "D").by(30f, 0f).up())
            assertEquals("$g", "ba", Word(g, "D").by(30f, 0f).path("A").up())
            assertEquals("$g", "x", Word(g, "A").by(-30f, 0f).up())
            assertEquals("$g", "f", Word(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "fa", Word(g, "Y").by(-30f, 0f).path("A").up())
            assertEquals("$g", "y", Word(g, "Y").by(3f, 3f).up())
            assertEquals("$g", "g", Word(g, "G").by(3f, 3f).up())
            assertEquals("$g", "e", Word(g, "E").by(5f, -4f).up())
        }
    }

    /**
     * On keys 28.5 dp wide ([narrow]: side-docked before the function keys slimmed, or a
     * narrower screen) the hold edge (14.25 + 3 dp) lies inside the tap zone (18 dp). A slow
     * flick with a point between the two (17.6 dp) still latches the sideways letters
     * (M → V, D → B, A → x), and a release there is still the tap.
     */
    @Test
    fun aSlowSidewaysFlickOnTheNarrowKeysLatches() {
        assertTrue(narrow.cell("M").width / 2 + 3f < 17.6f)
        for (g in both + narrow) {
            assertEquals("$g", "va", Word(g, "M").by(-17.6f, 0f).by(-12.4f, 0f).path("A").up())
            assertEquals("$g", "v", Word(g, "M").by(-17.6f, 0f).by(-12.4f, 0f).up())
            assertEquals("$g", "ba", Word(g, "D").by(17.6f, 0f).by(12.4f, 0f).path("A").up())
            assertEquals("$g", "b", Word(g, "D").by(17.6f, 0f).by(12.4f, 0f).up())
            assertEquals("$g", "x", Word(g, "A").by(-17.6f, 0f).by(-12.4f, 0f).up())
            assertEquals("$g", "fa", Word(g, "Y").by(-17.6f, 0f).by(-12.4f, 0f).path("A").up())
            // 0.5 dp steps through the gap, as a slow finger.
            assertEquals("$g", "va", Word(g, "M").to(g.cell("M").centerX - 30f, g.cell("M").centerY, step = 0.5f).path("A").up())
            assertEquals("$g", "ba", Word(g, "D").to(g.cell("D").centerX + 30f, g.cell("D").centerY, step = 0.5f).path("A").up())
            // Back from the gap without leaving the tap zone: the tap.
            assertEquals("$g", "m", Word(g, "M").by(-17.6f, 0f).up())
            assertEquals("$g", "d", Word(g, "D").by(17.6f, 0f).up())
        }
    }

    /**
     * E's F faces G (an inward flick): in a word E → right is the way to G (えがお), never
     * the F latch; F is E's loop (below). The syllable strokes latch it as before.
     */
    @Test
    fun eRightIsNoLatchInAWord() {
        for (g in both) {
            assertEquals("$g", "e", Word(g, "E").by(30f, 0f).up())
            assertEquals("$g", "egao", Word(g, "E").by(10f, 0f).path("GAO").up())
            assertEquals("$g", "egao", word(g, "E", "GAO"))
            assertEquals("$g", "fa", Syllable(g, "E").by(25f, 0f).toCell("A").up())
        }
    }

    /** The vowel keys' symbols point down out of the keys (and left from E): plain flicks. No vowel's flick points at another vowel. */
    @Test
    fun theVowelKeysSymbols() {
        for (g in both) {
            assertEquals("$g", KeyAction.MozcAsIs("？"), Word(g, "A").by(0f, 30f).release().action)
            assertEquals("$g", KeyAction.MozcChar(','.code), Word(g, "U").by(0f, 30f).release().action)
            assertEquals("$g", KeyAction.MozcChar('.'.code), Word(g, "I").by(0f, 30f).release().action)
            assertEquals("$g", KeyAction.MozcAsIs("！"), Word(g, "O").by(0f, 30f).release().action)
            assertEquals("$g", KeyAction.MozcChar('-'.code), Word(g, "O").by(30f, 0f).release().action)
            assertEquals("$g", KeyAction.MozcAsIs("〜"), Word(g, "E").by(-30f, 0f).release().action)
            // Sideways along the bottom row is a word (あう, あい, うい …).
            for ((key, path) in listOf("A" to "U", "A" to "I", "U" to "I", "O" to "I", "I" to "A", "A" to "O")) {
                assertEquals("$g $key$path", (key + path).lowercase(), word(g, key, path))
            }
        }
    }

    @Test
    fun syllableStrokes() {
        for (g in both) {
            assertEquals("$g", "ga", Syllable(g, "G").toCell("A").up())
            assertEquals("$g", "za", Syllable(g, "Z").toCell("A").up())
            assertEquals("$g", "mo", Syllable(g, "M").toCell("O").up())
            assertEquals("$g", "ki", Syllable(g, "K").toCell("I").up())
            assertEquals("$g", "kya", Syllable(g, "K").toCell("Y").toCell("A").up())
            assertEquals("$g", "ha", Syllable(g, "K").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "pa", Syllable(g, "M").by(0f, -25f).toCell("A").up())
            assertEquals("$g", "va", Syllable(g, "M").by(-25f, 0f).toCell("A").up())
            assertEquals("$g", "bo", Syllable(g, "D").by(25f, 0f).toCell("O").up())
            assertEquals("$g", "fa", Syllable(g, "E").by(25f, 0f).toCell("A").up())
            assertEquals("$g", "k", Syllable(g, "K").by(3f, 3f).up())
            // F on Y → left too; Y's や行 and ky as before.
            for (v in "AIUEO") {
                assertEquals("$g F→$v", "f${v.lowercaseChar()}", Syllable(g, "Y").by(-25f, 0f).toCell(v.toString()).up())
            }
            assertEquals("$g", "f", Syllable(g, "Y").by(-30f, 0f).up())
            assertEquals("$g", "ふぁ", RomajiComposer.compose(Syllable(g, "Y").by(-25f, 0f).toCell("A").up()))
            assertEquals("$g", "ya", Syllable(g, "Y").toCell("A").up())
            assertEquals("$g", "yu", Syllable(g, "Y").toCell("U").up())
            assertEquals("$g", "yo", Syllable(g, "Y").toCell("O").up())
            assertEquals("$g", "sya", Syllable(g, "S").toCell("Y").toCell("A").up())
        }
    }

    /** S → up (toward D): the 10-key, in both stroke modes, as アルテ's S → K. */
    @Test
    fun sUpIsTheTenKey() {
        val switch = KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER)
        for (g in both) {
            assertEquals("$g", switch, Word(g, "S").by(0f, -30f).release().action)
            assertEquals("$g", switch, Syllable(g, "S").by(0f, -30f).release().action)
            // A stroke from S is a stroke.
            assertEquals("$g", "sa", word(g, "S", "A"))
            assertEquals("$g", "sa", Syllable(g, "S").toCell("A").up())
        }
    }

    // ------------------------------------------------------------ the words of the design (§0, §8)

    /** となり・とれない: N at the top is always a corner, no D rule needed; off the middles too. */
    @Test
    fun tonariAndTorenai() {
        val offsets = listOf(-0.2f, 0f, 0.2f)
        for (g in both) {
            assertEquals("$g", "tonari", word(g, "T", "ONARI"))
            assertEquals("$g", "torenai", word(g, "T", "ORENAI"))
            assertEquals("$g", "となり", RomajiComposer.compose(word(g, "T", "ONARI")))
            assertEquals("$g", "とれない", RomajiComposer.compose(word(g, "T", "ORENAI")))
            for (nx in offsets) for (ny in offsets) for (ax in offsets) for (ay in offsets) {
                val m = "$g N($nx,$ny) A($ax,$ay)"
                assertEquals(m, "tonari", Word(g, "T").path("O").via("N", nx, ny).via("A", ax, ay).path("RI").up())
                assertEquals(m, "torenai", Word(g, "T").path("ORE").via("N", nx, ny).via("A", ax, ay).path("I").up())
            }
        }
    }

    /** てんき: no straight line through N any more (E → N → K turns at N), so no rest is needed. */
    @Test
    fun tenkiWithoutARest() {
        for (g in both) {
            assertEquals("$g", "tenki", word(g, "T", "ENKI"))
            assertEquals("$g", "てんき", RomajiComposer.compose(word(g, "T", "ENKI")))
            for (nx in listOf(-0.2f, 0f, 0.2f)) for (ny in listOf(-0.2f, 0f)) {
                assertEquals("$g N($nx,$ny)", "tenki", Word(g, "T").path("E").via("N", nx, ny).path("KI").up())
            }
            // A rest on N still counts on (ん before a vowel = 2).
            val kinen = Word(g, "K").path("IN").rest(two).path("EN").up()
            assertEquals("$g", "kinnenn", kinen)
            assertEquals("$g", "きんえん", RomajiComposer.compose(kinen))
        }
    }

    /** が・ざ・ま行: G Z M are keys, a corner like any other (no loop, no spill). */
    @Test
    fun gZMAreKeys() {
        val words = listOf(
            Triple("G", "A", "ga"),
            Triple("E", "IGA", "eiga"), // えいが
            Triple("Z", "A", "za"),
            Triple("K", "AZE", "kaze"), // かぜ
            Triple("M", "A", "ma"),
            Triple("M", "I", "mi"),
            Triple("M", "U", "mu"), // M → U crosses Y's core: dropped (straight)
            Triple("M", "E", "me"), // straight down through Y
            Triple("M", "O", "mo"),
            Triple("K", "AMI", "kami"), // かみ: A → M straight up through E and Y
            Triple("T", "EGAMI", "tegami"),
            Triple("K", "IMOTI", "kimoti"), // きもち
        )
        for (g in both) {
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
            assertEquals("$g", "えいが", RomajiComposer.compose(word(g, "E", "IGA")))
            assertEquals("$g", "きもち", RomajiComposer.compose(word(g, "K", "IMOTI")))
        }
    }

    @Test
    fun kimotiOffTheMiddles() {
        val offsets = listOf(-0.2f, 0f, 0.2f)
        for (g in both) {
            for (ix in offsets) for (iy in offsets) for (mx in offsets) for (my in offsets) {
                val m = "$g I($ix,$iy) M($mx,$my)"
                assertEquals(m, "kimoti", Word(g, "K").via("I", ix, iy).via("M", mx, my).path("OTI").up())
            }
        }
    }

    /** じゃ: Z → Y → A (Y registered on entry, kept by the turn), at the start and in a word. */
    @Test
    fun zyaThroughY() {
        for (g in both) {
            assertEquals("$g", "zya", word(g, "Z", "YA"))
            assertEquals("$g", "じゃ", RomajiComposer.compose(word(g, "Z", "YA")))
            assertEquals("$g", "kazya", word(g, "K", "AZYA"))
            assertEquals("$g", "ninzya", word(g, "N", "INZYA")) // にんじゃ
            assertEquals("$g", "にんじゃ", RomajiComposer.compose(word(g, "N", "INZYA")))
            assertEquals("$g", "sya", word(g, "S", "YA"))
            assertEquals("$g", "tya", word(g, "T", "YA"))
        }
    }

    /** Words as on アルテ: Y, N, straight passes and rests. */
    @Test
    fun wordsAsOnArte() {
        val words = listOf(
            Triple("K", "YOU", "kyou"),
            Triple("K", "YOUTO", "kyouto"),
            Triple("T", "OUKYOU", "toukyou"),
            Triple("S", "ONO", "sono"),
            Triple("K", "ANA", "kana"),
            Triple("K", "AN", "kann"),
            Triple("A", "NATA", "anata"),
            Triple("O", "NA", "ona"),
            Triple("A", "NO", "ano"),
            Triple("I", "KENAI", "ikenai"),
            Triple("O", "KONAU", "okonau"),
            Triple("K", "OTONA", "kotona"),
            Triple("K", "ENSA", "kensa"),
            Triple("K", "I", "ki"), // straight down through R, Z
            Triple("K", "O", "ko"),
            Triple("U", "TO", "uto"),
            Triple("Y", "O", "yo"),
            Triple("K", "AYO", "kayo"),
            Triple("W", "ATASI", "watasi"),
            Triple("S", "AKURA", "sakura"),
            Triple("Y", "AMA", "yama"),
            Triple("D", "ARE", "dare"),
        )
        for (g in both) {
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
            assertEquals("$g", "kyuu", Word(g, "K").path("YU").rest(two).up())
        }
    }

    // ------------------------------------------------------------ はみ出し (W2)

    /** The spill letters: P V on M's top / left, H on K's top, B on D's right, x on A's left, ー on O's right, F on Y's left. */
    @Test
    fun theSpillLettersOfArteZigzag() {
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
                mapOf("M$l" to 'v', "M$u" to 'p', "K$u" to 'h', "D$r" to 'b', "A$l" to 'x', "O$r" to '-', "Y$l" to 'f'),
                found,
            )
        }
    }

    @Test
    fun spillsInAWord() {
        // start, through, spilled from, side, then, result
        val cases = listOf(
            listOf("A", "K", "K", Key.UP, "A", "aha"),
            listOf("T", "AK", "K", Key.UP, "I", "tahi"),
            listOf("A", "M", "M", Key.UP, "A", "apa"),
            listOf("T", "OM", "M", Key.UP, "O", "topo"),
            listOf("A", "M", "M", Key.LEFT, "A", "ava"),
            listOf("R", "AM", "M", Key.LEFT, "I", "ravi"),
            listOf("O", "D", "D", Key.RIGHT, "O", "obo"),
            listOf("S", "OD", "D", Key.RIGHT, "I", "sobi"),
            listOf("K", "O", "O", Key.RIGHT, "O", "ko-"), // こー
            listOf("K", "A", "A", Key.LEFT, "A", "kaxa"), // かぁ: A's x keeps the vowel
            listOf("K", "AY", "Y", Key.LEFT, "E", "kafe"), // かふぇ: Y turned on is replaced by F
            listOf("O", "Y", "Y", Key.LEFT, "URO", "ofuro"), // おふろ
        )
        for (g in both) {
            for (depth in listOf(0.35f, 0.4f, 0.45f)) {
                for (c in cases) {
                    val w = Word(g, c[0] as String).path(c[1] as String).out(c[2] as String, c[3] as Int, depth)
                    assertEquals("$g $depth $c", c[5], w.path(c[4] as String).up())
                }
            }
            assertEquals("$g", "たひ", RomajiComposer.compose(Word(g, "T").path("AK").out("K", Key.UP).path("I").up()))
            assertEquals("$g", "こー", RomajiComposer.compose(Word(g, "K").path("O").out("O", Key.RIGHT).path("O").up()))
        }
    }

    /**
     * F on Y → left (the owner could not type it with E's loop alone, 2026-12-30): ふぁ at
     * the start (Y flicked left), そふぁ in a word (Y, out left and back, → A), and the
     * strokes through Y (や行, ky, sy, ty, ry, zy) as before.
     */
    @Test
    fun fOnYLeft() {
        for (g in both) {
            val fairu = Word(g, "Y").by(-30f, 0f).path("AIRU").up()
            assertEquals("$g", "fairu", fairu)
            assertEquals("$g", "ふぁいる", RomajiComposer.compose(fairu))
            for (depth in listOf(0.35f, 0.4f, 0.45f)) {
                val sofa = Word(g, "S").path("OY").out("Y", Key.LEFT, depth).path("A").up()
                assertEquals("$g $depth", "sofa", sofa)
                assertEquals("$g $depth", "そふぁ", RomajiComposer.compose(sofa))
            }
            // や行 and the strokes through Y are unchanged.
            val words = listOf(
                Triple("Y", "A", "ya"),
                Triple("Y", "U", "yu"),
                Triple("Y", "O", "yo"),
                Triple("Y", "AMA", "yama"),
                Triple("Y", "UKI", "yuki"),
                Triple("K", "AYO", "kayo"),
                Triple("K", "YOU", "kyou"),
                Triple("S", "YA", "sya"),
                Triple("T", "YA", "tya"),
                Triple("R", "YA", "rya"),
                Triple("Z", "YA", "zya"),
            )
            for ((key, path, want) in words) assertEquals("$g $key$path", want, word(g, key, path))
            assertEquals("$g", "やま", RomajiComposer.compose(word(g, "Y", "AMA")))
        }
    }

    // ------------------------------------------------------------ 輪っか (W3): F only

    @Test
    fun theOnlyLoopIsF() {
        for (g in both) {
            val found = HashMap<String, Pair<Char, Int>>()
            for (i in g.cells.indices) {
                val label = g.keys[i].label
                val w = Word(g, if (i < 8) "U" else "N").loopIn(label)
                w.engine.items.lastOrNull { it.loop >= 0 }?.let { found[label] = it.letter to it.loop }
            }
            assertEquals("$g", mapOf("E" to ('f' to Key.RIGHT)), found)
        }
    }

    /** ふぁ: E, loop → A (on the first key, as a latch); ソファ in a word: the loop replaces the E. Kept beside Y → left. */
    @Test
    fun aLoopInEIsF() {
        for (g in both) {
            for (cw in listOf(true, false)) {
                val m = "$g clockwise $cw"
                assertEquals(m, "fa", Word(g, "E").loopIn("E", clockwise = cw).path("A").up())
                assertEquals(m, "ふぁ", RomajiComposer.compose(Word(g, "E").loopIn("E", clockwise = cw).path("A").up()))
                assertEquals(m, "sofa", Word(g, "S").path("OE").loopIn("E", clockwise = cw).path("A").up())
                assertEquals(m, "そふぁ", RomajiComposer.compose(Word(g, "S").path("OE").loopIn("E", clockwise = cw).path("A").up()))
            }
        }
    }

    // ------------------------------------------------------------ the debug log

    @Test
    fun theDebugLogRecordsTheSixteenKeys() {
        for (g in both) {
            val origin = g.index("K")
            val w = Word(g, "K")
            val recorder = StrokeRecorder(StrokeMode.WORD, g.cells, origin, 1f, 0L, w.time, w.x, w.y, 18f)
            w.engine.observer = recorder
            w.recorder = recorder
            w.path("IMOTI")
            val result = w.release()
            assertEquals("$g", "kimoti", result.romaji)
            val record = recorder.finish(w.time + 100, result.romaji, StrokeOutcome.STROKE)
            assertNotNull("$g", record)
            assertEquals("$g", "MNKDYTRSEGZWAUIO", record!!.cells.joinToString("") { it.label })
            assertEquals("$g", listOf("K", "I", "M", "O", "T").map { g.index(it) }.toSet(), StrokeAnalysis.registeredCells(record))
            val decoded = StrokeRecordCodec.decode(StrokeRecordCodec.encode(record))
            assertNotNull("$g", decoded)
            assertEquals("$g", 16, decoded!!.cells.size)
            // Y crossed straight (M → U) shows in the log as entered and dropped; no N events on this layout.
            val kinds = ArrayList<StrokeEventKind>()
            val crossed = Word(g, "M")
            crossed.engine.observer = object : StrokeObserver {
                override fun onCorner(time: Long, x: Float, y: Float, bendDeg: Float, cell: Int, outcome: CornerOutcome) {}
                override fun onEvent(time: Long, kind: StrokeEventKind, cell: Int, letter: Char, count: Int) {
                    kinds.add(kind)
                }
            }
            crossed.path("E")
            assertTrue("$g", StrokeEventKind.Y_ENTER in kinds)
            assertTrue("$g", StrokeEventKind.Y_DROP in kinds)
            assertFalse("$g", StrokeEventKind.N_ENTER in kinds || StrokeEventKind.N_DROP in kinds)
        }
    }
}
