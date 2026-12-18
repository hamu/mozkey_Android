package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.keyboard.KeyboardMode

/**
 * The kana keyboard: 12-key flick, QWERTY romaji, or アルテローマ字 (12-key romaji with
 * strokes from a consonant to a vowel). Stored as "flick" / "qwerty" / "arte".
 */
enum class KanaLayout(val stored: String, val mode: KeyboardMode) {
    FLICK("flick", KeyboardMode.KANA_FLICK),
    QWERTY("qwerty", KeyboardMode.KANA_QWERTY),
    ARTE("arte", KeyboardMode.KANA_ARTE);

    /**
     * The turn flick settings (turn flick, digits, trim) only act on the 12-key kana
     * flick keys; with the other layouts their rows are greyed out (owner's decision 12).
     */
    val turnSettingsApply: Boolean get() = this == FLICK

    /**
     * The trim flick setting row is active. Phase 1: only with the flick layout and the
     * turn flick on, as before. The trim flick on アルテ (also with the turn flick off,
     * owner's decision 8) comes with its implementation in Phase 3, which adds ARTE here.
     */
    fun trimSettingApplies(turnFlick: Boolean): Boolean = turnSettingsApply && turnFlick

    companion object {
        /**
         * Anything unknown (or missing) reads as [FLICK], the default before this
         * setting had more than two values; an older build reads "arte" as FLICK too.
         */
        fun fromStored(value: String?): KanaLayout = entries.firstOrNull { it.stored == value } ?: FLICK
    }
}
