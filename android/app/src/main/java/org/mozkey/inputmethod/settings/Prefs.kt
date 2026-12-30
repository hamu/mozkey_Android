package org.mozkey.inputmethod.settings

import android.content.Context
import android.content.SharedPreferences
import org.mozkey.inputmethod.keyboard.WordStrokeEngine

/** User settings shared by the IME service and the settings screen (same process). */
class Prefs(context: Context) {

    /** How the 12-key kana keys read a flick. */
    enum class KanaFlickStyle { FLICK, TURN }

    val raw: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * The kana keyboard. Stored as "flick" / "qwerty" / "arte" / "arte_kai" / "arte_zigzag" / "arte_zigzag5"; anything else (or a
     * value of another type) reads as the flick layout, as before.
     */
    var kanaLayout: KanaLayout
        get() = KanaLayout.fromStored(runCatching { raw.getString(KEY_KANA_LAYOUT, null) }.getOrNull())
        set(value) = raw.edit().putString(KEY_KANA_LAYOUT, value.stored).apply()

    /**
     * アルテ strokes: the syllable swipe (default) or a whole word in one stroke
     * (design §17). Stored as "syllable" / "word"; anything else reads as syllable.
     */
    var arteStrokeMode: ArteStrokeMode
        get() = ArteStrokeMode.fromStored(runCatching { raw.getString(KEY_ARTE_STROKE_MODE, null) }.getOrNull())
        set(value) = raw.edit().putString(KEY_ARTE_STROKE_MODE, value.stored).apply()

    /**
     * The alphabet keyboard, QWERTY or 12-key flick. Stored as "qwerty" / "flick";
     * anything else (or a value of another type) reads as QWERTY.
     */
    var alphabetLayout: AlphabetLayout
        get() = AlphabetLayout.fromStored(runCatching { raw.getString(KEY_ALPHABET_LAYOUT, null) }.getOrNull())
        set(value) = raw.edit().putString(KEY_ALPHABET_LAYOUT, value.stored).apply()

    /**
     * On the alphabet keyboards, offers the word being typed in other forms
     * (Capitalized, UPPER, lower, full-width) in the candidate bar.
     */
    var latinVariants: Boolean
        get() = raw.getBoolean(KEY_LATIN_VARIANTS, true)
        set(value) = raw.edit().putBoolean(KEY_LATIN_VARIANTS, value).apply()

    /**
     * Commit undo (確定アンドゥ): right after a kana conversion is committed, the
     * candidate bar starts with "↶ 戻す", which takes the commit back (Mozc's UNDO).
     */
    var commitUndo: Boolean
        get() = raw.getBoolean(KEY_COMMIT_UNDO, true)
        set(value) = raw.edit().putBoolean(KEY_COMMIT_UNDO, value).apply()

    /**
     * The 空白 key on the kana keyboards when nothing is composed: full-width (default)
     * or half-width (design space-width). Stored as "full" / "half"; anything else reads
     * as full-width.
     */
    var spaceWidth: SpaceWidth
        get() = SpaceWidth.fromStored(runCatching { raw.getString(KEY_SPACE_WIDTH, null) }.getOrNull())
        set(value) = raw.edit().putString(KEY_SPACE_WIDTH, value.stored).apply()

    var liveConversion: Boolean
        get() = raw.getBoolean(KEY_LIVE_CONVERSION, true)
        set(value) = raw.edit().putBoolean(KEY_LIVE_CONVERSION, value).apply()

    var zenz: Boolean
        get() = raw.getBoolean(KEY_ZENZ, true)
        set(value) = raw.edit().putBoolean(KEY_ZENZ, value).apply()

    /** Per-request budget for Zenz. Phones are slower than the desktop default of 180 ms. */
    var zenzTimeoutMsec: Int
        get() = raw.getInt(KEY_ZENZ_TIMEOUT, DEFAULT_ZENZ_TIMEOUT_MSEC).coerceIn(100, 3000)
        set(value) = raw.edit().putInt(KEY_ZENZ_TIMEOUT, value.coerceIn(100, 3000)).apply()

