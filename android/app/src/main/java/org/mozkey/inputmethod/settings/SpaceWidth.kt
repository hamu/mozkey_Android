package org.mozkey.inputmethod.settings

/**
 * What the 空白 key inserts on the kana keyboards when nothing is being composed
 * (design notes space-width-design.md): a full-width space (the default, as before
 * this setting existed) or a half-width one. Stored as "full" / "half".
 *
 * While composing, 空白 keeps converting / moving to the next candidate whatever
 * this says; the alphabet and symbol keyboards always type a half-width space.
 */
enum class SpaceWidth(val stored: String) {
    FULL("full"),
    HALF("half");

    companion object {
        /** Anything unknown (or missing) reads as [FULL], the behavior before this setting. */
        fun fromStored(value: String?): SpaceWidth = entries.firstOrNull { it.stored == value } ?: FULL
    }
}
