package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.keyboard.KeyboardMode

/**
 * The kana keyboard: 12-key flick, QWERTY romaji, or アルテローマ字 (12-key romaji with
 * strokes from a consonant to a vowel), or アルテローマ字改 (the same keys with T and N
 * swapped, other flicks and S T N R registered on entry, design new-layout §3.1 A0 +
 * §4.1 D + §9), or
 * アルテローマ字改2 (4 × 4 keys with the vowels along the bottom, design new-layout §8.7
 * "g44p2"), or アルテローマ字改3 (4 × 5 keys, H B P x keys of their own, か・さ・た・は down
 * the right two columns with the voiced consonant to the right, design new-layout §8.9, §8.10.6). Stored as "flick" / "qwerty" / "arte" / "arte_kai" / "arte_zigzag" / "arte_zigzag5".
 */
enum class KanaLayout(val stored: String, val mode: KeyboardMode) {
    FLICK("flick", KeyboardMode.KANA_FLICK),
    QWERTY("qwerty", KeyboardMode.KANA_QWERTY),
    ARTE("arte", KeyboardMode.KANA_ARTE),
    ARTE_KAI("arte_kai", KeyboardMode.KANA_ARTE_KAI),
    ARTE_ZIGZAG("arte_zigzag", KeyboardMode.KANA_ARTE_ZIGZAG),
    ARTE_ZIGZAG5("arte_zigzag5", KeyboardMode.KANA_ARTE_ZIGZAG5);

    /** アルテ, アルテ改, アルテ改2 or アルテ改3: アルテ keys with strokes, sending romaji to the QWERTY mobile table. */
    val isArte: Boolean get() = this == ARTE || this == ARTE_KAI || this == ARTE_ZIGZAG || this == ARTE_ZIGZAG5

    /**
     * The turn flick settings (turn flick, digits, trim) only act on the 12-key kana
     * flick keys; with the other layouts their rows are greyed out (owner's decision 12).
     */
    val turnSettingsApply: Boolean get() = this == FLICK

    /** The アルテ stroke setting (syllable / word, design §17) acts on アルテ (and アルテ改, アルテ改2) only; greyed out otherwise. */
    val arteSettingsApply: Boolean get() = isArte

    /**
     * The 機能キーの幅 setting acts on the アルテ frames (アルテ, アルテ改, アルテ改2 and the
     * 10-key reached from them) only; greyed out with the flick and QWERTY layouts.
     */
    val functionKeyWidthApplies: Boolean get() = isArte

    /**
     * The trim flick setting row is active: with the flick layout while the turn flick
     * is on (as before), and with アルテ whatever the turn flick setting (owner's
     * decision 8, Phase 3). The same rule as [org.mozkey.inputmethod.keyboard.KeyboardLayout.trimActive].
     */
    fun trimSettingApplies(turnFlick: Boolean): Boolean = when (this) {
        FLICK -> turnFlick
        QWERTY -> false
        ARTE, ARTE_KAI, ARTE_ZIGZAG, ARTE_ZIGZAG5 -> true
    }

    companion object {
        /**
         * Anything unknown (or missing) reads as [FLICK], the default before this
         * setting had more than two values; an older build reads "arte" (and "arte_kai", "arte_zigzag", "arte_zigzag5")
         * as FLICK too.
         */
        fun fromStored(value: String?): KanaLayout = entries.firstOrNull { it.stored == value } ?: FLICK
    }
}
