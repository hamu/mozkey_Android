package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.hypot

/** Synthetic paths in "pixels" with 1 px = 1 dp and the default flick threshold (18 dp). */
class TurnEngineTest {

    private val thresholds = TurnEngine.Thresholds(
        flick = 18f,
        turn = TurnEngine.turnThresholdDp(18f), // 14.4
        noise = TurnEngine.NOISE_DP,
    )

    private val keys: Map<String, Key> = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK).rows.flatten()
        .filter { it.turnRoot != null }
        .associateBy { it.label }

    /** A touch being drawn: straight lines in 2 px steps, 8 ms apart. */
    private inner class Stroke(root: TurnNode) {
        val engine = TurnEngine(root, thresholds)
        var x = 0f
        var y = 0f
        var time = 1000L

        init {
            engine.down(0f, 0f, time)
        }

        fun to(tx: Float, ty: Float): Stroke {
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

        /** Lifts the finger [afterMs] after the last point. */
        fun up(afterMs: Long = 100): String = engine.release(time + afterMs).output
    }

    private fun stroke(key: String) = Stroke(keys.getValue(key).turnRoot!!)

    @Test
    fun turnDistanceFollowsTheFlickThreshold() {
        assertEquals(12f, TurnEngine.turnThresholdDp(6f), 0.001f)
        assertEquals(14.4f, TurnEngine.turnThresholdDp(18f), 0.001f)
        assertEquals(21.6f, TurnEngine.turnThresholdDp(27f), 0.001f)
        assertEquals(28f, TurnEngine.turnThresholdDp(40f), 0.001f)
    }

    @Test
    fun tapAndPlainFlicks() {
        assertEquals("か", stroke("か").to(5f, -4f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).up())
        assertEquals("く", stroke("か").to(0f, -30f).up())
        assertEquals("け", stroke("か").to(30f, 0f).up())
        assertEquals("こ", stroke("か").to(0f, 30f).up())
        // Steeper than the diagonal sector: still a plain up flick.
        assertEquals("く", stroke("か").to(10f, -25f).up())
    }

    @Test
    fun plainFlickActionsAreUnchanged() {
        val key = keys.getValue("か")
        val s = stroke("か").to(-30f, 0f)
        assertSame(key.flicks[Key.LEFT]!!.action, s.engine.release(s.time + 100).action)
    }

    @Test
    fun dakutenTurns() {
        assertEquals("が", stroke("か").to(25f, -25f).up())
        // い段: left, then down-left toward the ゛ corner (design notes §13.9-1).
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 15f).up())
        assertEquals("ぐ", stroke("か").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("げ", stroke("か").to(30f, 0f).to(30f, 20f).up())
        assertEquals("ご", stroke("か").to(0f, 30f).to(20f, 30f).up())
    }

    @Test
    fun handakutenTurns() {
        assertEquals("ぱ", stroke("は").to(-25f, -25f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-45f, -15f).up())
        assertEquals("ぷ", stroke("は").to(0f, -30f).to(20f, -30f).up())
        assertEquals("ぺ", stroke("は").to(30f, 0f).to(30f, -20f).up())
        assertEquals("ぽ", stroke("は").to(0f, 30f).to(-20f, 30f).up())
    }

    @Test
    fun smallKanaTurns() {
        assertEquals("ぁ", stroke("あ").to(25f, -25f).up())
        assertEquals("ぃ", stroke("あ").to(-30f, 0f).to(-45f, 15f).up())
        assertEquals("ぅ", stroke("あ").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("ゔ", stroke("あ").to(0f, -30f).to(20f, -30f).up())
        assertEquals("ゃ", stroke("や").to(25f, -25f).up())
        assertEquals("ょ", stroke("や").to(0f, 30f).to(20f, 30f).up())
    }

    @Test
    fun outputsAreKeyCodeSequences() {
        val s = stroke("か").to(-30f, 0f).to(-45f, 15f)
        assertEquals(KeyAction.MozcSequence(intArrayOf('a'.code, '['.code)), s.engine.release(s.time + 100).action)
    }

    @Test
    fun shallowBendIsNotATurn() {
        // A thumb arc that bends less than 45° stays in the first segment.
        assertEquals("け", stroke("か").to(40f, 0f).to(60f, 10f).to(75f, 20f).up())
        // In the い段 (cell rules) the limit is 25° from the actual heading.
        assertEquals("き", stroke("か").to(-40f, 0f).to(-60f, 8f).to(-75f, 16f).up())
    }

    @Test
    fun turnTowardNoTargetIsIgnored() {
        // い (あ行) has no target above it.
        assertEquals("い", stroke("あ").to(-30f, 0f).to(-30f, -20f).up())
        // け has no target above it.
        assertEquals("け", stroke("か").to(30f, 0f).to(30f, -20f).up())
    }

    @Test
    fun movingBackUndoesOneTurn() {
        assertEquals("け", stroke("か").to(30f, 0f).to(30f, 20f).to(30f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(-45f, 15f).to(-30f, 0f).up())
    }

    @Test
    fun movingBackToTheStartIsATap() {
        assertEquals("か", stroke("か").to(-30f, 0f).to(0f, 0f).up())
    }

    @Test
    fun firstDirectionCanBeReaimed() {
        // Without a turn target that way, pulling farther out in another sector
        // re-aims the first direction, as the plain flick does.
        assertEquals("う", stroke("あ").to(-30f, 0f).to(-30f, -50f).up())
    }

    @Test
    fun turnJustBeforeLiftingIsIgnored() {
        // The turn is recognized on the last point; lifting 20 ms later rolls it back...
        assertEquals("き", stroke("か").to(-30f, 0f).to(-41f, 11f).up(afterMs = 20))
        // ...but not when the finger rested on it a little longer.
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-41f, 11f).up(afterMs = 60))
        // The same for cells.
        assertEquals("き", stroke("か").to(-30f, 0f).to(-30f, 16f).up(afterMs = 20))
        // Very fast plain flicks are never rolled back.
        assertEquals("き", stroke("か").to(-20f, 0f).up(afterMs = 1))
    }

    @Test
    fun anotherFingerCommitsWithoutRollback() {
        val s = stroke("か").to(-30f, 0f).to(-41f, 11f)
        assertEquals("ぎ", s.engine.release(null).output)
    }

    // ---- deeper trees (later phases) ----------------------------------------------

    private fun node(output: String, vararg children: Pair<Dir8, TurnNode>) =
        TurnNode(output, KeyAction.Text(output), children = mapOf(*children))

    /** root —W→ A —S→ B —E→ C */
    private val deep = node("root", Dir8.W to node("A", Dir8.S to node("B", Dir8.E to node("C"))))

    @Test
    fun secondTurnAfterCooldown() {
        assertEquals("C", Stroke(deep).to(-30f, 0f).to(-30f, 26f).to(-10f, 26f).up())
    }

    @Test
    fun noSecondTurnRightAfterATurn() {
        // Turning again before the new segment advanced half the turn distance is ignored.
        assertEquals("B", Stroke(deep).to(-30f, 0f).to(-30f, 16f).to(-10f, 16f).up())
    }

    @Test
    fun undoGoesBackOneLevelAtATime() {
        assertEquals("B", Stroke(deep).to(-30f, 0f).to(-30f, 26f).to(-10f, 26f).to(-30f, 26f).up())
    }

    // ---- 拗音・拗長音 (cell rules, design notes §13.2) --------------------------------

    @Test
    fun youonCells() {
        assertEquals("きゅ", stroke("か").to(-30f, 0f).to(-30f, -25f).up())
        assertEquals("きょ", stroke("か").to(-30f, 0f).to(-30f, 25f).up())
        assertEquals("ひゅ", stroke("は").to(-30f, 0f).to(-30f, -25f).up())
        assertEquals("にょ", stroke("な").to(-30f, 0f).to(-30f, 25f).up())
    }

    /** ょ (straight down) and ゛ (down-left) are 45° apart and both reachable (§13.2.1-1). */
    @Test
    fun cornersAndCellsAreSeparated() {
        assertEquals("きょ", stroke("か").to(-30f, 0f).to(-30f, 25f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 15f).up())
        assertEquals("ひゅ", stroke("は").to(-30f, 0f).to(-30f, -25f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-45f, -15f).up())
    }

    /** Bends are measured from the actual heading (§13.2.1-2). */
    @Test
    fun slantedLeftFlickStaysPlain() {
        // A left flick slanting down (205°), drawn out further: not a dakuten.
        assertEquals("き", stroke("か").to(-60f, 28f).to(-90f, 42f).up())
        // Bending clearly away from that heading is.
        assertEquals("ぎ", stroke("か").to(-60f, 28f).to(-75f, 48f).up())
    }

    /** ゃ only after the lock; before it, moving back is the tap (§13.2.1-3, §13.9-2). */
    @Test
    fun smallYaNeedsTheLock() {
        // Short left flick (pivot 30 < 18 + 14.4) and back: the tap.
        assertEquals("か", stroke("か").to(-30f, 0f).to(0f, 0f).up())
        // Long left flick and back: ゃ.
        assertEquals("きゃ", stroke("か").to(-40f, 0f).to(0f, 0f).up())
        // After the lock, swinging far right does not re-aim to け.
        assertEquals("きゃ", stroke("か").to(-40f, 0f).to(40f, 0f).up())
        // The lock does not stop the other cells.
        assertEquals("きょ", stroke("か").to(-40f, 0f).to(-30f, 0f).to(-30f, 25f).up())
    }

    @Test
    fun lockState() {
        val ka = keys.getValue("か").turnRoot!!
        val ki = ka.children.getValue(Dir8.W)
        val kya = ki.children.getValue(Dir8.E)
        val short = stroke("か").to(-30f, 0f)
        assertEquals(false, short.engine.locked)
        assertEquals(true, short.engine.waitsForLock(kya))
        assertEquals(false, short.engine.waitsForLock(ki.children.getValue(Dir8.S)))
        val long = stroke("か").to(-40f, 0f)
        assertEquals(true, long.engine.locked)
        assertEquals(false, long.engine.waitsForLock(kya))
        // Without a ゃ there is nothing to lock: い (あ行) still goes back to the tap.
        assertEquals("あ", stroke("あ").to(-40f, 0f).to(0f, 0f).up())
    }

    /** 拗長音: three segments; "う" after ょ is down-left, but it is not ゛ (§13.2.1-4). */
    @Test
    fun longVowels() {
        assertEquals("きょう", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-45f, 40f).up())
        assertEquals("きょう", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-50f, 25f).up())
        assertEquals("きゅう", stroke("か").to(-30f, 0f).to(-30f, -25f).to(-50f, -25f).up())
        assertEquals("きゅう", stroke("か").to(-30f, 0f).to(-30f, -25f).to(-45f, -40f).up())
        assertEquals("りゅう", stroke("ら").to(-30f, 0f).to(-30f, -25f).to(-50f, -25f).up())
    }

    /** 濁音・半濁音の拗音: ゛ / ゜ first, then the cell (depth 3–4). */
    @Test
    fun voicedYouon() {
        assertEquals("ぎゃ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 20f).up())
        assertEquals("ぎょう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).to(-65f, 60f).up())
        assertEquals("ぎゅう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, -5f).to(-70f, -5f).up())
        assertEquals("じょ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).up())
        assertEquals("ぢゃ", stroke("た").to(-30f, 0f).to(-50f, 20f).to(-30f, 20f).up())
        assertEquals("ぴょう", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-50f, 5f).to(-65f, 20f).up())
    }

    /** After ぎ, a move up-right (60°) selects ゅ instead of undoing the turn. */
    @Test
    fun cellsBeforeUndo() {
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-40f, 2.68f).up())
    }

    /** Returning to where the turn happened goes back one level. */
    @Test
    fun backToTheTurnPoint() {
        assertEquals("き", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-30f, 2f).up())
        // ...and from there another cell can be chosen.
        assertEquals("きゅ", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-30f, 2f).to(-30f, -25f).up())
    }

    @Test
    fun cellSelectionJustBeforeLiftingIsIgnored() {
        assertEquals("きょ", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-48f, 25f).up(afterMs = 30))
        assertEquals("きょう", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-48f, 25f).up(afterMs = 100))
    }

    @Test
    fun youonOutputsAreKeyCodeSequences() {
        val s = stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).to(-65f, 60f)
        val expected = "a[^`;".map { it.code }.toIntArray()
        assertEquals(KeyAction.MozcSequence(expected), s.engine.release(s.time + 100).action)
    }
}
