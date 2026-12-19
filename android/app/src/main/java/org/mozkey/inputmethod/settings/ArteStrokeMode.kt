package org.mozkey.inputmethod.settings

/**
 * How アルテ reads a stroke (design §17, owner's decision 1 of §17.8): the syllable
 * swipe ([org.mozkey.inputmethod.keyboard.StrokeEngine], `consonant (Y) vowel (vowel | N)`,
 * or a whole word in one stroke (the default since W4, owner decision 2026-12-19)
 * ([org.mozkey.inputmethod.keyboard.WordStrokeEngine], きょうと = K → Y → O → U → T → O).
 * Stored as "syllable" / "word".
 */
enum class ArteStrokeMode(val stored: String) {
    SYLLABLE("syllable"),
    WORD("word");

    companion object {
        /** Anything unknown (or missing) reads as [WORD], the default since W4. */
        fun fromStored(value: String?): ArteStrokeMode = entries.firstOrNull { it.stored == value } ?: WORD
    }
}
