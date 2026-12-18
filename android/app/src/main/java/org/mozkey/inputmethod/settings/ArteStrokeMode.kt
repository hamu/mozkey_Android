package org.mozkey.inputmethod.settings

/**
 * How アルテ reads a stroke (design §17, owner's decision 1 of §17.8): the syllable
 * swipe ([org.mozkey.inputmethod.keyboard.StrokeEngine], `consonant (Y) vowel (vowel | N)`,
 * the default) or a whole word in one stroke
 * ([org.mozkey.inputmethod.keyboard.WordStrokeEngine], きょうと = K → Y → O → U → T → O).
 * Stored as "syllable" / "word".
 */
enum class ArteStrokeMode(val stored: String) {
    SYLLABLE("syllable"),
    WORD("word");

    companion object {
        /** Anything unknown (or missing) reads as [SYLLABLE], the behavior before this setting. */
        fun fromStored(value: String?): ArteStrokeMode = entries.firstOrNull { it.stored == value } ?: SYLLABLE
    }
}
