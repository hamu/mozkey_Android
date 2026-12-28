package org.mozkey.inputmethod.settings

import android.content.SharedPreferences
import org.mozkey.inputmethod.keyboard.ArteLayout

/**
 * 機能キーの幅 (2026-12-28): the width of the function key columns of アルテ, アルテ改,
 * アルテ改2 and the アルテ 10-key, in % of each layout's standard (アルテ改2's slimmer 0.8
 * columns are its 100 %). 70–110 in steps of 5, default 100 (the look before the
 * setting). Stored as an Int under [KEY]; read as the nearest step in range, so an odd or
 * unreadable stored value still gives a slider position.
 *
 * The flick and QWERTY kana keyboards (and the alphabet / symbol ones) keep their keys.
 */
object FunctionKeyWidth {
    const val KEY = "function_key_width_percent"
    const val DEFAULT_PERCENT = 100
    const val MIN_PERCENT = 70
    const val MAX_PERCENT = 110
    const val STEP_PERCENT = 5

    /** [percent] within [MIN_PERCENT]..[MAX_PERCENT], on the nearest step from [MIN_PERCENT] (halves round up). */
    fun step(percent: Int): Int {
        val steps = (percent.coerceIn(MIN_PERCENT, MAX_PERCENT) - MIN_PERCENT + STEP_PERCENT / 2) / STEP_PERCENT
        return (MIN_PERCENT + steps * STEP_PERCENT).coerceAtMost(MAX_PERCENT)
    }

    /** The layouts' function key scale for the setting [percent] (1 at the default). */
    fun scaleOf(percent: Int): Float = ArteLayout.functionScale(step(percent) / 100f)

    /** The stored setting; missing or of another type reads as [DEFAULT_PERCENT]. */
    fun read(prefs: SharedPreferences): Int =
        step(runCatching { prefs.getInt(KEY, DEFAULT_PERCENT) }.getOrDefault(DEFAULT_PERCENT))

    /** Stores [percent] on its nearest step in range. */
    fun write(prefs: SharedPreferences, percent: Int) {
        prefs.edit().putInt(KEY, step(percent)).apply()
    }
}