    var haptic: Boolean
        get() = raw.getBoolean(KEY_HAPTIC, true)
        set(value) = raw.edit().putBoolean(KEY_HAPTIC, value).apply()

    /** Keyboard height in percent of the default key height. */
    var keyboardHeightPercent: Int
        get() = raw.getInt(KEY_KEYBOARD_HEIGHT, DEFAULT_KEYBOARD_HEIGHT_PERCENT)
            .coerceIn(MIN_KEYBOARD_HEIGHT_PERCENT, MAX_KEYBOARD_HEIGHT_PERCENT)
        set(value) = raw.edit().putInt(
            KEY_KEYBOARD_HEIGHT,
            value.coerceIn(MIN_KEYBOARD_HEIGHT_PERCENT, MAX_KEYBOARD_HEIGHT_PERCENT),
        ).apply()

    /**
     * Side dock: where the candidate bar and keyboard sit across the screen.
     * Stored as "left" / "center" / "right"; anything else reads as center (full width).
     * Kept on every screen width, including narrow ones (owner's decision).
     */
    var keyboardDock: KeyboardDock
        get() = KeyboardDock.fromStored(runCatching { raw.getString(KEY_KEYBOARD_DOCK, null) }.getOrNull())
        set(value) = raw.edit().putString(KEY_KEYBOARD_DOCK, value.stored).apply()

    /** Width of the docked input view in percent of the screen width. Unused when centered. */
    var keyboardDockWidthPercent: Int
        get() = runCatching { raw.getInt(KEY_KEYBOARD_DOCK_WIDTH, DEFAULT_DOCK_WIDTH_PERCENT) }
            .getOrDefault(DEFAULT_DOCK_WIDTH_PERCENT)
            .coerceIn(MIN_DOCK_WIDTH_PERCENT, MAX_DOCK_WIDTH_PERCENT)
        set(value) = raw.edit().putInt(
            KEY_KEYBOARD_DOCK_WIDTH,
            value.coerceIn(MIN_DOCK_WIDTH_PERCENT, MAX_DOCK_WIDTH_PERCENT),
        ).apply()

    /**
     * Rows of the candidate bar (1–3). More rows wrap the candidates and make the
     * bar taller (1 row 44 dp; 2–3 rows [candidateRowHeightDp] each).
     */
    var candidateRows: Int
        get() = runCatching { raw.getInt(KEY_CANDIDATE_ROWS, DEFAULT_CANDIDATE_ROWS) }
            .getOrDefault(DEFAULT_CANDIDATE_ROWS)
            .coerceIn(MIN_CANDIDATE_ROWS, MAX_CANDIDATE_ROWS)
        set(value) = raw.edit().putInt(
            KEY_CANDIDATE_ROWS,
            value.coerceIn(MIN_CANDIDATE_ROWS, MAX_CANDIDATE_ROWS),
        ).apply()

    /** Text size of the candidates in sp (12–24), for every number of rows. */
    var candidateFontSizeSp: Int
        get() = runCatching { raw.getInt(KEY_CANDIDATE_FONT_SIZE, DEFAULT_CANDIDATE_FONT_SIZE_SP) }
            .getOrDefault(DEFAULT_CANDIDATE_FONT_SIZE_SP)
            .coerceIn(MIN_CANDIDATE_FONT_SIZE_SP, MAX_CANDIDATE_FONT_SIZE_SP)
        set(value) = raw.edit().putInt(
            KEY_CANDIDATE_FONT_SIZE,
            value.coerceIn(MIN_CANDIDATE_FONT_SIZE_SP, MAX_CANDIDATE_FONT_SIZE_SP),
        ).apply()

