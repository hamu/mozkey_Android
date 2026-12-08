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

    /** The Phase 1 (TFSi) marks. */
    private val tfsiMarks = setOf(TurnTables.MARK_DAKUTEN, TurnTables.MARK_HANDAKUTEN, TurnTables.MARK_SMALL)

    /** The Phase 1 (TFSi) targets: corner marks ゛ ゜ 小 on the center and on the first-direction bubbles. */
    private fun cornerTargets(): List<TurnNode> =
        keys.values.mapNotNull { it.turnRoot }.flatMap { root ->
            (listOf(root) + root.children.values).flatMap { it.children.values }.filter { it.mark in tfsiMarks }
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
        assertTarget(ka, Dir8.S, Dir8.SE, "ご", Dir8.SE, "゛") // §14.9-1: down-right, no longer right
    }

    @Test
    fun handakutenGeometry() {
        val ha = root("は")
        assertTarget(ha, null, Dir8.NE, "ば", Dir8.NE, "゛")
        assertTarget(ha, null, Dir8.NW, "ぱ", Dir8.NW, "゜")
        assertTarget(ha, Dir8.W, Dir8.NW, "ぴ", Dir8.NW, "゜") // §13.9-1: up-left, no longer straight up
        assertTarget(ha, Dir8.N, Dir8.NE, "ぷ", Dir8.NE, "゜") // §14.9-3: up-right, no longer right
        assertTarget(ha, Dir8.E, Dir8.N, "ぺ", Dir8.NE, "゜")
        assertTarget(ha, Dir8.S, Dir8.SW, "ぽ", Dir8.SW, "゜") // §14.9-2: down-left, no longer left
        assertTarget(ha, Dir8.E, Dir8.S, "べ", Dir8.SE, "゛")
    }

    @Test
    fun smallKana() {
        val a = root("あ")
        assertTarget(a, null, Dir8.NE, "ぁ", Dir8.NE, "小")
        assertTarget(a, Dir8.W, Dir8.SW, "ぃ", Dir8.SW, "小")
        assertTarget(a, Dir8.N, Dir8.W, "ぅ", Dir8.NW, "小")
        assertTarget(a, Dir8.N, Dir8.NE, "ゔ", Dir8.NE, "゛") // exception table
        assertTarget(a, Dir8.E, Dir8.S, "ぇ", Dir8.SE, "小")
        assertTarget(a, Dir8.S, Dir8.SE, "ぉ", Dir8.SE, "小")
        val ya = root("や")
        assertTarget(ya, null, Dir8.NE, "ゃ", Dir8.NE, "小")
        assertTarget(ya, Dir8.N, Dir8.W, "ゅ", Dir8.NW, "小")
        assertTarget(ya, Dir8.S, Dir8.SE, "ょ", Dir8.SE, "小")
        assertTrue(ya.children.getValue(Dir8.W).children.isEmpty()) // "("
    }

    @Test
    fun outOfScopeTargets() {
        // っ belongs to the trim flick, ゎ is not offered.
        val tsu = root("た").children.getValue(Dir8.N)
        assertEquals(listOf("づ", "つう"), tsu.children.values.map { it.output })
        // わ has a tree for its 0 alone (Phase 5, §16.9-2): nothing but the digit below 〜.
        val wa = root("わ")
        assertEquals(listOf("0"), descendants(wa).filter { it.style != GuideStyle.BUBBLE }.map { it.output })
        assertEquals(listOf(Dir8.W), wa.children.getValue(Dir8.S).children.keys.toList())
        // Rows without any turn target keep the plain flick in both styles.
        assertNull(keys.getValue("、").turnRoot)
        // な・ま・ら have turn targets only below their い段 (にゃ, みゅ, りょう …) and the
        // 連母音 of their う段 / お段 (ぬう, もう …); nothing on the あ段 or え段.
        for (label in listOf("な", "ま", "ら")) {
            val root = root(label)
            assertTrue(label, root.children.getValue(Dir8.E).children.isEmpty())
            assertTrue(label, root.children.values.none { it.style == GuideStyle.CORNER_MARK })
            assertEquals(label, 3, root.children.getValue(Dir8.W).children.size)
            assertEquals(label, listOf(Dir8.E), root.children.getValue(Dir8.N).children.keys.toList())
            assertEquals(label, listOf(Dir8.E, Dir8.W), root.children.getValue(Dir8.S).children.keys.toList())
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
                val corners = node.children.values.count { it.mark in tfsiMarks }
                assertEquals(labels[index + 1].toString(), TurnTables.targetsOf(labels[index + 1]).size, corners)
            }
        }
        // あ行: 5 small + ゔ, や行: 3 small, か・さ・た行: 15 voiced, は行: 5 voiced + 5 semi-voiced.
        assertEquals(5 + 1 + 3 + 15 + 10, cornerTargets().size)
        // Plus 60 拗音・拗長音 (§13.3), 28 連母音 (§14.3), 2 外来音 (§14.4.4 A) and 10 digits (§16.3).
        assertEquals(5 + 1 + 3 + 15 + 10 + 60 + 28 + 2 + 10, allTurnTargets().size)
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

    /**
     * The cell rules apply to every first direction with targets and everything below
     * it (the い段 since Phase 3, the う段 / え段 / お段 since Phase 4, §14.2.1-3 /
     * §14.4.5 (a)); never to the root or the あ段 diagonals (が).
     */
    @Test
    fun cellModeBelowEveryFirstDirection() {
        for (key in keys.values) {
            val root = key.turnRoot ?: continue
            assertTrue(key.label, !root.cellMode)
            for ((dir, node) in root.children) {
                if (node.style != GuideStyle.BUBBLE) {
                    assertTrue("${key.label} ${node.output}", !node.cellMode)
                    continue
                }
                assertEquals("${key.label} $dir", node.children.isNotEmpty(), node.cellMode)
                for (below in descendants(node)) assertTrue("${key.label} ${below.output}", below.cellMode)
            }
        }
    }

    /**
     * The あ段 is exactly the Phase 1 / 2 tree (the rule targets on their diagonal
     * corners, nothing below them); the え段 too, apart from the cell rules and the
     * 外来音 of て (snapshot against the rules).
     */
    @Test
    fun otherDirectionsAreUnchanged() {
        for ((labels, _) in FlickCodes.KANA_KEYS) {
            val root = keys.getValue(labels[0].toString()).turnRoot ?: continue
            for (first in listOf<Dir8?>(null, Dir8.E)) {
                val kana = if (first == null) labels[0] else labels[3]
                val parent = if (first == null) root else root.children[first] ?: continue
                val extras = TurnTables.EXTRAS[kana].orEmpty()
                val actual = parent.children.values
                    .filter { it.style != GuideStyle.BUBBLE && extras.none { e -> e.under == null && e.output == it.output } }
                    .map {
                        val rest = it.children.values.filter { c -> extras.none { e -> e.under == it.output && e.output == c.output } }
                        listOf(it.output, it.mark, it.guideAt, rest.size, it.cellMode, it.accept)
                    }
                val expected = TurnTables.targetsOf(kana).map {
                    val spot = TurnPattern.ORIGINAL.spot(first, it.slot)!!
                    assertEquals(it.output, parent.children[spot.turn]!!.output)
                    listOf(it.output, it.mark, spot.corner, 0, first != null, null)
                }
                assertEquals("$labels $first", expected, actual)
            }
        }
    }

    /** The い段 subtrees are the Phase 3 ones: corner targets plus 5 拗音 nodes per base (§13.3). */
    @Test
    fun iDanIsUnchanged() {
        for ((labels, _) in FlickCodes.KANA_KEYS) {
            val root = keys.getValue(labels[0].toString()).turnRoot ?: continue
            val i = root.children[Dir8.W] ?: continue
            val kana = labels[1]
            val targets = TurnTables.targetsOf(kana)
            val voiced = targets.count {
                it.output.single() in FlickCodes.DAKUTEN_PAIRS || it.output.single() in FlickCodes.HANDAKUTEN_PAIRS
            }
            val expected = targets.size + if (kana in TurnTables.YOUON_BASES) (1 + voiced) * 5 else 0
            assertEquals(labels, expected, descendants(i).size)
            assertTrue(labels, descendants(i).none { it.mark == "ぃ" })
            assertTrue(labels, descendants(i).filter { it.mark == TurnTables.LONG_VOWEL }.all { it.output.dropLast(1).last() in "ゅょ" })
        }
    }

    // ---- 連母音 (design notes §14.2 / §14.3) ------------------------------------------

    /** Keys whose う段 and お段 kana take 連母音. */
    private val vowelKeys = listOf("あ", "か", "さ", "た", "な", "は", "ま", "や", "ら")

    /** All 28 outputs, their places and key codes (the table of §14.3, places per §14.10). */
    @Test
    fun renboinOutputs() {
        val expected = mapOf(
            // お段: D, then the け cell; D →SE, D →SW, then the け cell
            "おう" to "@;", "こう" to "|;", "そう" to "~;", "とう" to "$;", "のう" to "%;",
            "ほう" to "&;", "もう" to "s;", "よう" to "^;", "ろう" to "z;",
            "ごう" to "|[;", "ぞう" to "~[;", "どう" to "$[;", "ぼう" to "&[;", "ぽう" to "&];",
            // う段: U, then the け cell; U →W, U →NE, then the け cell
            "うう" to ";;", "くう" to "b;", "すう" to "e;", "つう" to "h;", "ぬう" to "k;",
            "ふう" to "n;", "むう" to "q;", "ゆう" to "u;", "るう" to "x;",
            "ぐう" to "b[;", "ずう" to "e[;", "づう" to "h[;", "ぶう" to "n[;", "ぷう" to "n];",
        )
        val found = LinkedHashMap<String, TurnNode>()
        for (label in vowelKeys) {
            val root = root(label)
            val o = root.children.getValue(Dir8.S)
            val u = root.children.getValue(Dir8.N)
            // Plain: the place on the right (the け cell) after both the お段 and the う段.
            val ou = o.children.getValue(Dir8.E)
            assertEquals(o.output + "う", ou.output)
            found[ou.output] = ou
            val uu = u.children.getValue(Dir8.E)
            assertEquals(u.output + "う", uu.output)
            found[uu.output] = uu
            // Voiced / semi-voiced: the same place below the corner.
            for ((corner, turn) in listOf(Dir8.SE to Dir8.E, Dir8.SW to Dir8.E)) {
                val v = o.children[corner] ?: continue
                if (v.mark == TurnTables.MARK_SMALL) {
                    assertTrue(v.output, v.children.isEmpty())
                    continue
                }
                val vu = v.children.getValue(turn)
                assertEquals(v.output + "う", vu.output)
                found[vu.output] = vu
            }
            for ((corner, turn) in listOf(Dir8.W to Dir8.E, Dir8.NE to Dir8.E)) {
                val v = u.children[corner] ?: continue
                if (v.mark == TurnTables.MARK_SMALL || v.output == "ゔ") {
                    assertTrue(v.output, v.children.isEmpty())
                    continue
                }
                val vu = v.children.getValue(turn)
                assertEquals(v.output + "う", vu.output)
                found[vu.output] = vu
            }
        }
        assertEquals(expected.keys, found.keys)
        for ((output, node) in found) {
            assertEquals(output, expected.getValue(output), codes(node))
            assertEquals(output, GuideStyle.PLACE_MARK, node.style)
            assertEquals(output, Dir8.E, node.guideAt)
            assertNull(output, node.accept)
            assertEquals(output, TurnTables.LONG_VOWEL, node.mark)
            assertTrue(output, node.cellMode)
            assertTrue(output, node.children.isEmpty())
        }
        // Every 連母音 in the tree is one of these.
        val all = allTurnTargets().filter { it.mark == TurnTables.LONG_VOWEL && it.output.dropLast(1).last() !in "ゅょ" }
        assertEquals(28, all.size)
    }

    /** No "う" below ゔ or small kana (ゔう, ぅう, ぉう, ゅう, ょう are not 連母音, §14.2.4). */
    @Test
    fun noRenboinBelowOverridesOrSmallKana() {
        val a = root("あ")
        assertTrue(a.children.getValue(Dir8.N).children.getValue(Dir8.NE).children.isEmpty()) // ゔ
        assertTrue(a.children.getValue(Dir8.N).children.getValue(Dir8.W).children.isEmpty()) // ぅ
        assertTrue(a.children.getValue(Dir8.S).children.getValue(Dir8.SE).children.isEmpty()) // ぉ
        val ya = root("や")
        assertTrue(ya.children.getValue(Dir8.N).children.getValue(Dir8.W).children.isEmpty()) // ゅ
        assertTrue(ya.children.getValue(Dir8.S).children.getValue(Dir8.SE).children.isEmpty()) // ょ
        for (output in listOf("ゔう", "ぅう", "ぉう")) {
            assertTrue(output, allTurnTargets().none { it.output == output })
        }
    }

    /**
     * Each う段 / お段 node uses distinct keys: corners diagonal (う段 ゛ left), "う" the
     * right place (§14.10), the digit the left place of the お段 (§16.2).
     */
    @Test
    fun noCollisionsInTheUAndODan() {
        assertEquals(setOf(Dir8.SE, Dir8.E, Dir8.W), root("か").children.getValue(Dir8.S).children.keys)
        assertEquals(setOf(Dir8.SE, Dir8.SW, Dir8.E, Dir8.W), root("は").children.getValue(Dir8.S).children.keys)
        assertEquals(setOf(Dir8.W, Dir8.E), root("か").children.getValue(Dir8.N).children.keys)
        assertEquals(setOf(Dir8.W, Dir8.NE, Dir8.E), root("は").children.getValue(Dir8.N).children.keys)
        assertEquals(setOf(Dir8.W, Dir8.NE, Dir8.E), root("あ").children.getValue(Dir8.N).children.keys)
        // Straight left after a down flick is the digit (Phase 5, §16.3); without the
        // numbers it is free, as in Phase 4.
        for (label in vowelKeys) {
            assertTrue(label, root(label).children.getValue(Dir8.S).children[Dir8.W]?.action is KeyAction.MozcAsIs)
            assertNull(label, rootWithoutNumbers(label).children.getValue(Dir8.S).children[Dir8.W])
        }
    }

    /**
     * "う" is a place mark, never a cell (§14.10): it takes only the け cell of the flick
     * grid, not the whole quadrant a cell (ゃ) takes, and nothing outside the う段 / お段.
     */
    @Test
    fun renboinIsAPlaceMarkNotACell() {
        for (key in keys.values) {
            val root = key.turnRoot ?: continue
            for (dir in listOf(Dir8.N, Dir8.E, Dir8.S)) {
                val node = root.children[dir] ?: continue
                assertTrue("${key.label} $dir", (listOf(node) + descendants(node)).none { it.style == GuideStyle.CELL })
            }
            // Place marks are exactly the 連母音 on the right, below the う段 / お段 only, and
            // the digits on the left, directly below the お段 only (§16.2).
            for ((dir, node) in root.children) {
                val places = (listOf(node) + descendants(node)).filter { it.style == GuideStyle.PLACE_MARK }
                if (dir != Dir8.N && dir != Dir8.S) assertTrue("${key.label} $dir", places.isEmpty())
                for (place in places) {
                    if (place.action is KeyAction.MozcAsIs) {
                        assertEquals(place.output, Dir8.S, dir)
                        assertSame(place.output, place, node.children[Dir8.W])
                        assertEquals(place.output, Dir8.W, place.guideAt)
                        continue
                    }
                    assertEquals(place.output, TurnTables.LONG_VOWEL, place.mark)
                    assertEquals(place.output, Dir8.E, place.guideAt)
                }
            }
        }
    }

    // ---- 外来音 (design notes §14.4, group A) ------------------------------------------

    @Test
    fun foreignSounds() {
        val te = root("た").children.getValue(Dir8.E)
        val ti = te.children.getValue(Dir8.N)
        assertEquals("てぃ", ti.output)
        assertEquals("i_`", codes(ti))
        assertEquals(Dir8.NE, ti.guideAt)
        assertEquals("ぃ", ti.mark)
        assertEquals(GuideStyle.CORNER_MARK, ti.style)
        assertTrue(ti.cellMode)
        val de = te.children.getValue(Dir8.S)
        assertEquals("で", de.output)
        val di = de.children.getValue(Dir8.E)
        assertEquals("でぃ", di.output)
        assertEquals("i[_`", codes(di))
        assertEquals(Dir8.E, di.guideAt)
        assertEquals("ぃ", di.mark)
        assertTrue(di.cellMode)
        // Group B is not offered (§14.9-4).
        assertEquals(setOf(Dir8.E), de.children.keys)
        for (output in listOf("でゅ", "とぅ", "どぅ")) assertTrue(output, allTurnTargets().none { it.output == output })
    }

    /** Every 外来音 was placed: none collided with a rule target. */
    @Test
    fun noExtraIsDropped() {
        for ((kana, extras) in TurnTables.EXTRAS) {
            val (labels, _) = FlickCodes.KANA_KEYS.entries.first { kana in it.key.substring(1) }
            val first = Dir8.ofFlick(labels.indexOf(kana) - 1)
            val node = root(labels[0].toString()).children.getValue(first)
            for (extra in extras) {
                val parent = if (extra.under == null) node else node.children.values.single { it.output == extra.under }
                assertEquals(extra.output, parent.children[extra.turn]?.output)
            }
        }
    }

    // ---- 数字 (Phase 5, design notes §16) ------------------------------------------------

    private fun rootWithoutNumbers(label: String): TurnNode {
        val root = keys.getValue(label).turnRootWithoutNumbers
        assertNotNull(label, root)
        return root!!
    }

    /** The digits, keyed by the key's center (§16.3, §16.9-1): the phone keypad order. */
    @Test
    fun numbers() {
        val expected = mapOf(
            "あ" to "1", "か" to "2", "さ" to "3", "た" to "4", "な" to "5",
            "は" to "6", "ま" to "7", "や" to "8", "ら" to "9", "わ" to "0",
        )
        assertEquals(expected, TurnTables.NUMBERS.mapKeys { it.key.toString() })
        for ((label, digit) in expected) {
            val o = root(label).children.getValue(Dir8.S)
            val n = o.children.getValue(Dir8.W)
            assertEquals(label, digit, n.output)
            assertEquals(label, KeyAction.MozcAsIs(digit), n.action)
            assertEquals(label, digit, n.mark)
            assertEquals(label, digit, n.label)
            assertEquals(label, GuideStyle.PLACE_MARK, n.style)
            assertEquals(label, Dir8.W, n.guideAt)
            assertTrue(label, n.cellMode)
            assertTrue(label, n.children.isEmpty())
            assertNull(label, n.accept)
            assertTrue(label, o.cellMode)
        }
    }

    /** Digits only directly below the plain お段 kana: not below ご ぽ ぉ ょ, nor any other 段 (§16.5). */
    @Test
    fun numbersOnlyBelowThePlainODan() {
        val digits = keys.values.mapNotNull { it.turnRoot }.flatMap { root ->
            descendants(root).filter { it.action is KeyAction.MozcAsIs }.map { root to it }
        }
        assertEquals(10, digits.size)
        for ((root, digit) in digits) {
            assertSame(digit.output, digit, root.children.getValue(Dir8.S).children[Dir8.W])
        }
        for (label in vowelKeys) {
            val o = root(label).children.getValue(Dir8.S)
            for ((dir, corner) in o.children) {
                if (dir == Dir8.W) continue
                assertTrue("$label ${corner.output}", descendants(corner).none { it.action is KeyAction.MozcAsIs })
            }
        }
        // Digits are half-width ASCII, one character each.
        for ((_, digit) in digits) assertTrue(digit.output, digit.output.length == 1 && digit.output[0] in '0'..'9')
    }

    /**
     * The numbers setting off (§16.9-6): the tree has no digit anywhere and is otherwise
     * exactly the tree with them (the Phase 1–4 tree); わ keeps the plain flick.
     */
    @Test
    fun treesWithoutNumbers() {
        assertNull(keys.getValue("わ").turnRootWithoutNumbers)
        for (key in keys.values) {
            val with = key.turnRoot ?: continue
            if (key.label == "わ") continue
            val without = key.turnRootWithoutNumbers
            assertNotNull(key.label, without)
            assertTrue(key.label, (listOf(without!!) + descendants(without)).none { it.action is KeyAction.MozcAsIs })
            assertEquals(key.label, shape(with, dropNumbers = true), shape(without, dropNumbers = false))
        }
        // Keys without any digit (、) are the same either way.
        assertNull(keys.getValue("、").turnRootWithoutNumbers)
    }

    /** A comparable description of a subtree. */
    private fun shape(node: TurnNode, dropNumbers: Boolean): List<Any?> = listOf(
        node.output, node.action, node.label, node.mark, node.style, node.guideAt, node.cellMode,
        node.accept?.centerDeg, node.accept?.halfDeg,
        node.children.filterValues { !(dropNumbers && it.action is KeyAction.MozcAsIs) }
            .map { (dir, child) -> dir to shape(child, dropNumbers) },
    )

    // ---- every output is typeable -----------------------------------------------

    /** Every output except the digits, which go to Mozc as is (§16.1) and not as key codes. */
    private fun kanaTurnTargets(): List<TurnNode> = allTurnTargets().filter { it.action !is KeyAction.MozcAsIs }

    @Test
    fun digitsAreSentAsIs() {
        val digits = allTurnTargets().filter { it.action is KeyAction.MozcAsIs }
        assertEquals(10, digits.size)
        for (node in digits) assertEquals(node.output, (node.action as KeyAction.MozcAsIs).text)
    }

    @Test
    fun everyOutputEncodes() {
        for (node in kanaTurnTargets()) {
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
        for (node in kanaTurnTargets()) {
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
