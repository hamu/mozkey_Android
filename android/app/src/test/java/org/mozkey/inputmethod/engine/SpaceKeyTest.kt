package org.mozkey.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozkey.inputmethod.engine.SpaceKey.Effect
import org.mozkey.inputmethod.engine.SpaceKey.MozcForm
import org.mozkey.inputmethod.engine.SpaceKey.Route
import org.mozkey.inputmethod.settings.SpaceWidth

/** The 空白 key and its width setting (design notes space-width-design.md). */
class SpaceKeyTest {

    @Test
    fun fullKeepsMozcDefault() {
        // FUNDAMENTAL_INPUT_MODE, the value before the setting existed (not FULL_WIDTH).
        assertEquals(MozcForm.FOLLOW_INPUT_MODE, SpaceKey.mozcForm(SpaceWidth.FULL))
        assertEquals(MozcForm.HALF_WIDTH, SpaceKey.mozcForm(SpaceWidth.HALF))
    }

    @Test
    fun kanaGoesThroughMozc() {
        assertEquals(Route.MOZC, SpaceKey.route(kanaMode = true, engineReady = true))
    }

    @Test
    fun otherKeyboardsAndNoEngineCommitHalfWidth() {
        assertEquals(Route.DIRECT_HALF, SpaceKey.route(kanaMode = false, engineReady = true))
        assertEquals(Route.DIRECT_HALF, SpaceKey.route(kanaMode = false, engineReady = false))
        assertEquals(Route.DIRECT_HALF, SpaceKey.route(kanaMode = true, engineReady = false))
    }

    @Test
    fun composingAlwaysConverts() {
        // Convert / ConvertNext: the width setting must not change it.
        for (width in SpaceWidth.entries) {
            assertEquals(Effect.CONVERT, SpaceKey.effect(width, kanaMode = true, engineReady = true, composing = true))
        }
    }

    @Test
    fun nothingComposedFollowsTheSetting() {
        assertEquals(
            Effect.FULL_WIDTH_SPACE,
            SpaceKey.effect(SpaceWidth.FULL, kanaMode = true, engineReady = true, composing = false),
        )
        assertEquals(
            Effect.HALF_WIDTH_SPACE,
            SpaceKey.effect(SpaceWidth.HALF, kanaMode = true, engineReady = true, composing = false),
        )
    }

    @Test
    fun alphabetAndSymbolIgnoreTheSetting() {
        for (width in SpaceWidth.entries) {
            for (composing in listOf(false, true)) {
                assertEquals(
                    Effect.HALF_WIDTH_SPACE,
                    SpaceKey.effect(width, kanaMode = false, engineReady = true, composing = composing),
                )
            }
        }
    }

    @Test
    fun noEngineIsHalfWidthAsBefore() {
        for (width in SpaceWidth.entries) {
            assertEquals(
                Effect.HALF_WIDTH_SPACE,
                SpaceKey.effect(width, kanaMode = true, engineReady = false, composing = false),
            )
        }
    }
}
