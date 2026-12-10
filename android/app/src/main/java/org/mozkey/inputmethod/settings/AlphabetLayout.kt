package org.mozkey.inputmethod.settings

import org.mozkey.inputmethod.keyboard.KeyboardMode

/**
 * The alphabet keyboard: QWERTY, or the 12-key flick keyboard. The ABC key and the
 * fields that open in alphabet (URL, e-mail, password) use it.
 */
enum class AlphabetLayout(val stored: String, val mode: KeyboardMode) {
    QWERTY("qwerty", KeyboardMode.ALPHABET),
    FLICK("flick", KeyboardMode.ALPHABET_FLICK);

    companion object {
        /** Anything unknown (or missing) reads as [QWERTY], the layout before this setting existed. */
        fun fromStored(value: String?): AlphabetLayout = entries.firstOrNull { it.stored == value } ?: QWERTY
    }
}
