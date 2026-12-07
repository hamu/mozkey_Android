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

    private fun allTurnTargets(): List<TurnNode> =
        keys.values.mapNotNull { it.turnRoot }.flatMap { root -> descendants(root).filter { it.style == GuideStyle.CORNER_MARK } }

    private fun codes(node: TurnNode): String {
        val action = node.action as KeyAction.MozcSequence
        return String(CharArray(action.codes.size) { action.codes[it].toChar() })
    }

    // ---- geometry (design notes §11.1 / §11.2, original style) --------------------

    @Test
    fun dakutenGeometry() {
        val ka = root("か")
        assertTarget(ka, null, Dir8.NE, "が", Dir8.NE, "゛")
        assertTarget(ka, Dir8.W, Dir8.S, "ぎ", Dir8.SW, "゛")
        assertTarget(ka, Dir8.N, Dir8.W, "ぐ", Dir8.NW, "゛")
        assertTarget(ka, Dir8.E, Dir8.S, "げ", Dir8.SE, "゛")
        assertTarget(ka, Dir8.S, Dir8.E, "ご", Dir8.SE, "゛")
    }

    @Test
    fun handakutenGeometry() {
        val ha = root("は")
        assertTarget(ha, null, Dir8.NE, "ば", Dir8.NE, "゛")
        assertTarget(ha, null, Dir8.NW, "ぱ", Dir8.NW, "゜")
        assertTarget(ha, Dir8.W, Dir8.N, "ぴ", Dir8.NW, "゜")
        assertTarget(ha, Dir8.N, Dir8.E, "ぷ", Dir8.NE, "゜")
        assertTarget(ha, Dir8.E, Dir8.N, "ぺ", Dir8.NE, "゜")
        assertTarget(ha, Dir8.S, Dir8.W, "ぽ", Dir8.SW, "゜")
        assertTarget(ha, Dir8.E, Dir8.S, "べ", Dir8.SE, "゛")
    }

    @Test
    fun smallKana() {
        val a = root("あ")
        assertTarget(a, null, Dir8.NE, "ぁ", Dir8.NE, "小")
        assertTarget(a, Dir8.W, Dir8.S, "ぃ", Dir8.SW, "小")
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
        for (label in listOf("な", "ま", "ら", "、")) assertNull(label, keys.getValue(label).turnRoot)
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
                assertEquals(labels[index + 1].toString(), TurnTables.targetsOf(labels[index + 1]).size, node.children.size)
            }
        }
        // あ行: 5 small + ゔ, や行: 3 small, か・さ・た行: 15 voiced, は行: 5 voiced + 5 semi-voiced.
        assertEquals(5 + 1 + 3 + 15 + 10, allTurnTargets().size)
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
