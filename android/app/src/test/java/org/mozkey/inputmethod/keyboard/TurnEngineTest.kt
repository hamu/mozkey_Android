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
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-30f, 20f).up())
        assertEquals("ぐ", stroke("か").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("げ", stroke("か").to(30f, 0f).to(30f, 20f).up())
        assertEquals("ご", stroke("か").to(0f, 30f).to(20f, 30f).up())
    }

    @Test
    fun handakutenTurns() {
        assertEquals("ぱ", stroke("は").to(-25f, -25f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-30f, -20f).up())
        assertEquals("ぷ", stroke("は").to(0f, -30f).to(20f, -30f).up())
        assertEquals("ぺ", stroke("は").to(30f, 0f).to(30f, -20f).up())
        assertEquals("ぽ", stroke("は").to(0f, 30f).to(-20f, 30f).up())
    }

    @Test
    fun smallKanaTurns() {
        assertEquals("ぁ", stroke("あ").to(25f, -25f).up())
        assertEquals("ぅ", stroke("あ").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("ゔ", stroke("あ").to(0f, -30f).to(20f, -30f).up())
        assertEquals("ゃ", stroke("や").to(25f, -25f).up())
        assertEquals("ょ", stroke("や").to(0f, 30f).to(20f, 30f).up())
    }

    @Test
    fun outputsAreKeyCodeSequences() {
        val s = stroke("か").to(-30f, 0f).to(-30f, 20f)
        assertEquals(KeyAction.MozcSequence(intArrayOf('a'.code, '['.code)), s.engine.release(s.time + 100).action)
    }

    @Test
    fun shallowBendIsNotATurn() {
        // A thumb arc that bends less than 45° stays in the first segment.
        assertEquals("き", stroke("か").to(-40f, 0f).to(-60f, 10f).to(-75f, 20f).up())
    }

    @Test
    fun turnTowardNoTargetIsIgnored() {
        // き has no target above it.
        assertEquals("き", stroke("か").to(-30f, 0f).to(-30f, -20f).up())
    }

    @Test
    fun movingBackUndoesOneTurn() {
        assertEquals("き", stroke("か").to(-30f, 0f).to(-30f, 20f).to(-30f, 0f).up())
    }

    @Test
    fun movingBackToTheStartIsATap() {
        assertEquals("か", stroke("か").to(-30f, 0f).to(0f, 0f).up())
    }

    @Test
    fun firstDirectionCanBeReaimed() {
        // Without a turn target that way, pulling farther out in another sector
        // re-aims the first direction, as the plain flick does.
        assertEquals("く", stroke("か").to(-30f, 0f).to(-30f, -50f).up())
    }

    @Test
    fun turnJustBeforeLiftingIsIgnored() {
        // The turn is recognized on the last point; lifting 20 ms later rolls it back...
        assertEquals("き", stroke("か").to(-30f, 0f).to(-30f, 16f).up(afterMs = 20))
        // ...but not when the finger rested on it a little longer.
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-30f, 16f).up(afterMs = 60))
        // Very fast plain flicks are never rolled back.
        assertEquals("き", stroke("か").to(-20f, 0f).up(afterMs = 1))
    }

    @Test
    fun anotherFingerCommitsWithoutRollback() {
        val s = stroke("か").to(-30f, 0f).to(-30f, 16f)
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
}
