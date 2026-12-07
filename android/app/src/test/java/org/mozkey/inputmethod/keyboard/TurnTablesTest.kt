package org.mozkey.inputmethod.keyboard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TurnTablesTest {

    private val keys: Map<String, Key> = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK).rows.flatten()
        .filter { it.hasFlicks }
        .associateBy { it.label }

    private fun root(label: String): TurnNode {
        val root = keys.getValue(label).turnRoot
        assertNotNull(label, root)
        return root!!
    }

    /** All nodes below [node] (not including it). */
    private fun descendants(node: TurnNode): List<TurnNode> =
        node.children.values.flatMap { listOf(it) + descendants(it) }

    /** Every node reached by a turn (corner marks and cells), at any depth. */
    private fun allTurnTargets(): List<TurnNode> =
        keys.values.mapNotNull { it.turnRoot }.flatMap { root -> descendants(root).filter { it.style != GuideStyle.BUBBLE } }

    /** The Phase 1 (TFSi) targets: corner marks on the center and on the first-direction bubbles. */
    private fun cornerTargets(): List<TurnNode> =
        keys.values.mapNotNull { it.turnRoot }.flatMap { root ->
            (listOf(root) + root.children.values).flatMap { it.children.values }.filter { it.style == GuideStyle.CORNER_MARK }
        }

    private fun codes(node: TurnNode): String {
        val action = node.action as KeyAction.MozcSequence
        return String(CharArray(action.codes.size) { action.codes[it].toChar() })
    }

    // ---- geometry (design notes §11.1 / §11.2, original style) --------------------

    @Test
    fun dakutenGeometry() {
        val ka = root("か")
        assertTarget(ka, null, Dir8.NE, "が", Dir8.NE, "゛")
        assertTarget(ka, Dir8.W, Dir8.SW, "ぎ", Dir8.SW, "゛") // §13.9-1: down-left, no longer straight down
        assertTarget(ka, Dir8.N, Dir8.W, "ぐ", Dir8.NW, "゛")
        assertTarget(ka, Dir8.E, Dir8.S, "げ", Dir8.SE, "゛")
        assertTarget(ka, Dir8.S, Dir8.E, "ご", Dir8.SE, "゛")
    }

    @Test
    fun handakutenGeometry() {
        val ha = root("は")
        assertTarget(ha, null, Dir8.NE, "ば", Dir8.NE, "゛")
        assertTarget(ha, null, Dir8.NW, "ぱ", Dir8.NW, "゜")
        assertTarget(ha, Dir8.W, Dir8.NW, "ぴ", Dir8.NW, "゜") // §13.9-1: up-left, no longer straight up
        assertTarget(ha, Dir8.N, Dir8.E, "ぷ", Dir8.NE, "゜")
        assertTarget(ha, Dir8.E, Dir8.N, "ぺ", Dir8.NE, "゜")
        assertTarget(ha, Dir8.S, Dir8.W, "ぽ", Dir8.SW, "゜")
        assertTarget(ha, Dir8.E, Dir8.S, "べ", Dir8.SE, "゛")
    }

    @Test
    fun smallKana() {
        val a = root("あ")
        assertTarget(a, null, Dir8.NE, "ぁ", Dir8.NE, "小")
        assertTarget(a, Dir8.W, Dir8.SW, "ぃ", Dir8.SW, "小")
        assertTarget(a, Dir8.N, Dir8.W, "ぅ", Dir8.NW, "小")
        assertTarget(a, Dir8.N, Dir8.E, "ゔ", Dir8.NE, "゛") // exception table
        assertTarget(a, Dir8.E, Dir8.S, "ぇ", Dir8.SE, "小")
        assertTarget(a, Dir8.S, Dir8.E, "ぉ", Dir8.SE, "小")
        val ya = root("や")
        assertTarget(ya, null, Dir8.NE, "ゃ", Dir8.NE, "小")
        assertTarget(ya, Dir8.N, Dir8.W, "ゅ", Dir8.NW, "小")
        assertTarget(ya, Dir8.S, Dir8.E, "ょ", Dir8.SE, "小")
        assertTrue(ya.children.getValue(Dir8.W).children.isEmpty()) // "("
    }

    @Test
    fun outOfScopeTargets() {
        // っ belongs to the trim flick, ゎ is not offered.
        val tsu = root("た").children.getValue(Dir8.N)
        assertEquals(listOf("づ"), tsu.children.values.map { it.output })
        assertNull(keys.getValue("わ").turnRoot)
        // Rows without any turn target keep the plain flick in both styles.
        assertNull(keys.getValue("、").turnRoot)
        // な・ま・ら have turn targets only below their い段 (にゃ, みゅ, りょう …).
        for (label in listOf("な", "ま", "ら")) {
            val root = root(label)
            assertTrue(label, root.children.filterKeys { it != Dir8.W }.values.all { it.children.isEmpty() })
            assertEquals(label, 3, root.children.getValue(Dir8.W).children.size)
        }
    }

    private fun assertTarget(root: TurnNode, first: Dir8?, turn: Dir8, output: String, corner: Dir8, mark: String) {
        val parent = if (first == null) root else root.children.getValue(first)
        val node = parent.children[turn]
        assertNotNull("$output: no target at $first → $turn", node)
        node!!
        assertEquals(output, node.output)
        assertEquals(GuideStyle.CORNER_MARK, node.style)
        assertEquals(corner, node.guideAt)
        assertEquals(mark, node.mark)
    }

    // ---- structure -------------------------------------------------------------

    /** Tap and plain flicks send exactly what the plain flick style sends. */
    @Test
    fun firstLevelReusesTheFlickActions() {
        for (key in keys.values) {
            val root = key.turnRoot ?: continue
            assertSame(key.action, root.action)
            for (index in Key.LEFT..Key.DOWN) {
                val flick = key.flicks.getOrNull(index) ?: continue
                val node = root.children.getValue(Dir8.ofFlick(index))
                assertSame(flick.action, node.action)
                assertEquals(GuideStyle.BUBBLE, node.style)
            }
        }
    }

    /** Every rule target was placed: nothing was dropped by a collision or an unencodable output. */
    @Test
    fun noTargetIsDropped() {
        for (key in keys.values) {
            val root = key.turnRoot ?: continue
            val labels = FlickCodes.KANA_KEYS.keys.first { it[0].toString() == key.label }
            val centerTargets = root.children.values.count { it.style == GuideStyle.CORNER_MARK }
            assertEquals(key.label, TurnTables.targetsOf(labels[0]).size, centerTargets)
            for (index in Key.LEFT..Key.DOWN) {
                val node = root.children[Dir8.ofFlick(index)] ?: continue
                val corners = node.children.values.count { it.style == GuideStyle.CORNER_MARK }
                assertEquals(labels[index + 1].toString(), TurnTables.targetsOf(labels[index + 1]).size, corners)
            }
        }
        // あ行: 5 small + ゔ, や行: 3 small, か・さ・た行: 15 voiced, は行: 5 voiced + 5 semi-voiced.
        assertEquals(5 + 1 + 3 + 15 + 10, cornerTargets().size)
        // Plus 60 拗音・拗長音 (§13.3).
        assertEquals(5 + 1 + 3 + 15 + 10 + 60, allTurnTargets().size)
    }

    // ---- 拗音・拗長音 (design notes §13.3 / §13.4) -------------------------------------

    /** Key label → the い段 kana of that key, for the 拗音 bases. */
    private val youonKeys = mapOf('き' to "か", 'し' to "さ", 'ち' to "た", 'に' to "な", 'ひ' to "は", 'み' to "ま", 'り' to "ら")

    /** The node of a 拗音 base (き, or ぎ / ぴ below it). */
    private fun youonBase(base: Char): TurnNode {
        val plain = FlickCodes.DAKUTEN_PAIRS[base] ?: FlickCodes.HANDAKUTEN_PAIRS[base] ?: base
        val i = root(youonKeys.getValue(plain)).children.getValue(Dir8.W)
        return when {
            base == plain -> i
            base in FlickCodes.DAKUTEN_PAIRS -> i.children.getValue(Dir8.SW)
            else -> i.children.getValue(Dir8.NW)
        }
    }

    /** All 60 outputs, their paths and key codes (the table of §13.3). */
    @Test
    fun youonOutputs() {
        val prefixes = mapOf(
            'き' to "a", 'し' to "d", 'ち' to "g", 'に' to "j", 'ひ' to "m", 'み' to "p", 'り' to "w",
            'ぎ' to "a[", 'じ' to "d[", 'ぢ' to "g[", 'び' to "m[", 'ぴ' to "m]",
        )
        var count = 0
        for ((base, prefix) in prefixes) {
            val node = youonBase(base)
            assertEquals(base.toString(), node.output)
            val ya = node.children.getValue(Dir8.E)
            val yu = node.children.getValue(Dir8.N)
            val yo = node.children.getValue(Dir8.S)
            val yuu = yu.children.getValue(Dir8.W)
            val yoo = yo.children.getValue(Dir8.SW)
            for ((n, expected) in listOf(
                ya to ("${base}ゃ" to "${prefix}8`"),
                yu to ("${base}ゅ" to "${prefix}u`"),
                yuu to ("${base}ゅう" to "${prefix}u`;"),
                yo to ("${base}ょ" to "${prefix}^`"),
                yoo to ("${base}ょう" to "${prefix}^`;"),
            )) {
                assertEquals(expected.first, n.output)
                assertEquals(expected.first, expected.second, codes(n))
                assertTrue(expected.first, n.cellMode)
                count++
            }
            // ゃ has no long form.
            assertTrue(ya.children.isEmpty())
            assertTrue(yuu.children.isEmpty())
            assertTrue(yoo.children.isEmpty())
        }
        assertEquals(60, count)
    }

    @Test
    fun youonGuide() {
        val ki = root("か").children.getValue(Dir8.W)
        for ((dir, mark) in listOf(Dir8.E to "ゃ", Dir8.N to "ゅ", Dir8.S to "ょ")) {
            val cell = ki.children.getValue(dir)
            assertEquals(GuideStyle.CELL, cell.style)
            assertEquals(dir, cell.guideAt)
            assertEquals(mark, cell.mark)
        }
        // "う": a corner mark on the cell, left-up after ゅ and left-down after ょ (§11.8),
        // accepted ±50° around 157.5° / 202.5° (§13.2.4).
        val yuu = ki.children.getValue(Dir8.N).children.getValue(Dir8.W)
        assertEquals(GuideStyle.CORNER_MARK, yuu.style)
        assertEquals(Dir8.NW, yuu.guideAt)
        assertEquals("う", yuu.mark)
        assertEquals(157.5f, yuu.accept!!.centerDeg, 0.001f)
        assertEquals(TurnEngine.LONG_VOWEL_HALF_DEG, yuu.accept!!.halfDeg, 0.001f)
        val yoo = ki.children.getValue(Dir8.S).children.getValue(Dir8.SW)
        assertEquals(Dir8.SW, yoo.guideAt)
        assertEquals(202.5f, yoo.accept!!.centerDeg, 0.001f)
    }

    /** い段 children: corners and cells take different directions (§13.2.1-1). */
    @Test
    fun noCollisionsInTheIDan() {
        assertEquals(setOf(Dir8.SW, Dir8.E, Dir8.N, Dir8.S), root("か").children.getValue(Dir8.W).children.keys)
        assertEquals(setOf(Dir8.SW, Dir8.NW, Dir8.E, Dir8.N, Dir8.S), root("は").children.getValue(Dir8.W).children.keys)
        assertEquals(setOf(Dir8.E, Dir8.N, Dir8.S), youonBase('ぎ').children.keys)
        assertEquals(setOf(Dir8.E, Dir8.N, Dir8.S), youonBase('ぴ').children.keys)
        // い (あ行) has no 拗音; や's "(" is not a kana at all.
        assertEquals(setOf(Dir8.SW), root("あ").children.getValue(Dir8.W).children.keys)
        assertTrue(root("や").children.getValue(Dir8.W).children.isEmpty())
    }

    /** The cell rules apply to the い段 and below, and nowhere else. */
    @Test
    fun cellModeOnlyBelowTheIDan() {
        for (key in keys.values) {
            val root = key.turnRoot ?: continue
            assertTrue(key.label, !root.cellMode)
            for ((dir, node) in root.children) {
                val inIDan = dir == Dir8.W && node.children.isNotEmpty()
                assertEquals("${key.label} $dir", inIDan, node.cellMode)
                for (below in descendants(node)) assertEquals("${key.label} ${below.output}", inIDan, below.cellMode)
            }
        }
    }

    /**
     * Outside the い段 the tree is exactly the Phase 1 / 2 one: the rule targets on
     * their corners, nothing below them (snapshot against the rules).
     */
    @Test
    fun otherDirectionsAreUnchanged() {
        for ((labels, _) in FlickCodes.KANA_KEYS) {
            val root = keys.getValue(labels[0].toString()).turnRoot ?: continue
            val firsts = listOf<Dir8?>(null, Dir8.N, Dir8.E, Dir8.S)
            for (first in firsts) {
                val kana = if (first == null) labels[0] else labels[listOf(Dir8.W, Dir8.N, Dir8.E, Dir8.S).indexOf(first) + 1]
                val parent = if (first == null) root else root.children[first] ?: continue
                val actual = parent.children.values.filter { it.style != GuideStyle.BUBBLE }
                    .map { listOf(it.output, it.mark, it.guideAt, it.children.size, it.cellMode, it.accept) }
                val expected = TurnTables.targetsOf(kana).map {
                    val spot = TurnPattern.ORIGINAL.spot(first, it.slot)!!
                    assertEquals(it.output, parent.children[spot.turn]!!.output)
                    listOf(it.output, it.mark, spot.corner, 0, false, null)
                }
                assertEquals("$labels $first", expected, actual)
            }
        }
    }

    // ---- every output is typeable -----------------------------------------------

    @Test
    fun everyOutputEncodes() {
        for (node in allTurnTargets()) {
            val encoded = FlickCodes.encode(node.output)
            assertNotNull(node.output, encoded)
            assertTrue(node.output, (node.action as KeyAction.MozcSequence).codes.contentEquals(encoded))
        }
    }

    /**
     * Types every turn output through the real romaji table (flick-hiragana.tsv) with a
     * small model of Mozc's composer and checks the kana that comes out.
     */
    @Test
    fun everyOutputTypesThroughTheRomajiTable() {
        val file = listOf(
            "../../src/data/preedit/flick-hiragana.tsv",
            "../src/data/preedit/flick-hiragana.tsv",
            "src/data/preedit/flick-hiragana.tsv",
        ).map(::File).firstOrNull { it.isFile }
        assumeTrue("flick-hiragana.tsv not found from ${File(".").absolutePath}", file != null)
        val table = RomajiTable(file!!.readLines())
        for (node in allTurnTargets()) {
            assertEquals(codes(node), node.output, table.type(codes(node)))
        }
        // The plain flicks too, for completeness.
        for (key in keys.values) {
            for (flick in key.flicks.filterNotNull()) {
                val code = (flick.action as KeyAction.MozcChar).code.toChar().toString()
                assertEquals(flick.label, table.type(code))
            }
        }
    }

    /** input → (output, pending), typed with the longest-pending-match rule of the composer. */
    private class RomajiTable(lines: List<String>) {
        private val rows: Map<String, Pair<String, String>> = lines
            .map { it.split('\t') }
            .filter { it.size >= 3 && it[0].isNotEmpty() }
            .associate { it[0] to (it[1] to it[2]) }

        fun type(codes: String): String {
            val out = StringBuilder()
            var pending = ""
            for (c in codes) {
                val combined = rows[pending + c]
                if (combined != null) {
                    out.append(combined.first)
                    pending = combined.second
                } else {
                    out.append(pending)
                    val alone = rows[c.toString()] ?: error("no table entry for '$c'")
                    out.append(alone.first)
                    pending = alone.second
                }
            }
            return out.append(pending).toString()
        }
    }
}
