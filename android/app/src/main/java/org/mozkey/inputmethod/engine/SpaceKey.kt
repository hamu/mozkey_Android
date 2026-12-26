package org.mozkey.inputmethod.engine

import org.mozkey.inputmethod.settings.SpaceWidth

/**
 * The 空白 key (design notes space-width-design.md).
 *
 * On the kana keyboards 空白 is Mozc's SPACE special key. Mozc's mobile keymap
 * (data/keymap/mobile.tsv) decides what it does from the session state Mozc itself
 * holds, so a key still on its way is judged correctly:
 *  - Composition: `Convert`; Conversion: `ConvertNext` (live conversion and a shown
 *    Zenz correction included). The width setting never changes these.
 *  - Precomposition: `InsertSpace`, whose width follows the config's
 *    `space_character_form`. Following the input mode (hiragana) gives a full-width
 *    space, committed by Mozc; HALF_WIDTH makes Mozc echo the key back unconsumed and
 *    the service commits " " itself (handleUnconsumed, the path ⌫ and ⏎ already use).
 *
 * The setting therefore only picks the config value ([mozcForm]); [route] is the
 * service's choice between Mozc and a direct commit, and [effect] is the resulting
 * behavior, kept here as one table so the specification is tested in one place.
 *
 * Plain Kotlin, no Android or protobuf dependencies, so it is unit-tested on the JVM.
 */
object SpaceKey {

    /** Mozc's `Config.FundamentalCharacterForm` values this client uses. */
    enum class MozcForm {
        /** FUNDAMENTAL_INPUT_MODE: Mozc's default, full-width in hiragana (as before). */
        FOLLOW_INPUT_MODE,

        /** FUNDAMENTAL_HALF_WIDTH. */
        HALF_WIDTH,
    }

    /**
     * [SpaceWidth.FULL] keeps Mozc's default rather than FUNDAMENTAL_FULL_WIDTH, so the
     * default setting is exactly the behavior before it existed (the user history
     * predictor and the zip code rewriter also read this value).
     */
    fun mozcForm(width: SpaceWidth): MozcForm = when (width) {
        SpaceWidth.FULL -> MozcForm.FOLLOW_INPUT_MODE
        SpaceWidth.HALF -> MozcForm.HALF_WIDTH
    }

    enum class Route {
        /** Sent to Mozc as the SPACE special key. */
        MOZC,

        /** " " committed straight to the editor (alphabet and symbol keyboards, no engine). */
        DIRECT_HALF,
    }

    fun route(kanaMode: Boolean, engineReady: Boolean): Route =
        if (kanaMode && engineReady) Route.MOZC else Route.DIRECT_HALF

    enum class Effect {
        /** Starts the conversion, or moves to the next candidate. */
        CONVERT,
        FULL_WIDTH_SPACE,
        HALF_WIDTH_SPACE,
    }

    /**
     * What a tap on 空白 does. [composing]: Mozc holds a composition (only possible
     * on the kana keyboards; the others commit it when they open).
     */
    fun effect(width: SpaceWidth, kanaMode: Boolean, engineReady: Boolean, composing: Boolean): Effect =
        when (route(kanaMode, engineReady)) {
            Route.DIRECT_HALF -> Effect.HALF_WIDTH_SPACE
            Route.MOZC -> when {
                composing -> Effect.CONVERT
                mozcForm(width) == MozcForm.HALF_WIDTH -> Effect.HALF_WIDTH_SPACE
                else -> Effect.FULL_WIDTH_SPACE
            }
        }
}
