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

    /** The アルテ stroke setting (syllable / word, design §17) acts on アルテ only; greyed out otherwise. */
    val arteSettingsApply: Boolean get() = this == ARTE

    /**
     * The trim flick setting row is active: with the flick layout while the turn flick
     * is on (as before), and with アルテ whatever the turn flick setting (owner's
     * decision 8, Phase 3). The same rule as [org.mozkey.inputmethod.keyboard.KeyboardLayout.trimActive].
     */
    fun trimSettingApplies(turnFlick: Boolean): Boolean = when (this) {
        FLICK -> turnFlick
        QWERTY -> false
        ARTE -> true
    }

    companion object {
        /**
         * Anything unknown (or missing) reads as [FLICK], the default before this
         * setting had more than two values; an older build reads "arte" as FLICK too.
         */
        fun fromStored(value: String?): KanaLayout = entries.firstOrNull { it.stored == value } ?: FLICK
    }
}