    /**
     * Height of each row in dp (32–56) when the candidate bar has 2 or 3 rows;
     * the bar is rows × this. One row ignores it and stays 44 dp.
     */
    var candidateRowHeightDp: Int
        get() = runCatching { raw.getInt(KEY_CANDIDATE_ROW_HEIGHT, DEFAULT_CANDIDATE_ROW_HEIGHT_DP) }
            .getOrDefault(DEFAULT_CANDIDATE_ROW_HEIGHT_DP)
            .coerceIn(MIN_CANDIDATE_ROW_HEIGHT_DP, MAX_CANDIDATE_ROW_HEIGHT_DP)
        set(value) = raw.edit().putInt(
            KEY_CANDIDATE_ROW_HEIGHT,
            value.coerceIn(MIN_CANDIDATE_ROW_HEIGHT_DP, MAX_CANDIDATE_ROW_HEIGHT_DP),
        ).apply()

    /** Shows the flick targets around a pressed flick key. */
    var flickPreview: Boolean
        get() = raw.getBoolean(KEY_FLICK_PREVIEW, true)
        set(value) = raw.edit().putBoolean(KEY_FLICK_PREVIEW, value).apply()

    /**
     * How far a finger has to move before a touch counts as a flick, in dp.
     * A larger value makes flicks harder to trigger. Always one of [FLICK_THRESHOLDS_DP].
     */
    var flickThresholdDp: Int
        // An earlier unreleased build stored a String here; treat anything unreadable as the default.
        get() = nearestFlickThreshold(
            runCatching { raw.getInt(KEY_FLICK_SENSITIVITY, DEFAULT_FLICK_THRESHOLD_DP) }
                .getOrDefault(DEFAULT_FLICK_THRESHOLD_DP),
        )
        set(value) = raw.edit().putInt(KEY_FLICK_SENSITIVITY, nearestFlickThreshold(value)).apply()

    /**
     * Plain flick, or turn flick (voiced / semi-voiced / small kana by turning the
     * flick). Stored as "flick" / "turn"; anything else reads as the plain flick.
     */
    var kanaFlickStyle: KanaFlickStyle
        get() = if (runCatching { raw.getString(KEY_KANA_FLICK_STYLE, STYLE_FLICK) }.getOrNull() == STYLE_TURN) {
            KanaFlickStyle.TURN
        } else {
            KanaFlickStyle.FLICK
        }
        set(value) = raw.edit()
            .putString(KEY_KANA_FLICK_STYLE, if (value == KanaFlickStyle.TURN) STYLE_TURN else STYLE_FLICK)
            .apply()

    /**
     * Trim flick: a flick from the keyboard's outer edge (function keys, candidate
     * bar) into the character keys types "っ". Only used with the turn flick style.
     */
    var trimFlick: Boolean
        get() = raw.getBoolean(KEY_TRIM_FLICK, true)
        set(value) = raw.edit().putBoolean(KEY_TRIM_FLICK, value).apply()

    /**
     * Turn flick digits: after a down flick, the key's digit on the left (2 on か).
     * Only used with the turn flick style.
     */
    var turnNumbers: Boolean
        get() = raw.getBoolean(KEY_TURN_NUMBERS, true)
        set(value) = raw.edit().putBoolean(KEY_TURN_NUMBERS, value).apply()

    /** One of the Theme.ID_* values. */
    var keyboardTheme: String
        get() = raw.getString(KEY_KEYBOARD_THEME, DEFAULT_KEYBOARD_THEME) ?: DEFAULT_KEYBOARD_THEME
        set(value) = raw.edit().putString(KEY_KEYBOARD_THEME, value).apply()

    /** Draws a key shape behind every key; off gives a flat, borderless keyboard. */
    var keyBorders: Boolean
        get() = raw.getBoolean(KEY_KEY_BORDERS, true)
        set(value) = raw.edit().putBoolean(KEY_KEY_BORDERS, value).apply()

    var incognito: Boolean
        get() = raw.getBoolean(KEY_INCOGNITO, false)
        set(value) = raw.edit().putBoolean(KEY_INCOGNITO, value).apply()

    /** Offers phrases committed before as candidates, matched by reading prefix. */
    var phraseHistory: Boolean
        get() = raw.getBoolean(KEY_PHRASE_HISTORY, true)
        set(value) = raw.edit().putBoolean(KEY_PHRASE_HISTORY, value).apply()

