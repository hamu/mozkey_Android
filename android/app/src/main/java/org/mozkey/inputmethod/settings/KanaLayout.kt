package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.keyboard.KeyboardMode

/**
 * The kana keyboard: 12-key flick, QWERTY romaji, or アルテローマ字 (12-key romaji with
 * strokes from a consonant to a vowel), or アルテローマ字改 (the same keys with other
 * flicks and N registered on entry, design new-layout §3.1 A0 + §4.1 D). Stored as
 * "flick" / "qwerty" / "arte" / "arte_kai".
 */
enum class KanaLayout(val stored: String, val mode: KeyboardMode) {
    FLICK("flick", KeyboardMode.KANA_FLICK),
    QWERTY("qwerty", KeyboardMode.KANA_QWERTY),
    ARTE("arte", KeyboardMode.KANA_ARTE),
    ARTE_KAI("arte_kai", KeyboardMode.KANA_ARTE_KAI);

    /** アルテ or アルテ改: the アルテ 12 keys, sending romaji to the QWERTY mobile table. */
    val isArte: Boolean get() = this == ARTE || this == ARTE_KAI

    /**
     * The turn flick settings (turn flick, digits, trim) only act on the 12-key kana
     * flick keys; with the other layouts their rows are greyed out (owner's decision 12).
     */
    val turnSettingsApply: Boolean get() = this == FLICK

    /** The アルテ stroke setting (syllable / word, design §17) acts on アルテ (and アルテ改) only; greyed out otherwise. */
    val arteSettingsApply: Boolean get() = isArte

    /**
     * The trim flick setting row is active: with the flick layout while the turn flick
     * is on (as before), and with アルテ whatever the turn flick setting (owner's
     * decision 8, Phase 3). The same rule as [org.mozkey.inputmethod.keyboard.KeyboardLayout.trimActive].
     */
    fun trimSettingApplies(turnFlick: Boolean): Boolean = when (this) {
        FLICK -> turnFlick
        QWERTY -> false
        ARTE, ARTE_KAI -> true
    }

    companion object {
        /**
         * Anything unknown (or missing) reads as [FLICK], the default before this
         * setting had more than two values; an older build reads "arte" (and "arte_kai")
         * as FLICK too.
         */
        fun fromStored(value: String?): KanaLayout = entries.firstOrNull { it.stored == value } ?: FLICK
    }
}
