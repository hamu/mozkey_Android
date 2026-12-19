package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozkey.inputmethod.keyboard.ArteLayout
import org.mozkey.inputmethod.keyboard.Key
import org.mozkey.inputmethod.keyboard.KeyAction
import org.mozkey.inputmethod.keyboard.KeyboardLayouts
import org.mozkey.inputmethod.keyboard.KeyboardMode
import org.mozkey.inputmethod.keyboard.RomajiComposer
import org.mozkey.inputmethod.keyboard.StrokeEngine
import org.mozkey.inputmethod.keyboard.TrimTracker
import org.mozkey.inputmethod.keyboard.WordStrokeEngine
import kotlin.math.abs

/**
 * The animations of the アルテ word stroke help (design §21) show what the keyboard
 * really does: each example's path, laid out on the real keys (as WordStrokeEngineTest
 * places them: 1 px = 1 dp, 5 equal columns, 3 dp gaps, full width 70 × 54 and the
 * 60 % side dock 42 × 54) with the help's own timing, is fed to WordStrokeEngine and
 * gives the romaji and the word the help shows.
 */
class ArteWordDemoTest {

    /** The 12 keys of the アルテ keyboard as the view places them. */
    private class Keys(val w: Float, val h: Float, gap: Float = 3f) : ArteWordDemo.Geometry {
        val keys = ArrayList<Key>()
        val cells = ArrayList<StrokeEngine.Cell>()