    /**
     * なぞり入力のデバッグ記録 (design stroke-debug): records each アルテ stroke in the
     * app's own storage for the viewer (never sent). Off by default.
     */
    var strokeDebug: Boolean
        get() = raw.getBoolean(KEY_STROKE_DEBUG, false)
        set(value) = raw.edit().putBoolean(KEY_STROKE_DEBUG, value).apply()

    /**
     * 長押しで繰り返す（止まり連打）(アルテ word strokes): a rest on a cell (or out of the
     * 12 keys) adds the same letter again (kk, uu, nn, pp). Off = a rest only fixes the
     * cell it is on ([WordStrokeEngine.dwellRepeat]). On by default (the behaviour before
     * the setting); the open keyboard takes it from its next touch.
     */
    var wordDwellRepeat: Boolean
        get() = raw.getBoolean(KEY_WORD_DWELL_REPEAT, DEFAULT_WORD_DWELL_REPEAT)
        set(value) = raw.edit().putBoolean(KEY_WORD_DWELL_REPEAT, value).apply()

    /**
     * 止まり連打の待ち時間 (アルテ word strokes, design §24): from the stop to the 2nd
     * letter, in ms (150–600, steps of 50; the 4th on follow it). Read as the nearest step
     * in range, so an odd stored value still gives a slider position.
     */
    var wordDwellSecondMs: Int
        get() = dwellStep(
            runCatching { raw.getInt(KEY_WORD_DWELL_SECOND, DEFAULT_WORD_DWELL_SECOND_MS) }
                .getOrDefault(DEFAULT_WORD_DWELL_SECOND_MS),
            MIN_WORD_DWELL_SECOND_MS, MAX_WORD_DWELL_SECOND_MS,
        )
        set(value) = raw.edit()
            .putInt(KEY_WORD_DWELL_SECOND, dwellStep(value, MIN_WORD_DWELL_SECOND_MS, MAX_WORD_DWELL_SECOND_MS))
            .apply()

    /** 止まり連打の待ち時間: from the 2nd letter to the 3rd, in ms (250–1000, steps of 50). */
    var wordDwellThirdMs: Int
        get() = dwellStep(
            runCatching { raw.getInt(KEY_WORD_DWELL_THIRD, DEFAULT_WORD_DWELL_THIRD_MS) }
                .getOrDefault(DEFAULT_WORD_DWELL_THIRD_MS),
            MIN_WORD_DWELL_THIRD_MS, MAX_WORD_DWELL_THIRD_MS,
        )
        set(value) = raw.edit()
            .putInt(KEY_WORD_DWELL_THIRD, dwellStep(value, MIN_WORD_DWELL_THIRD_MS, MAX_WORD_DWELL_THIRD_MS))
            .apply()

    /** The rest schedule the word strokes use, from the two settings above. */
    val wordDwellTiming: WordStrokeEngine.DwellTiming
        get() = WordStrokeEngine.DwellTiming(wordDwellSecondMs.toLong(), wordDwellThirdMs.toLong())

    /**
     * はみ出しの深さ (アルテ word strokes, W2, design §17.3 B): how far out of the 12 keys
     * a spill must go, in % of the cell width (10–45, steps of 5; default 30 = the old
     * fixed 0.3). Read as the nearest step in range, so an odd stored value still gives a
     * slider position.
     */
    var wordSpillDepthPercent: Int
        get() = spillDepthStep(
            runCatching { raw.getInt(KEY_WORD_SPILL_DEPTH, DEFAULT_WORD_SPILL_DEPTH_PERCENT) }
                .getOrDefault(DEFAULT_WORD_SPILL_DEPTH_PERCENT),
        )
        set(value) = raw.edit().putInt(KEY_WORD_SPILL_DEPTH, spillDepthStep(value)).apply()

