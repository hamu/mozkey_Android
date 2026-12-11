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
        keyHeight = 54f, // keys are about 78 × 54 dp (see §13.11 below)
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

    /** The same key with the numbers setting off (§16.9-6). */
    private fun strokeWithoutNumbers(key: String) = Stroke(keys.getValue(key).turnRootWithoutNumbers!!)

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
        // お段: down, then down-right toward the ゛ corner (design notes §14.9-1).
        assertEquals("ご", stroke("か").to(0f, 30f).to(20f, 50f).up())
    }

    @Test
    fun handakutenTurns() {
        assertEquals("ぱ", stroke("は").to(-25f, -25f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-45f, -15f).up())
        // う段: up, then up-right toward the ゜ corner (§14.9-3).
        assertEquals("ぷ", stroke("は").to(0f, -30f).to(20f, -50f).up())
        assertEquals("ぺ", stroke("は").to(30f, 0f).to(30f, -20f).up())
        // お段: down, then down-left toward the ゜ corner (§14.9-2).
        assertEquals("ぽ", stroke("は").to(0f, 30f).to(-20f, 50f).up())
    }

    @Test
    fun smallKanaTurns() {
        assertEquals("ぁ", stroke("あ").to(25f, -25f).up())
        assertEquals("ぃ", stroke("あ").to(-30f, 0f).to(-45f, 15f).up())
        assertEquals("ぅ", stroke("あ").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("ゔ", stroke("あ").to(0f, -30f).to(20f, -50f).up())
        assertEquals("ぇ", stroke("あ").to(30f, 0f).to(30f, 20f).up())
        assertEquals("ぉ", stroke("あ").to(0f, 30f).to(20f, 50f).up())
        assertEquals("ゃ", stroke("や").to(25f, -25f).up())
        assertEquals("ょ", stroke("や").to(0f, 30f).to(20f, 50f).up())
    }

    @Test
    fun outputsAreKeyCodeSequences() {
        val s = stroke("か").to(-30f, 0f).to(-45f, 15f)
        assertEquals(KeyAction.MozcSequence(intArrayOf('a'.code, '['.code)), s.engine.release(s.time + 100).action)
    }

    @Test
    fun shallowBendIsNotATurn() {
        // A thumb arc that bends away from every target stays in the first segment.
        assertEquals("け", stroke("か").to(40f, 0f).to(60f, 10f).to(75f, 20f).up())
        // With the cell rules (every first direction since Phase 4) the limit is 25°
        // from the actual heading.
        assertEquals("き", stroke("か").to(-40f, 0f).to(-60f, 8f).to(-75f, 16f).up())
        assertEquals("こ", stroke("か").to(0f, 40f).to(8f, 60f).to(16f, 75f).up())
    }

    @Test
    fun turnTowardNoTargetIsIgnored() {
        // い (あ行) has no target above it.
        assertEquals("い", stroke("あ").to(-30f, 0f).to(-30f, -20f).up())
        // け has no target above it. (Stays clear of が's diagonal sector, 45° ± 15°,
        // so the first direction is not re-aimed.)
        assertEquals("け", stroke("か").to(40f, 0f).to(40f, -20f).up())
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

    /**
     * ゃ is a place, not a lock (design notes §13.10): along the left–right line the
     * finger chooses by position — き on the left, the tap in the middle, きゃ only once
     * it has swiped all the way over to the right side.
     */
    @Test
    fun smallYaIsReachedBySwipingAllTheWayRight() {
        assertEquals("きゃ", stroke("か").to(-30f, 0f).to(30f, 0f).up())
        assertEquals("きゃ", stroke("か").to(-50f, 0f).to(40f, 0f).up())
        assertEquals("しゃ", stroke("さ").to(-30f, 0f).to(30f, 0f).up())
        assertEquals("ひゃ", stroke("は").to(-30f, 0f).to(30f, 0f).up())
        // Moving right only a little is not ゃ: still き, or the tap once in the middle.
        assertEquals("き", stroke("か").to(-50f, 0f).to(-30f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(-20f, 0f).up())
        assertEquals("か", stroke("か").to(-50f, 0f).to(-10f, 0f).up())
        assertEquals("か", stroke("か").to(-50f, 0f).to(10f, 0f).up())
    }

    /** Regression (§13.10): a long left flick then down is きょ, never きゃ. */
    @Test
    fun longLeftFlickThenDownIsKyo() {
        // Longer than the former lock distance (18 + 14.4).
        assertEquals("きょ", stroke("か").to(-50f, 0f).to(-50f, 25f).up())
        assertEquals("きょ", stroke("か").to(-40f, 0f).to(-40f, 25f).up())
        // The thumb drifts right before going down (this used to select ゃ).
        assertEquals("きょ", stroke("か").to(-50f, 0f).to(-36f, 4f).to(-36f, 25f).up())
        assertEquals("きょ", stroke("か").to(-50f, 0f).to(-38f, 25f).up())
        assertEquals("きゅ", stroke("か").to(-50f, 0f).to(-36f, -4f).to(-36f, -25f).up())
    }

    /** Regression (§13.10): a long left flick moved back to the middle is the tap. */
    @Test
    fun longLeftFlickBackToTheMiddleIsTheTap() {
        assertEquals("か", stroke("か").to(-50f, 0f).to(0f, 0f).up())
        assertEquals("か", stroke("か").to(-40f, 0f).to(0f, 0f).up())
        assertEquals("か", stroke("か").to(-80f, 0f).to(3f, -2f).up())
        assertEquals("は", stroke("は").to(-50f, 0f).to(0f, 0f).up())
    }

    // ---- §13.11: the key's flick grid stands for the cells after a left flick --------
    // Keys are about 78 × 54 dp: き's bubble is centered near (-80, 0), こ's near (0, 56).

    /** Regression (§13.11, android-build-9): from き slanting to where こ is = きょ, not こ. */
    @Test
    fun slantingFromKiToKoIsKyo() {
        for (left in listOf(-30f, -50f, -80f)) {
            assertEquals("きょ", stroke("か").to(left, 0f).to(0f, 56f).up())
            assertEquals("きょ", stroke("か").to(left, 0f).to(0f, 40f).up())
        }
        // A thumb arc, passing close to the middle, overshooting.
        assertEquals("きょ", stroke("か").to(-80f, 0f).to(-40f, 10f).to(0f, 56f).up())
        assertEquals("きょ", stroke("か").to(-60f, 0f).to(-20f, 15f).to(0f, 56f).up())
        assertEquals("きょ", stroke("か").to(-80f, 0f).to(10f, 60f).up())
        assertEquals("きょ", stroke("か").to(-80f, 0f).to(0f, 56f).to(0f, 90f).up())
        // Passing the middle keeps き.
        assertEquals("きょ", stroke("か").to(-60f, 0f).to(0f, 0f).to(0f, 56f).up())
    }

    @Test
    fun slantingToKoIsYoOnEveryRow() {
        for ((key, expected) in listOf("さ" to "しょ", "た" to "ちょ", "な" to "にょ", "は" to "ひょ", "ま" to "みょ", "ら" to "りょ")) {
            assertEquals(expected, stroke(key).to(-50f, 0f).to(0f, 56f).up())
            assertEquals(expected, stroke(key).to(-80f, 0f).to(0f, 56f).up())
        }
    }

    @Test
    fun slantingToKuIsYu() {
        for (left in listOf(-30f, -50f, -80f)) {
            assertEquals("きゅ", stroke("か").to(left, 0f).to(0f, -56f).up())
        }
        assertEquals("しゅ", stroke("さ").to(-80f, 0f).to(0f, -56f).up())
        assertEquals("みゅ", stroke("ま").to(-50f, 0f).to(0f, -50f).up())
    }

    @Test
    fun liftingInTheMiddleIsStillTheTap() {
        for (left in listOf(-30f, -50f, -80f)) {
            assertEquals("か", stroke("か").to(left, 0f).to(0f, 0f).up())
        }
        assertEquals("か", stroke("か").to(-80f, 0f).to(0f, 56f).to(0f, 0f).up())
        assertEquals("か", stroke("か").to(-80f, 0f).to(0f, -56f).to(2f, 3f).up())
    }

    @Test
    fun smallYaStillNeedsTheWholeSwipe() {
        for (left in listOf(-30f, -50f, -80f)) {
            assertEquals("きゃ", stroke("か").to(left, 0f).to(40f, 0f).up())
            assertEquals("きゃ", stroke("か").to(left, 0f).to(78f, 0f).up())
        }
        assertEquals("き", stroke("か").to(-80f, 0f).to(-30f, 0f).up())
        assertEquals("か", stroke("か").to(-80f, 0f).to(10f, 0f).up())
    }

    @Test
    fun plainDownFlickIsStillKo() {
        assertEquals("こ", stroke("か").to(0f, 56f).up())
        assertEquals("こ", stroke("か").to(3f, 40f).up())
        assertEquals("く", stroke("か").to(0f, -56f).up())
        assertEquals("け", stroke("か").to(56f, 0f).up())
    }

    @Test
    fun voicedCellsByPlace() {
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, -56f).up())
        assertEquals("じょ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("びょ", stroke("は").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("ぴょ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(0f, 56f).up())
    }

    @Test
    fun longVowelAfterACellByPlace() {
        assertEquals("きょう", stroke("か").to(-80f, 0f).to(0f, 56f).to(-20f, 76f).up())
        assertEquals("きょう", stroke("か").to(-80f, 0f).to(0f, 56f).to(-25f, 56f).up())
        assertEquals("きゅう", stroke("か").to(-80f, 0f).to(0f, -56f).to(-25f, -56f).up())
        assertEquals("きゅう", stroke("か").to(-80f, 0f).to(0f, -56f).to(-20f, -76f).up())
        // Drifting on down-right is not "う".
        assertEquals("きょ", stroke("か").to(-80f, 0f).to(0f, 56f).to(5f, 70f).up())
    }

    @Test
    fun cellsByPlaceCanBeSwitched() {
        assertEquals("きゅ", stroke("か").to(-80f, 0f).to(0f, 56f).to(0f, -56f).up())
        assertEquals("きゃ", stroke("か").to(-80f, 0f).to(0f, 56f).to(60f, 0f).up())
        assertEquals("き", stroke("か").to(-80f, 0f).to(0f, 56f).to(-80f, 0f).up())
    }

    @Test
    fun smallYaCanBeLeftAgain() {
        // From ゃ back to the middle = tap, back to the left = き, right again = ゃ.
        assertEquals("か", stroke("か").to(-30f, 0f).to(30f, 0f).to(0f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(30f, 0f).to(-30f, 0f).up())
        assertEquals("きゃ", stroke("か").to(-30f, 0f).to(30f, 0f).to(0f, 0f).to(30f, 0f).up())
        // Passing the middle keeps き (§13.11): up from there is ゅ, not く.
        assertEquals("きゅ", stroke("か").to(-30f, 0f).to(0f, 0f).to(0f, -30f).up())
        // From ゃ on into the area above the key is ゅ (the flick grid), and the
        // up-left approach is not taken for "う".
        assertEquals("きゅ", stroke("か").to(-30f, 0f).to(30f, 0f).to(0f, -40f).up())
        assertEquals("きゃ", stroke("か").to(-30f, 0f).to(30f, 0f).to(40f, -20f).up())
    }

    @Test
    fun smallYaWhenTheMiddleIsSkipped() {
        // Sparse touch points can jump over the tap box; the far side is still ゃ, not け.
        val s = stroke("か").to(-30f, 0f)
        s.engine.move(30f, 0f, s.time + 8)
        assertEquals("きゃ", s.engine.release(s.time + 108).output)
        val back = stroke("か").to(-30f, 0f).to(30f, 0f)
        back.engine.move(-30f, 0f, back.time + 8)
        assertEquals("き", back.engine.release(back.time + 108).output)
    }

    @Test
    fun withoutSmallYaTheFarSideReaims() {
        // い (あ行) has no ゃ: left then far right re-aims to え, as before.
        assertEquals("え", stroke("あ").to(-30f, 0f).to(30f, 0f).up())
        assertEquals("あ", stroke("あ").to(-40f, 0f).to(0f, 0f).up())
        // Other rows are untouched: right then far left re-aims to き.
        assertEquals("き", stroke("か").to(30f, 0f).to(-30f, 0f).up())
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
        // ゃ is a place after ぎ too (§13.11): all the way right; a short move right stays ぎ.
        assertEquals("ぎゃ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(40f, 0f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 20f).up())
        // ょ after ぎ only where こ is (§13.13), then "う" down-left.
        assertEquals("ぎょう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(-15f, 71f).up())
        assertEquals("ぎゅう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, -5f).to(-70f, -5f).up())
        assertEquals("じょ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("ぢゃ", stroke("た").to(-30f, 0f).to(-50f, 20f).to(40f, 0f).up())
        assertEquals("ぴょう", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-50f, 5f).to(-65f, 20f).up())
    }

    // ---- §13.12 (android-build-16): below a corner, a cell needs the cell itself -----

    /** Regression: ぎ, then a little to the right, stays ぎ (it used to be ぎょ). */
    @Test
    fun voicedCornerThenALittleRightStaysTheCorner() {
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 20f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-20f, 22f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-40f, 22f).to(-20f, 22f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 25f).to(-25f, 25f).up())
        // Slightly down as well, just below the key's edge but still left of where こ is.
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 25f).to(-30f, 31f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-55f, 30f).to(-25f, 30f).up())
        assertEquals("じ", stroke("さ").to(-30f, 0f).to(-40f, 22f).to(-20f, 22f).up())
        assertEquals("び", stroke("は").to(-30f, 0f).to(-40f, 22f).to(-20f, 22f).up())
        assertEquals("ぢ", stroke("た").to(-30f, 0f).to(-40f, 22f).to(-20f, 22f).up())
        // ぴ is the mirror image: a little right is not ぴゅ.
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-45f, -25f).to(-25f, -25f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-20f, -22f).up())
    }

    /** ぎ, then on to where こ is = ぎょ (as the original: ぎ, then down to な). */
    @Test
    fun voicedCornerThenToTheKoCellIsGyo() {
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-45f, 15f).to(0f, 56f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-45f, 25f).to(0f, 54f).up())
        assertEquals("ぎょ", stroke("か").to(-50f, 0f).to(-65f, 20f).to(0f, 56f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-20f, 30f).to(0f, 56f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(0f, 90f).up())
        // Once in, the cell keeps its quadrant; back to the corner's side is ぎ again.
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(-10f, 25f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(-50f, 20f).up())
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(0f, -56f).up())
        assertEquals("ぴゅ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(0f, -56f).up())
    }

    // ---- §13.13 (android-build-18): below a corner, the cell's rectangle -------------

    /** Regression: ぎ, then a little down, stays ぎ (it used to be ぎょ by turning down). */
    @Test
    fun voicedCornerThenALittleDownStaysTheCorner() {
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 35f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-45f, 45f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-40f, 50f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-41f, 11f).to(-41f, 40f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 25f).to(-40f, 60f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 80f).up())
        assertEquals("じ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).up())
        assertEquals("び", stroke("は").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).up())
        assertEquals("ぢ", stroke("た").to(-30f, 0f).to(-50f, 20f).to(-50f, 45f).up())
        // ぴ is the mirror image: a little up is not ぴゅ.
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-50f, -45f).up())
        // Down, then right, but not yet below the key itself.
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 40f).to(-25f, 40f).up())
    }

    /** ぎ, then right along the bottom to below the key (where こ is) = ぎょ. */
    @Test
    fun voicedCornerThenRightBelowTheKeyIsGyo() {
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 40f).to(0f, 40f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 40f).to(-15f, 40f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 35f).up())
        assertEquals("じょ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(-50f, 40f).to(0f, 40f).up())
        assertEquals("びょ", stroke("は").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).up())
        assertEquals("ぎょう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-50f, 40f).to(0f, 40f).to(-15f, 55f).up())
        assertEquals("ぴゃ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(40f, 0f).up())
        assertEquals("ぴょ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(0f, 56f).up())
    }

    /** ゃ after ぎ needs where け is too; crossing the tap box on the way keeps ぎ in mind. */
    @Test
    fun voicedSmallYaNeedsTheKeCell() {
        assertEquals("ぎゃ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(60f, 0f).up())
        assertEquals("ぎゃ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(35f, 1f).up())
        assertEquals("か", stroke("か").to(-30f, 0f).to(-50f, 20f).to(20f, 4.4f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(20f, 4.4f).to(0f, 56f).up())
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

    // ---- §13.14 (android-build-19): once ぎ, never back to き on the way ---------------

    /** Regression: ぎ, then a little up-right (past where the turn happened) stays ぎ, never きゅ. */
    @Test
    fun voicedCornerThenALittleUpRightStaysTheCorner() {
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-42f, 12f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-38f, 8f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-45f, 15f).to(-35f, 5f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(-25f, -12f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(-28f, -22f).up())
        assertEquals("じ", stroke("さ").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(-25f, -12f).up())
        // ぴ is the mirror image: a little down-right is not ひょ.
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-38f, -8f).up())
        assertEquals("ぴ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-30f, 0f).to(-25f, 12f).up())
    }

    /** ぎ, then up-right on to where く is = ぎゅ, also through where the turn happened. */
    @Test
    fun voicedCornerThroughTheTurnPointToTheKuCellIsGyu() {
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, -56f).up())
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-35f, -5f).to(-5f, -45f).up())
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, -10f).to(-10f, -40f).up())
        assertEquals("ぎゅ", stroke("か").to(-50f, 0f).to(-65f, 20f).to(-50f, 0f).to(0f, -56f).up())
        assertEquals("ぎゅ", stroke("か").to(-30f, 0f).to(-45f, 15f).to(0f, -40f).up())
        assertEquals("ぎゅう", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, -56f).to(-25f, -56f).up())
        assertEquals("びゅ", stroke("は").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, -56f).up())
        assertEquals("ぢゅ", stroke("た").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, -56f).up())
        // The other cells too: not きゃ / きょ.
        assertEquals("ぎゃ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(40f, 0f).up())
        assertEquals("ぎょ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, 56f).up())
    }

    /** ぴ, then down-right on to where こ is = ぴょ, also through where the turn happened. */
    @Test
    fun semiVoicedCornerThroughTheTurnPointToTheKoCellIsPyo() {
        assertEquals("ぴょ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-30f, 0f).to(0f, 56f).up())
        assertEquals("ぴょ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-35f, 5f).to(-5f, 45f).up())
        assertEquals("ぴょ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-30f, 10f).to(-10f, 40f).up())
        assertEquals("ぴょ", stroke("は").to(-50f, 0f).to(-65f, -20f).to(-50f, 0f).to(0f, 56f).up())
        assertEquals("ぴょう", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-30f, 0f).to(0f, 56f).to(-15f, 71f).up())
    }

    /**
     * Back to き only in き's own cell (left of the key, in the row where the turn
     * happened), and only while there: leaving it again is ぎ, and the tap box is the
     * tap as before.
     */
    @Test
    fun voicedCornerBackToTheParentCell() {
        assertEquals("き", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(-45f, 15f).to(-30f, 0f).up())
        assertEquals("き", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-28f, 2f).up())
        assertEquals("き", stroke("か").to(-50f, 0f).to(-70f, 20f).to(-50f, 0f).up())
        assertEquals("ひ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-30f, 0f).up())
        assertEquals("ひ", stroke("は").to(-30f, 0f).to(-50f, -20f).to(-28f, -2f).up())
        // Where the turn happened inside the key's own area: not き's cell, stays ぎ.
        assertEquals("ぎ", stroke("か").to(-20f, 0f).to(-32f, 12f).to(-20f, 0f).up())
        // Out of き's cell again = ぎ.
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(-50f, 20f).up())
        // The tap box: lifting there is the tap; passing it keeps ぎ.
        assertEquals("か", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 0f).up())
        assertEquals("か", stroke("か").to(-30f, 0f).to(-50f, 20f).to(-30f, 0f).to(0f, 0f).up())
        assertEquals("ぎ", stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 0f).to(-40f, 10f).up())
    }

    @Test
    fun cellSelectionJustBeforeLiftingIsIgnored() {
        assertEquals("きょ", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-48f, 25f).up(afterMs = 30))
        assertEquals("きょう", stroke("か").to(-30f, 0f).to(-30f, 25f).to(-48f, 25f).up(afterMs = 100))
    }

    @Test
    fun youonOutputsAreKeyCodeSequences() {
        // ぎょう: ぎ, then on to where こ is (§13.13), then "う" down-left.
        val s = stroke("か").to(-30f, 0f).to(-50f, 20f).to(0f, 56f).to(-15f, 71f)
        val expected = "a[^`;".map { it.code }.toIntArray()
        assertEquals(KeyAction.MozcSequence(expected), s.engine.release(s.time + 100).action)
    }

    // ---- 連母音・外来音 (Phase 4, design notes §14) -------------------------------------
    // "う" is a place (§14.10): the right cell in the key's own row, where け is, as in
    // the official figures, and the column on past it away from the first direction
    // (§14.11). Keys are about 78 × 54 dp: こ's bubble is centered near
    // (0, 56), く's near (0, -56), け's near (78, 0); ご's corner is near (39, 83), ぐ's
    // near (-39, -83).

    /** こう = down, then slanting up-right to where け is (§14.10). */
    @Test
    fun renboinOfTheODanByPlace() {
        assertEquals("こう", stroke("か").to(0f, 56f).to(78f, 0f).up())
        assertEquals("こう", stroke("か").to(0f, 30f).to(60f, 0f).up())
        assertEquals("こう", stroke("か").to(0f, 40f).to(50f, 10f).up())
        assertEquals("こう", stroke("か").to(0f, 56f).to(78f, 0f).to(90f, -5f).up())
        // A short down flick: the way to け crosses the tap box and keeps こ.
        assertEquals("こう", stroke("か").to(0f, 25f).to(60f, 0f).up())
        for ((key, expected) in listOf(
            "あ" to "おう", "さ" to "そう", "た" to "とう", "な" to "のう", "は" to "ほう",
            "ま" to "もう", "や" to "よう", "ら" to "ろう",
        )) {
            assertEquals(expected, stroke(key).to(0f, 56f).to(78f, 0f).up())
        }
        // Off the け cell again = こ; lifting in the middle = the tap.
        assertEquals("こ", stroke("か").to(0f, 56f).to(78f, 0f).to(0f, 56f).up())
        assertEquals("か", stroke("か").to(0f, 56f).to(78f, 0f).to(0f, 0f).up())
    }

    /** ごう = down, the down-right corner (ご), then up the right side (§14.10). */
    @Test
    fun voicedRenboinOfTheODanByPlace() {
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(39f, 10f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(30f, 0f).up())
        assertEquals("ごう", stroke("か").to(0f, 30f).to(20f, 50f).to(30f, 0f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(78f, 83f).to(78f, 0f).up())
        // The owner's description: か → な → (the ご corner toward) は → さ.
        assertEquals("ごう", stroke("か").to(0f, 56f).to(30f, 75f).to(78f, 60f).to(78f, 0f).up())
        assertEquals("ぞう", stroke("さ").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
        assertEquals("どう", stroke("た").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
        assertEquals("ぼう", stroke("は").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
        // ご itself is unchanged; back down off the け cell = ご again.
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).up())
        assertEquals("ご", stroke("か").to(0f, 30f).to(20f, 50f).up())
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).to(78f, 83f).up())
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 0f).to(45f, 60f).up())
        // Back to where the turn happened = こ.
        assertEquals("こ", stroke("か").to(0f, 30f).to(20f, 50f).to(0f, 31f).up())
        // No "う" below a small kana (ぉ).
        assertEquals("ぉ", stroke("あ").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
    }

    /** ぐう = up, the up-left corner (ぐ), then across to the right (§14.10). */
    @Test
    fun renboinOfTheUDanByPlace() {
        assertEquals("くう", stroke("か").to(0f, -56f).to(78f, 0f).up())
        assertEquals("くう", stroke("か").to(0f, -30f).to(20f, -10f).up())
        for ((key, expected) in listOf(
            "あ" to "うう", "さ" to "すう", "た" to "つう", "な" to "ぬう", "は" to "ふう",
            "ま" to "むう", "や" to "ゆう", "ら" to "るう",
        )) {
            assertEquals(expected, stroke(key).to(0f, -56f).to(78f, 0f).up())
        }
        // The way from ぐ to け crosses where the turn happened (and runs opposite to
        // ぐ): it is still ぐう, not くう.
        assertEquals("ぐう", stroke("か").to(0f, -56f).to(-39f, -83f).to(78f, 0f).up())
        assertEquals("ぐう", stroke("か").to(0f, -56f).to(-39f, -83f).to(78f, -20f).up())
        assertEquals("ぐう", stroke("か").to(0f, -56f).to(-39f, -70f).to(60f, -10f).up())
        // ...also through the middle.
        assertEquals("ぐう", stroke("か").to(0f, -30f).to(-25f, -30f).to(40f, 0f).up())
        assertEquals("ずう", stroke("さ").to(0f, -56f).to(-39f, -83f).to(78f, 0f).up())
        assertEquals("づう", stroke("た").to(0f, -56f).to(-39f, -83f).to(78f, 0f).up())
        assertEquals("ぶう", stroke("は").to(0f, -56f).to(-39f, -83f).to(78f, 0f).up())
        // ぐ itself is unchanged, and lifting at the turn point still undoes it.
        assertEquals("ぐ", stroke("か").to(0f, -56f).to(-39f, -83f).up())
        assertEquals("ぐ", stroke("か").to(0f, -30f).to(-20f, -30f).up())
        assertEquals("く", stroke("か").to(0f, -30f).to(-25f, -30f).to(0f, -30f).up())
        assertEquals("く", stroke("か").to(0f, -56f).to(-39f, -83f).to(0f, -56f).up())
    }

    /** ぽう・ぷう: the same place after the ゜ corners (ぽ down-left, ぷ up-right). */
    @Test
    fun semiVoicedRenboinByPlace() {
        assertEquals("ぽう", stroke("は").to(0f, 56f).to(-39f, 83f).to(78f, 0f).up())
        assertEquals("ぽう", stroke("は").to(0f, 30f).to(-20f, 50f).to(50f, 5f).up())
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-39f, 83f).up())
        assertEquals("ほ", stroke("は").to(0f, 56f).to(-39f, 83f).to(0f, 56f).up())
        assertEquals("ぷう", stroke("は").to(0f, -56f).to(39f, -83f).to(78f, 0f).up())
        assertEquals("ぷう", stroke("は").to(0f, -30f).to(20f, -50f).to(40f, -10f).up())
        assertEquals("ぷ", stroke("は").to(0f, -56f).to(39f, -83f).up())
        assertEquals("ぷ", stroke("は").to(0f, -30f).to(20f, -50f).up())
        assertEquals("ゔ", stroke("あ").to(0f, -30f).to(20f, -50f).up())
        // No "う" below ゔ (§14.2.4).
        assertEquals("ゔ", stroke("あ").to(0f, -56f).to(39f, -83f).to(78f, 0f).up())
    }

    /**
     * Regression (§14.11, android-build-13): "う" is the right column, not a band in the
     * key's row. Going on past the row away from the first direction keeps it, as in
     * the original (か → な → は → さ, then on up, is still ごう).
     */
    @Test
    fun renboinIsKeptWhenOvershooting() {
        // ご → up the right side → on up past the key's row.
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 0f).to(45f, -60f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(30f, 75f).to(78f, 60f).to(78f, 0f).to(78f, -80f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(39f, 10f).to(30f, -100f).up())
        assertEquals("ごう", stroke("か").to(0f, 30f).to(20f, 50f).to(30f, 0f).to(35f, -50f).up())
        assertEquals("ぞう", stroke("さ").to(0f, 56f).to(39f, 83f).to(45f, 0f).to(45f, -60f).up())
        assertEquals("ぼう", stroke("は").to(0f, 56f).to(39f, 83f).to(45f, 0f).to(45f, -60f).up())
        assertEquals("ぽう", stroke("は").to(0f, 56f).to(-39f, 83f).to(78f, 0f).to(78f, -60f).up())
        // こう → on up.
        assertEquals("こう", stroke("か").to(0f, 56f).to(78f, 0f).to(78f, -80f).up())
        assertEquals("こう", stroke("か").to(0f, 30f).to(60f, 0f).to(60f, -60f).up())
        assertEquals("そう", stroke("さ").to(0f, 56f).to(78f, 0f).to(78f, -80f).up())
        // The う段, the other way round: くう / ぐう / ぷう → on down.
        assertEquals("くう", stroke("か").to(0f, -56f).to(78f, 0f).to(78f, 80f).up())
        assertEquals("くう", stroke("か").to(0f, -30f).to(60f, 0f).to(60f, 60f).up())
        assertEquals("ぐう", stroke("か").to(0f, -56f).to(-39f, -83f).to(78f, 0f).to(78f, 80f).up())
        assertEquals("ぷう", stroke("は").to(0f, -56f).to(39f, -83f).to(78f, 0f).to(78f, 80f).up())
        // Near the middle column it is not the right column: back up to く.
        assertEquals("く", stroke("か").to(0f, 56f).to(10f, -60f).up())
        assertEquals("く", stroke("か").to(0f, 56f).to(78f, 0f).to(20f, -60f).up())
    }

    /**
     * The corner side is unchanged (§14.11): half a key height from the key's middle
     * toward the first direction, the corner (ご below, ぐ / ぷ above) takes over again.
     */
    @Test
    fun renboinColumnEndsAtTheCorner() {
        // Up the right side from ご: ご → ごう once in the key's row, and back.
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 30f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 24f).up())
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, -60f).to(45f, 40f).up())
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(45f, -60f).to(45f, 40f).to(45f, -20f).up())
        assertEquals("こ", stroke("か").to(0f, 56f).to(78f, 0f).to(78f, 40f).up())
        // The う段: up past the row toward the corner is off "う" again.
        assertEquals("ぐ", stroke("か").to(0f, -56f).to(-39f, -83f).to(78f, 0f).to(78f, -40f).up())
        assertEquals("く", stroke("か").to(0f, -56f).to(78f, 0f).to(78f, -40f).up())
    }

    /**
     * "う" is no longer reached by bending (§14.10): a bend to the right that stays in
     * the row of こ / く is not こう / くう. By the official layout the け cell is the
     * only place of "う", so these now type the plain kana, or the あ段 diagonal (が)
     * where the finger ends in its sector, as before Phase 4.
     */
    @Test
    fun lowBendsAreNotRenboin() {
        assertEquals("こ", stroke("か").to(0f, 30f).to(25f, 30f).up())
        assertEquals("こ", stroke("か").to(0f, 30f).to(20f, 30f).up())
        assertEquals("こ", stroke("か").to(0f, 56f).to(40f, 56f).up())
        // Even far right below the け cell (where は is): こ, not こう nor a re-aimed け.
        assertEquals("こ", stroke("か").to(0f, 56f).to(78f, 56f).up())
        // Only going on up into the け cell makes it こう.
        assertEquals("こう", stroke("か").to(0f, 56f).to(78f, 56f).to(78f, 0f).up())
        assertEquals("お", stroke("あ").to(0f, 30f).to(20f, 30f).up())
        assertEquals("よ", stroke("や").to(0f, 30f).to(20f, 30f).up())
        assertEquals("く", stroke("か").to(0f, -56f).to(25f, -56f).up())
        assertEquals("が", stroke("か").to(0f, -30f).to(25f, -30f).up())
        assertEquals("ば", stroke("は").to(0f, -30f).to(20f, -30f).up())
        assertEquals("ぁ", stroke("あ").to(0f, -30f).to(20f, -30f).up())
        // Straight left after a down flick, in the row of ほ: not the digit (its place is
        // the き cell, Phase 5), nor ぽ.
        assertEquals("ほ", stroke("は").to(0f, 30f).to(-20f, 30f).up())
    }

    /** Regression (§14.2.3): moving back to the middle after a long flick is the tap, not "う". */
    @Test
    fun longFlickBackToTheMiddleIsStillTheTap() {
        assertEquals("か", stroke("か").to(0f, -60f).to(0f, 0f).up())
        assertEquals("か", stroke("か").to(0f, -60f).to(8f, 0f).up())
        assertEquals("か", stroke("か").to(0f, 60f).to(0f, 0f).up())
        assertEquals("は", stroke("は").to(0f, -60f).to(0f, 0f).up())
    }

    @Test
    fun renboinJustBeforeLiftingIsIgnored() {
        // The け cell is entered on the last point.
        assertEquals("こ", stroke("か").to(0f, 56f).to(38f, 30f).to(40f, 25f).up(afterMs = 20))
        assertEquals("こう", stroke("か").to(0f, 56f).to(38f, 30f).to(40f, 25f).up(afterMs = 60))
        assertEquals("ご", stroke("か").to(0f, 56f).to(39f, 83f).to(40f, 30f).to(40f, 25f).up(afterMs = 20))
        assertEquals("ごう", stroke("か").to(0f, 56f).to(39f, 83f).to(40f, 30f).to(40f, 25f).up(afterMs = 60))
        // Crossing ぐ's turn point on the way: a slip gives ぐ back, not く.
        assertEquals("ぐ", stroke("か").to(0f, -56f).to(-39f, -83f).to(38f, -28f).to(40f, -25f).up(afterMs = 20))
        assertEquals("ぐう", stroke("か").to(0f, -56f).to(-39f, -83f).to(38f, -28f).to(40f, -25f).up(afterMs = 60))
    }

    @Test
    fun renboinOutputsAreKeyCodeSequences() {
        val s = stroke("か").to(0f, 56f).to(39f, 83f).to(45f, 0f)
        assertEquals(KeyAction.MozcSequence("|[;".map { it.code }.toIntArray()), s.engine.release(s.time + 100).action)
    }

    /** 外来音 A (§14.4.4, §14.9-4): てぃ = right then up, でぃ = right, down, then right. */
    @Test
    fun foreignSounds() {
        assertEquals("てぃ", stroke("た").to(30f, 0f).to(30f, -25f).up())
        assertEquals("で", stroke("た").to(30f, 0f).to(30f, 25f).up())
        assertEquals("でぃ", stroke("た").to(30f, 0f).to(30f, 25f).to(55f, 25f).up())
        // Only on た: け has nothing above it (clear of が's diagonal sector, as above).
        assertEquals("け", stroke("か").to(40f, 0f).to(40f, -20f).up())
        assertEquals("てぃ", stroke("た").to(40f, 0f).to(40f, -20f).up())
        val s = stroke("た").to(30f, 0f).to(30f, 25f).to(55f, 25f)
        assertEquals(KeyAction.MozcSequence("i[_`".map { it.code }.toIntArray()), s.engine.release(s.time + 100).action)
    }

    // ---- 数字 (Phase 5, design notes §16) ------------------------------------------------
    // The digit is a place (§16.2.1): the left cell in the key's own row, where き is (き's
    // bubble is centered near (-78, 0)), and the column on past it upward — the mirror
    // image of the お段 "う". ぽ's corner (は only) is near (-39, 83).

    /** 2 = down, then slanting up-left to where き is. */
    @Test
    fun numbersByPlace() {
        assertEquals("2", stroke("か").to(0f, 56f).to(-78f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 30f).to(-60f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 40f).to(-50f, 10f).up())
        // A short down flick: the way to き crosses the tap box and keeps こ.
        assertEquals("2", stroke("か").to(0f, 25f).to(-60f, 0f).up())
        for ((key, expected) in listOf(
            "あ" to "1", "さ" to "3", "た" to "4", "な" to "5", "は" to "6",
            "ま" to "7", "や" to "8", "ら" to "9", "わ" to "0",
        )) {
            assertEquals(expected, stroke(key).to(0f, 56f).to(-78f, 0f).up())
            assertEquals(expected, stroke(key).to(0f, 30f).to(-60f, 0f).up())
        }
    }

    /** No re-aim to き after a down flick (§16.9-4): low on the left stays こ, up into the き cell is 2. */
    @Test
    fun numbersNeedTheKeyRow() {
        assertEquals("こ", stroke("か").to(0f, 56f).to(-40f, 56f).up())
        assertEquals("こ", stroke("か").to(0f, 56f).to(-78f, 56f).up())
        assertEquals("こ", stroke("か").to(0f, 30f).to(-60f, 30f).up())
        assertEquals("2", stroke("か").to(0f, 56f).to(-78f, 56f).to(-78f, 0f).up())
        // The plain left flick is untouched.
        assertEquals("き", stroke("か").to(-30f, 0f).up())
        assertEquals("き", stroke("か").to(-78f, 0f).up())
    }

    /** Going on past the place keeps the digit: up, left, up-left (§16.2.4). */
    @Test
    fun numbersAreKeptWhenOvershooting() {
        assertEquals("2", stroke("か").to(0f, 56f).to(-78f, 0f).to(-78f, -80f).up())
        assertEquals("2", stroke("か").to(0f, 56f).to(-78f, 0f).to(-200f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 56f).to(-78f, 0f).to(-150f, -100f).up())
        assertEquals("6", stroke("は").to(0f, 56f).to(-78f, 0f).to(-78f, -80f).up())
        assertEquals("0", stroke("わ").to(0f, 56f).to(-78f, 0f).to(-78f, -80f).up())
    }

    /**
     * The column ends at the bottom of the key (§16.2.3): below it the digit is left
     * (こ again), and on は the down-left corner ぽ takes over as before.
     */
    @Test
    fun numbersEndAtTheKeyBottom() {
        assertEquals("こ", stroke("か").to(0f, 56f).to(-78f, 0f).to(-78f, 40f).up())
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-78f, 0f).to(-78f, 40f).to(-100f, 70f).up())
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-45f, 0f).to(-45f, 40f).to(-80f, 80f).up())
    }

    /** ぽ and 6 are apart (§16.2.3): ぽ by turning below the key, 6 by place in the key's row. */
    @Test
    fun numbersAndPo() {
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-39f, 83f).up())
        assertEquals("ぽ", stroke("は").to(0f, 30f).to(-20f, 50f).up())
        assertEquals("6", stroke("は").to(0f, 56f).to(-78f, 0f).up())
        // ぽ, then up into the left column: still ぽ (no digit below ぽ, §16.5).
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-39f, 83f).to(-45f, 0f).up())
        assertEquals("ぽ", stroke("は").to(0f, 56f).to(-39f, 83f).to(-45f, -60f).up())
        // ぽ undone (back the other way, or back to where the turn happened), then the column = 6.
        assertEquals("6", stroke("は").to(0f, 56f).to(-39f, 83f).to(-10f, 53f).to(-60f, 0f).up())
        assertEquals("6", stroke("は").to(0f, 56f).to(-39f, 83f).to(0f, 56f).to(-60f, 0f).up())
        // ぽう is unchanged.
        assertEquals("ぽう", stroke("は").to(0f, 56f).to(-39f, 83f).to(78f, 0f).up())
    }

    /**
     * From the corners on the right, a big move up-left undoes the corner (it runs
     * opposite to it) and the column then gives the digit: not promised by the design,
     * a consequence of the undo rule, pinned here (§16.2.3, §16.5).
     */
    @Test
    fun numbersAfterUndoingACorner() {
        assertEquals("2", stroke("か").to(0f, 56f).to(39f, 83f).to(-60f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 30f).to(20f, 50f).to(-50f, 0f).up())
        assertEquals("1", stroke("あ").to(0f, 56f).to(39f, 83f).to(-60f, 0f).up()) // from ぉ
        assertEquals("8", stroke("や").to(0f, 56f).to(39f, 83f).to(-60f, 0f).up()) // from ょ
    }

    /** Through the tap box, between the two places, and back to the tap. */
    @Test
    fun numbersAndTheOtherPlaces() {
        assertEquals("2", stroke("か").to(0f, 56f).to(0f, 0f).to(-60f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 56f).to(5f, 5f).to(-40f, -5f).up())
        assertEquals("こう", stroke("か").to(0f, 56f).to(-78f, 0f).to(78f, 0f).up())
        assertEquals("2", stroke("か").to(0f, 56f).to(78f, 0f).to(-78f, 0f).up())
        assertEquals("か", stroke("か").to(0f, 56f).to(-78f, 0f).to(0f, 0f).up())
    }

    @Test
    fun numberJustBeforeLiftingIsIgnored() {
        // The き cell is entered on the last point.
        assertEquals("こ", stroke("か").to(0f, 56f).to(-38f, 30f).to(-40f, 25f).up(afterMs = 20))
        assertEquals("2", stroke("か").to(0f, 56f).to(-38f, 30f).to(-40f, 25f).up(afterMs = 60))
    }

    @Test
    fun numberOutputIsSentAsIs() {
        val s = stroke("か").to(0f, 56f).to(-78f, 0f)
        assertEquals(KeyAction.MozcAsIs("2"), s.engine.release(s.time + 100).action)
        val w = stroke("わ").to(0f, 56f).to(-78f, 0f)
        assertEquals(KeyAction.MozcAsIs("0"), w.engine.release(w.time + 100).action)
    }

    /** わ's 0 (§16.9-2): を ん ー 〜 and the tap are what they were. */
    @Test
    fun zeroOnTheWaKey() {
        assertEquals("0", stroke("わ").to(0f, 56f).to(-78f, 0f).up())
        assertEquals("わ", stroke("わ").to(3f, 3f).up())
        assertEquals("を", stroke("わ").to(-30f, 0f).up())
        assertEquals("ん", stroke("わ").to(0f, -30f).up())
        assertEquals("ー", stroke("わ").to(30f, 0f).up())
        assertEquals("〜", stroke("わ").to(0f, 30f).up())
        assertEquals("〜", stroke("わ").to(0f, 56f).to(-40f, 56f).up())
        // 〜 has no "う": far right is a re-aimed ー, as with the plain flick.
        assertEquals("ー", stroke("わ").to(0f, 56f).to(78f, 0f).up())
        val key = keys.getValue("わ")
        val s = stroke("わ").to(-30f, 0f)
        assertSame(key.flicks[Key.LEFT]!!.action, s.engine.release(s.time + 100).action)
    }

    /**
     * The numbers setting off (§16.9-6): no trajectory gives a digit, the moves that
     * would are what they were in Phase 4, and わ has no tree at all.
     */
    @Test
    fun numbersOff() {
        assertEquals(null, keys.getValue("わ").turnRootWithoutNumbers)
        // Phase 4: a long move left after a down flick re-aims the first direction to き.
        assertEquals("き", strokeWithoutNumbers("か").to(0f, 56f).to(-78f, 0f).up())
        assertEquals("き", strokeWithoutNumbers("か").to(0f, 30f).to(-60f, 0f).up())
        assertEquals("こ", strokeWithoutNumbers("か").to(0f, 56f).to(-40f, 56f).up())
        assertEquals("ほ", strokeWithoutNumbers("は").to(0f, 56f).to(-39f, 83f).to(-10f, 53f).to(-60f, 0f).up())
        for (key in listOf("あ", "か", "さ", "た", "な", "は", "ま", "や", "ら")) {
            for (path in listOf(
                listOf(0f to 56f, -78f to 0f),
                listOf(0f to 30f, -60f to 0f),
                listOf(0f to 56f, -78f to 0f, -78f to -80f),
                listOf(0f to 56f, 39f to 83f, -60f to 0f),
                listOf(0f to 56f, 0f to 0f, -60f to 0f),
            )) {
                val s = strokeWithoutNumbers(key)
                for ((x, y) in path) s.to(x, y)
                val node = s.engine.release(s.time + 100)
                assertEquals("$key $path", false, node.action is KeyAction.MozcAsIs)
            }
        }
        // Everything else is unchanged with the setting off.
        assertEquals("こう", strokeWithoutNumbers("か").to(0f, 56f).to(78f, 0f).up())
        assertEquals("ごう", strokeWithoutNumbers("か").to(0f, 56f).to(39f, 83f).to(45f, 0f).up())
        assertEquals("ぽ", strokeWithoutNumbers("は").to(0f, 56f).to(-39f, 83f).up())
        assertEquals("きょ", strokeWithoutNumbers("か").to(-80f, 0f).to(0f, 56f).up())
    }
}