        init {
            KeyboardLayouts.forMode(KeyboardMode.KANA_ARTE).rows.forEachIndexed { r, row ->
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

        fun index(key: Char): Int = keys.indexOfFirst { it.label == key.toString() }.also { require(it >= 0) { key } }
        override fun centerX(key: Char): Float = cells[index(key)].centerX
        override fun centerY(key: Char): Float = cells[index(key)].centerY
        override val left: Float get() = cells.minOf { it.area.left }
        override val top: Float get() = cells.minOf { it.area.top }
        override val right: Float get() = cells.maxOf { it.area.right }
        override val bottom: Float get() = cells.maxOf { it.area.bottom }
        override val keyWidth: Float get() = w
        override val keyHeight: Float get() = h
        override fun toString() = "${w.toInt()}×${h.toInt()}"
    }

    private val standard = Keys(70f, 54f)
    private val docked = Keys(42f, 54f)
    private val both = listOf(standard, docked)

    /** The finger of [demo] on [keys], as the help animates it, 8 ms a frame; the result on lift. */
    private fun draw(demo: ArteWordDemo, keys: Keys): WordStrokeEngine.Result {
        val track = demo.track(keys)
        val engine = WordStrokeEngine(keys.cells, keys.index(demo.start), StrokeEngine.Thresholds(18f, 1f))
        val base = 1000L
        var x = track.x(0)
        var y = track.y(0)
        engine.down(x, y, base)
        var t = 0L
        while (t < track.liftTime) {
            t = minOf(t + FRAME_MS, track.liftTime)
            val nx = track.x(t)
            val ny = track.y(t)
            if (abs(nx - x) > 0.001f || abs(ny - y) > 0.001f) {
                x = nx
                y = ny
                engine.move(x, y, base + t)
            } else {
                engine.tick(base + t)
            }
        }
        return engine.release(base + track.liftTime)
    }

    @Test
    fun everyExampleGivesItsWord() {
        for (keys in both) {
            for (demo in ArteWordDemo.ALL) {
                val result = draw(demo, keys)
                assertEquals("$keys ${demo.word}", demo.romaji, result.romaji)
                if (demo.word.isEmpty()) {
                    assertNull("$keys the cancel sends nothing", result.action)
                } else {
                    assertNotNull("$keys ${demo.word}", result.action)
                    assertEquals("$keys", demo.word, RomajiComposer.compose(demo.romaji))
                }
            }
        }
    }

    /** The help shows, at the lift, the romaji the engine sends (the cancel: the word drawn so far, then 取り消し). */
    @Test
    fun theLettersShownEndAsTheWord() {
        for (demo in ArteWordDemo.ALL) {
            val track = demo.track(standard)
            if (demo.word.isEmpty()) {
                assertEquals("kou", track.romajiAt(track.liftTime))
                assertTrue(track.bubbleAt(track.liftTime)!!.cancel)
                assertTrue("the cancel stays shown with the result", track.bubbleAt(track.duration - 1)!!.cancel)
            } else {
                assertEquals(demo.word, demo.romaji, track.romajiAt(track.liftTime))
                assertNull(demo.word, track.bubbles.firstOrNull { it.cancel })
            }
            assertEquals(demo.start.lowercase(), track.romajiAt(0))
            assertTrue(track.fingerDown(track.liftTime - 1))
            assertTrue(!track.fingerDown(track.liftTime))
        }
    }

    /**
     * About the same timing on every size of keys (moves are timed in key widths; only
     * the gaps, in px, make a few ms of difference), and the very same rests: what the
     * test feeds the engine is what the help shows.
     */
    @Test
    fun theTimingHardlyDependsOnTheSize() {
        val small = Keys(30f, 22f)
        for (demo in ArteWordDemo.ALL) {
            val a = demo.track(standard)
            val b = demo.track(small)
            assertTrue("${demo.word} ${a.liftTime} ${b.liftTime}", abs(a.liftTime - b.liftTime) <= 60)
            assertEquals(demo.word, a.rests.map { it.to - it.from }, b.rests.map { it.to - it.from })
            assertEquals(demo.word, a.rests.map { r -> r.marks.map { it - r.from } }, b.rests.map { r -> r.marks.map { it - r.from } })
        }
    }

    @Test
    fun theFingerMovesInStraightLinesAndHoldsAtTheEnds() {
        val track = ArteWordDemo.KYOUTO.track(standard)
        assertEquals(standard.centerX('K'), track.x(0), 0f)
        assertEquals(standard.centerX('K'), track.x(ArteWordDemo.START_HOLD_MS), 0f)
        val atY = track.marks.first { it.entered == 'Y' }.t
        assertEquals(standard.centerX('Y'), track.x(atY), 0.01f)
        assertEquals(standard.centerY('Y'), track.y(atY), 0.01f)
        // Halfway from K to Y.
        val half = (ArteWordDemo.START_HOLD_MS + atY) / 2
        assertEquals((standard.centerX('K') + standard.centerX('Y')) / 2, track.x(half), 0.5f)
        assertEquals(standard.centerX('O'), track.x(track.duration + 500), 0f)
        // N and E are crossed straight: never shown as letters that went in.
        assertEquals(setOf('K', 'Y', 'O', 'U', 'T'), track.enteredAt(track.liftTime))
    }

    /** The ring while resting: 1 on arrival, 2 at 250 ms, 3 at 750 ms (the rest schedule). */
    @Test
    fun theRestRingFollowsTheSchedule() {
        assertEquals(WordStrokeEngine.dwellUntil(2), 250L)
        assertEquals(WordStrokeEngine.dwellUntil(3), 750L)
        val track = ArteWordDemo.KONNICHIWA.track(standard)
        val rest = track.rests.single()
        assertEquals(listOf(rest.from + 250, rest.from + 750), rest.marks)
        assertEquals(1, track.restProgress(rest.from)!!.second)
        assertEquals(0.5f, track.restProgress(rest.from + 125)!!.first, 0.01f)
        assertEquals(2, track.restProgress(rest.from + 250)!!.second)
        assertEquals(0.5f, track.restProgress(rest.from + 500)!!.first, 0.01f)
        assertNull("past the 3rd: no ring", track.restProgress(rest.from + 800))
        assertNull(track.restProgress(rest.to))
        assertEquals("kon", track.romajiAt(rest.from + 249))
        assertEquals("konn", track.romajiAt(rest.from + 250))
        assertEquals("konnn", track.romajiAt(rest.from + 750))
        // Long enough for 3, short of the 4th (1000 ms), with room for the stop being seen early.
        assertTrue(ArteWordDemo.REST_THREE_MS in 800L..900L)
        assertTrue(ArteWordDemo.REST_TWO_MS in 300L..650L)
    }

    @Test
    fun bubblesOutOfTheKeysAndAfterALoop() {
        val taberu = ArteWordDemo.TABERU.track(standard)
        val b = taberu.bubbles.single()
        assertEquals("B", b.text)
        val out = taberu.nodes.maxBy { it.x }
        assertTrue("out past the right edge", out.x > standard.right + 0.3f * standard.w)
        assertEquals(b, taberu.bubbleAt(out.t))
        assertNull("gone once back", taberu.bubbleAt(taberu.marks.first { it.romaji == "tabe" }.t))

        val manga = ArteWordDemo.MANGA.track(standard)
        assertEquals(listOf("M", "G"), manga.bubbles.map { it.text })
        assertEquals("m", manga.romajiAt(manga.bubbles[0].from))
        assertEquals("mang", manga.romajiAt(manga.bubbles[1].from))
    }

    /** The view's small flick letters are the keyboard's letter flicks (and O's ー). */
    @Test
    fun theDrawnKeysAreTheKeyboards() {
        val labels = ArteLayout.KEYS.map { row -> row.joinToString("") { it.label } }
        assertEquals(labels, ArteWordDemo.KEYS)
        val sides = ArteWordDemo.Side.entries
        for (row in ArteLayout.KEYS) {
            for (key in row) {
                val expected = HashSet<Pair<ArteWordDemo.Side, String>>()
                key.flicks.forEachIndexed { i, flick ->
                    val action = flick?.action as? KeyAction.MozcChar ?: return@forEachIndexed
                    val c = Char(action.code)
                    if (c in 'a'..'z' || c == '-') expected.add(sides[i] to flick.label)
                }
                assertEquals(key.label, expected, ArteWordDemo.FLICKS[key.label[0]].orEmpty().toSet())
            }
        }
    }

    @Test
    fun lettersAsOnTheKeys() {
        assertEquals("K Y O U T O", ArteWordDemo.letters("kyouto"))
        assertEquals("K O ー H I ー", ArteWordDemo.letters("ko-hi-"))
        assertEquals("こーひー", ArteWordDemo.kana("ko-hi-"))
        assertEquals("きょうと", ArteWordDemo.kana("kyouto"))
    }

    private companion object {
        const val FRAME_MS = 8L
    }
}