    /** The spill depth the word strokes use, in cell widths (the setting above / 100). */
    val wordSpillDepth: Float
        get() = spillDepthOf(wordSpillDepthPercent)

    /**
     * 機能キーの幅: the function key columns of the アルテ keyboards and the 10-key, in % of
     * their standard (70–110, steps of 5, default 100; [FunctionKeyWidth]).
     */
    var functionKeyWidthPercent: Int
        get() = FunctionKeyWidth.read(raw)
        set(value) = FunctionKeyWidth.write(raw, value)

    /** The function key scale the layouts take (the setting above / 100). */
    val functionKeyScale: Float
        get() = FunctionKeyWidth.scaleOf(functionKeyWidthPercent)

    /** Shows the key that switches to another input method (the globe key). */
    var showImeSwitchKey: Boolean
        get() = raw.getBoolean(KEY_SHOW_IME_SWITCH_KEY, true)
        set(value) = raw.edit().putBoolean(KEY_SHOW_IME_SWITCH_KEY, value).apply()

    companion object {
        private const val FILE = "mozkey"
        const val KEY_KANA_LAYOUT = "kana_layout"
        const val KEY_ARTE_STROKE_MODE = "arte_stroke_mode"
        const val KEY_ALPHABET_LAYOUT = "alphabet_layout"
        const val KEY_LATIN_VARIANTS = "latin_variants"
        const val KEY_SPACE_WIDTH = "space_width"
        const val KEY_LIVE_CONVERSION = "live_conversion"
        const val KEY_COMMIT_UNDO = "commit_undo"
        const val KEY_ZENZ = "zenz"
        const val KEY_ZENZ_TIMEOUT = "zenz_timeout_msec"
        const val KEY_HAPTIC = "haptic"
        const val KEY_INCOGNITO = "incognito"
        const val KEY_PHRASE_HISTORY = "phrase_history"
        const val KEY_SHOW_IME_SWITCH_KEY = "show_ime_switch_key"
        const val KEY_FUNCTION_KEY_WIDTH = FunctionKeyWidth.KEY
        const val KEY_STROKE_DEBUG = "stroke_debug"
        const val KEY_KEYBOARD_HEIGHT = "keyboard_height_percent"
        const val KEY_FLICK_PREVIEW = "flick_preview"
        const val KEY_FLICK_SENSITIVITY = "flick_sensitivity"
        const val KEY_KANA_FLICK_STYLE = "kana_flick_style"
        const val STYLE_FLICK = "flick"
        const val STYLE_TURN = "turn"
        const val KEY_TRIM_FLICK = "trim_flick"
        const val KEY_TURN_NUMBERS = "turn_numbers"
        const val KEY_KEYBOARD_THEME = "keyboard_theme"
        const val KEY_KEY_BORDERS = "key_borders"
        const val DEFAULT_KEYBOARD_THEME = "system"
        const val DEFAULT_ZENZ_TIMEOUT_MSEC = 400
        const val DEFAULT_KEYBOARD_HEIGHT_PERCENT = 100
        const val MIN_KEYBOARD_HEIGHT_PERCENT = 70
        const val MAX_KEYBOARD_HEIGHT_PERCENT = 150
        const val KEY_KEYBOARD_DOCK = "keyboard_dock"
        const val KEY_KEYBOARD_DOCK_WIDTH = "keyboard_dock_width_percent"
        const val DEFAULT_DOCK_WIDTH_PERCENT = 75
        const val MIN_DOCK_WIDTH_PERCENT = 60
        const val MAX_DOCK_WIDTH_PERCENT = 90
        const val KEY_CANDIDATE_ROWS = "candidate_rows"
        const val DEFAULT_CANDIDATE_ROWS = 1
        const val MIN_CANDIDATE_ROWS = 1
        const val MAX_CANDIDATE_ROWS = 3
        const val KEY_CANDIDATE_FONT_SIZE = "candidate_font_size_sp"
        const val DEFAULT_CANDIDATE_FONT_SIZE_SP = 18
        const val MIN_CANDIDATE_FONT_SIZE_SP = 12
        const val MAX_CANDIDATE_FONT_SIZE_SP = 24
        const val KEY_CANDIDATE_ROW_HEIGHT = "candidate_row_height_dp"
        const val DEFAULT_CANDIDATE_ROW_HEIGHT_DP = 40
        const val MIN_CANDIDATE_ROW_HEIGHT_DP = 32
        const val MAX_CANDIDATE_ROW_HEIGHT_DP = 56

        /**
         * Selectable flick thresholds in dp, smallest (most sensitive) first. Steps grow with the
         * distance so each one feels like a similar change. Below ~8 dp ordinary finger jitter
         * on a tap may already count as a flick; near 40 dp a flick needs over half a key width.
         */
        const val KEY_WORD_DWELL_SECOND = "word_dwell_second_ms"
        const val KEY_WORD_DWELL_THIRD = "word_dwell_third_ms"
        const val DEFAULT_WORD_DWELL_SECOND_MS = WordStrokeEngine.DwellTiming.DEFAULT_SECOND_MS.toInt()
        const val MIN_WORD_DWELL_SECOND_MS = WordStrokeEngine.DwellTiming.MIN_SECOND_MS.toInt()
        const val MAX_WORD_DWELL_SECOND_MS = WordStrokeEngine.DwellTiming.MAX_SECOND_MS.toInt()
        const val DEFAULT_WORD_DWELL_THIRD_MS = WordStrokeEngine.DwellTiming.DEFAULT_THIRD_MS.toInt()
        const val MIN_WORD_DWELL_THIRD_MS = WordStrokeEngine.DwellTiming.MIN_THIRD_MS.toInt()
        const val MAX_WORD_DWELL_THIRD_MS = WordStrokeEngine.DwellTiming.MAX_THIRD_MS.toInt()
        const val WORD_DWELL_STEP_MS = WordStrokeEngine.DwellTiming.STEP_MS.toInt()
        const val KEY_WORD_DWELL_REPEAT = "word_dwell_repeat"
        const val DEFAULT_WORD_DWELL_REPEAT = true

        /** [ms] within [min]..[max], on the nearest [WORD_DWELL_STEP_MS] step from [min] (halves round up). */
        fun dwellStep(ms: Int, min: Int, max: Int): Int {
            val steps = (ms.coerceIn(min, max) - min + WORD_DWELL_STEP_MS / 2) / WORD_DWELL_STEP_MS
            return (min + steps * WORD_DWELL_STEP_MS).coerceAtMost(max)
        }

        const val KEY_WORD_SPILL_DEPTH = "word_spill_depth_percent"
        const val DEFAULT_WORD_SPILL_DEPTH_PERCENT = 30
        const val MIN_WORD_SPILL_DEPTH_PERCENT = 10
        const val MAX_WORD_SPILL_DEPTH_PERCENT = 45
        const val WORD_SPILL_DEPTH_STEP_PERCENT = 5

        /** [percent] within the spill depth's range, on the nearest step from its minimum (halves round up). */
        fun spillDepthStep(percent: Int): Int {
            val min = MIN_WORD_SPILL_DEPTH_PERCENT
            val step = WORD_SPILL_DEPTH_STEP_PERCENT
            val steps = (percent.coerceIn(min, MAX_WORD_SPILL_DEPTH_PERCENT) - min + step / 2) / step
            return (min + steps * step).coerceAtMost(MAX_WORD_SPILL_DEPTH_PERCENT)
        }

        /** The engine's spill depth (cell widths) for the setting [percent]. */
        fun spillDepthOf(percent: Int): Float = spillDepthStep(percent) / 100f

        val FLICK_THRESHOLDS_DP = intArrayOf(6, 8, 10, 12, 15, 18, 22, 27, 33, 40)
        const val DEFAULT_FLICK_THRESHOLD_DP = 18

        fun nearestFlickThreshold(dp: Int): Int =
            FLICK_THRESHOLDS_DP.minBy { kotlin.math.abs(it - dp) }
    }
}
