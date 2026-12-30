package org.mozkey.inputmethod.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.mozkey.inputmethod.R
import org.mozkey.inputmethod.dictionary.UserDictionaryActivity
import org.mozkey.inputmethod.engine.Diagnostics
import org.mozkey.inputmethod.engine.MozcEngine
import org.mozkey.inputmethod.keyboard.Theme
import org.mozkey.inputmethod.zenz.ZenzManager
import java.io.IOException

/**
 * Launcher / settings screen. Built in code with platform widgets only, so the
 * app has no dependency besides the protobuf runtime.
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private var enableRow: View? = null
    private var selectRow: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ui = Ui(this)
        val content = ui.createPage(this)

        content.addView(ui.header(getString(R.string.app_name), getString(R.string.settings_tagline)))

        // ---- セットアップ
        content.addView(ui.sectionTitle(getString(R.string.settings_setup)))
        val enable = ui.actionRow(getString(R.string.settings_enable), "") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        val select = ui.actionRow(getString(R.string.settings_select), "") {
            getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
        }
        enableRow = enable
        selectRow = select
        content.addView(ui.card(enable, select))

        // ---- 試し打ち
        content.addView(ui.sectionTitle(getString(R.string.settings_try)))
        content.addView(ui.card(ui.block(tryField())))

        // ---- 入力
        content.addView(ui.sectionTitle(getString(R.string.settings_input)))
        // Meaningful with the turn flick style or アルテ (KanaLayout.trimSettingApplies).
        val trimFlickRow = ui.toggleRow(
            getString(R.string.settings_trim_flick), getString(R.string.settings_trim_flick_note),
            prefs.trimFlick,
        ) { prefs.trimFlick = it }
        val turnNumbersRow = ui.toggleRow(
            getString(R.string.settings_turn_numbers), getString(R.string.settings_turn_numbers_note),
            prefs.turnNumbers,
        ) { prefs.turnNumbers = it }
        var turnFlickOn = prefs.kanaFlickStyle == Prefs.KanaFlickStyle.TURN
        lateinit var turnFlickRow: View
        // 止まり連打の待ち時間 (design §24): only the word strokes count rests, so greyed
        // out unless アルテ is the layout and its strokes are words. はみ出しの深さ (W2)
        // is in the same list: spills are word strokes only as well.
        // 長押しで繰り返す (止まり連打) is word strokes only as well; while it is off the two
        // waiting-time sliders are greyed out too (はみ出しの深さ stays: spills still work).
        val dwellBlocks = wordDwellBlocks()
        val dwellTimingBlocks = dwellBlocks.take(2)
        lateinit var refreshWordDwell: () -> Unit
        val dwellRepeatRow = ui.toggleRow(
            getString(R.string.settings_word_dwell_repeat), getString(R.string.settings_word_dwell_repeat_note),
            prefs.wordDwellRepeat,
        ) {
            prefs.wordDwellRepeat = it
            refreshWordDwell()
        }
        refreshWordDwell = {
            val enabled = prefs.kanaLayout.arteSettingsApply && prefs.arteStrokeMode == ArteStrokeMode.WORD
            ui.setRowEnabled(dwellRepeatRow, enabled)
            for (block in dwellBlocks) {
                val on = enabled && (block !in dwellTimingBlocks || prefs.wordDwellRepeat)
                ui.setRowEnabled(block.row, on)
                block.controls.forEach { it.isEnabled = on }
            }
        }
        // 機能キーの幅: the アルテ frames (and their 10-key) only, so greyed out with the other layouts.
        val functionKeyWidthBlock = functionKeyWidthBlock()
        fun refreshFunctionKeyWidth() {
            val enabled = prefs.kanaLayout.functionKeyWidthApplies
            ui.setRowEnabled(functionKeyWidthBlock.row, enabled)
            functionKeyWidthBlock.controls.forEach { it.isEnabled = enabled }
        }
        // アルテ strokes: syllable (default) or a whole word (design §17); アルテ only.
        val arteStrokeModes = listOf(ArteStrokeMode.SYLLABLE, ArteStrokeMode.WORD)
        val arteStrokeRow = ui.choiceRow(
            getString(R.string.settings_arte_stroke),
            getString(R.string.settings_arte_stroke_note),
            listOf(getString(R.string.settings_arte_stroke_syllable), getString(R.string.settings_arte_stroke_word)),
            arteStrokeModes.indexOf(prefs.arteStrokeMode),
        ) { index ->
            prefs.arteStrokeMode = arteStrokeModes[index]
            refreshWordDwell()
        }
        // How to use the word strokes, with animations (design §21). Always open: worth a
        // look before switching the layout to アルテ.
        val arteHelpRow = ui.actionRow(getString(R.string.settings_arte_help), getString(R.string.settings_arte_help_note)) {
            startActivity(Intent(this, ArteWordHelpActivity::class.java))
        }
        // なぞり入力のデバッグ記録 (design stroke-debug): both stroke modes; off by default.
        val strokeDebugRow = ui.toggleRow(
            getString(R.string.settings_stroke_debug), getString(R.string.settings_stroke_debug_note),
            prefs.strokeDebug,
        ) { prefs.strokeDebug = it }
        val strokeDebugOpenRow = ui.actionRow(
            getString(R.string.settings_stroke_debug_open), getString(R.string.settings_stroke_debug_open_note),
        ) {
            startActivity(Intent(this, StrokeDebugActivity::class.java))
        }
        // The turn flick rows act on the 12-key kana flick keys only: greyed out with
        // the other kana layouts (owner's decision 12), and the trim / digit rows also
        // while the turn flick is off. The trim row is active on アルテ as well, with the
        // turn flick on or off (decision 8).
        fun refreshTurnRows() {
            val layout = prefs.kanaLayout
            ui.setRowEnabled(turnFlickRow, layout.turnSettingsApply)
            ui.setRowEnabled(trimFlickRow, layout.trimSettingApplies(turnFlickOn))
            ui.setRowEnabled(turnNumbersRow, layout.turnSettingsApply && turnFlickOn)
            ui.setRowEnabled(arteStrokeRow, layout.arteSettingsApply)
            refreshWordDwell()
            refreshFunctionKeyWidth()
        }
        turnFlickRow = ui.toggleRow(
            getString(R.string.settings_turn_flick), getString(R.string.settings_turn_flick_note),
            turnFlickOn,
        ) { checked ->
            prefs.kanaFlickStyle = if (checked) Prefs.KanaFlickStyle.TURN else Prefs.KanaFlickStyle.FLICK
            turnFlickOn = checked
            refreshTurnRows()
        }
        val kanaLayouts = listOf(
            KanaLayout.FLICK, KanaLayout.QWERTY, KanaLayout.ARTE, KanaLayout.ARTE_KAI, KanaLayout.ARTE_ZIGZAG,
            KanaLayout.ARTE_ZIGZAG5,
        )
        val kanaLayoutRow = ui.choiceRow(
            getString(R.string.settings_kana_layout),
            getString(R.string.settings_kana_layout_note),
            listOf(
                getString(R.string.settings_kana_layout_flick),
                getString(R.string.settings_kana_layout_qwerty),
                getString(R.string.settings_kana_layout_arte),
                getString(R.string.settings_kana_layout_arte_kai),
                getString(R.string.settings_kana_layout_arte_zigzag),
                getString(R.string.settings_kana_layout_arte_zigzag5),
            ),
            kanaLayouts.indexOf(prefs.kanaLayout),
            // Six pills do not fit one row on a phone: 3 + 3.
            perRow = 3,
        ) { index ->
            prefs.kanaLayout = kanaLayouts[index]
            refreshTurnRows()
        }
        refreshTurnRows()
        content.addView(
            ui.card(
                kanaLayoutRow,
                functionKeyWidthBlock.row,
                arteStrokeRow,
                dwellRepeatRow,
                *dwellBlocks.map { it.row }.toTypedArray(),
                arteHelpRow,
                strokeDebugRow,
                strokeDebugOpenRow,
                ui.toggleRow(
                    getString(R.string.settings_alphabet_flick), getString(R.string.settings_alphabet_flick_note),
                    prefs.alphabetLayout == AlphabetLayout.FLICK,
                ) { checked ->
                    prefs.alphabetLayout = if (checked) AlphabetLayout.FLICK else AlphabetLayout.QWERTY
                },
                ui.toggleRow(
                    getString(R.string.settings_latin_variants), getString(R.string.settings_latin_variants_note),
                    prefs.latinVariants,
                ) { prefs.latinVariants = it },
                flickSensitivityBlock(),
                turnFlickRow,
                trimFlickRow,
                turnNumbersRow,
                spaceWidthRow(),
                ui.toggleRow(
                    getString(R.string.settings_live_conversion), getString(R.string.settings_live_conversion_note),
                    prefs.liveConversion,
                ) { prefs.liveConversion = it },
                ui.toggleRow(
                    getString(R.string.settings_commit_undo), getString(R.string.settings_commit_undo_note),
                    prefs.commitUndo,
                ) { prefs.commitUndo = it },
                ui.toggleRow(
                    getString(R.string.settings_zenz), getString(R.string.settings_zenz_note), prefs.zenz,
                ) { prefs.zenz = it },
                ui.toggleRow(
                    getString(R.string.settings_incognito), getString(R.string.settings_incognito_note),
                    prefs.incognito,
                ) { prefs.incognito = it },
                ui.toggleRow(
                    getString(R.string.settings_phrase_history), getString(R.string.settings_phrase_history_note),
                    prefs.phraseHistory,
                ) { prefs.phraseHistory = it },
                ui.toggleRow(
                    getString(R.string.settings_show_ime_switch_key), getString(R.string.settings_show_ime_switch_key_note),
                    prefs.showImeSwitchKey,
                ) { prefs.showImeSwitchKey = it },
                ui.toggleRow(getString(R.string.settings_haptic), null, prefs.haptic) { prefs.haptic = it },
            )
        )

        // ---- キーボードの見た目
        content.addView(ui.sectionTitle(getString(R.string.settings_appearance)))
        content.addView(
            ui.card(
                ui.block(ui.label(getString(R.string.settings_theme)), themeGrid()),
                ui.toggleRow(
                    getString(R.string.settings_key_borders), getString(R.string.settings_key_borders_note),
                    prefs.keyBorders,
                ) { prefs.keyBorders = it },
                heightBlock(),
                *dockBlocks(),
                *candidateBlocks(),
                ui.toggleRow(
                    getString(R.string.settings_flick_preview), null, prefs.flickPreview,
                ) { prefs.flickPreview = it },
            )
        )

        // ---- 辞書
        content.addView(ui.sectionTitle(getString(R.string.settings_dictionary)))
        content.addView(
            ui.card(
                ui.actionRow(getString(R.string.settings_dictionary_open), getString(R.string.settings_dictionary_note)) {
                    startActivity(Intent(this, UserDictionaryActivity::class.java))
                }
            )
        )

        // ---- 情報
        content.addView(ui.sectionTitle(getString(R.string.settings_status)))
        content.addView(ui.card(ui.block(ui.label(statusText(), 14f, ui.secondary))))

        content.addView(ui.sectionTitle(getString(R.string.settings_diagnostics)))
        val diagnostics = ui.label(diagnosticsText(), 12.5f, ui.secondary).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, ui.dp(12f), 0, ui.dp(8f))
        }
        content.addView(
            ui.card(
                ui.block(
                    ui.secondaryButton(getString(R.string.settings_diagnostics_refresh)) {
                        diagnostics.text = diagnosticsText()
                    },
                    diagnostics,
                    ui.label(getString(R.string.settings_diagnostics_note), 12.5f, ui.secondary),
                )
            )
        )
    }

    override fun onResume() {
        super.onResume()
        refreshSetupStatus()
    }

    /** The picker is a system window, so returning from it shows up as a focus change. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshSetupStatus()
    }

    private fun refreshSetupStatus() {
        val manager = getSystemService(InputMethodManager::class.java)
        val enabled = manager?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val selected = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.startsWith("$packageName/") == true
        } catch (e: SecurityException) {
            false
        }
        enableRow?.let {
            ui.setSubtitle(it, getString(if (enabled) R.string.setup_enabled else R.string.setup_not_enabled), enabled)
        }
        selectRow?.let {
            ui.setSubtitle(it, getString(if (selected) R.string.setup_selected else R.string.setup_not_selected), selected)
        }
    }

    /** Text field for trying the keyboard without leaving the settings. */
    private fun tryField(): View = EditText(this).apply {
        hint = getString(R.string.settings_try_hint)
        setTextColor(ui.text)
        setHintTextColor(ui.secondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        minLines = 2
        gravity = Gravity.TOP or Gravity.START
        background = GradientDrawable().apply {
            setColor(ui.page)
            cornerRadius = ui.dp(12f).toFloat()
        }
        setPadding(ui.dp(14f), ui.dp(12f), ui.dp(14f), ui.dp(12f))
    }

    /** Grid of theme miniatures; tapping one applies it to the keyboard at once. */
    private fun themeGrid(): View {
        val choices = Theme.choices()
        val swatches = ArrayList<Pair<String, ThemeSwatchView>>()
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10f), 0, 0)
        }
        for (rowChoices in choices.chunked(THEME_COLUMNS)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (choice in rowChoices) {
                val swatch = ThemeSwatchView(this, Theme.build(this, choice.id, keyBorders = true), ui.accent)
                swatch.selectedSwatch = choice.id == prefs.keyboardTheme
                swatches.add(choice.id to swatch)
                val label = getString(choice.labelRes)
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, ui.dp(6f), 0, ui.dp(6f))
                    isClickable = true
                    isFocusable = true
                    contentDescription = label
                    addView(swatch)
                    addView(ui.label(label, 11.5f, ui.secondary).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setPadding(0, ui.dp(4f), 0, 0)
                    })
                    setOnClickListener {
                        prefs.keyboardTheme = choice.id
                        swatches.forEach { (id, view) -> view.selectedSwatch = id == choice.id }
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            // Keep the last row aligned with the columns above it.
            repeat(THEME_COLUMNS - rowChoices.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            }
            grid.addView(row)
        }
        return grid
    }

    /** Slider for the keyboard height, in steps of 5 % of the default. */
    private fun heightBlock(): View {
        val label = ui.label("")
        fun show(percent: Int) {
            label.text = getString(R.string.settings_keyboard_height, percent)
        }
        val steps = (Prefs.MAX_KEYBOARD_HEIGHT_PERCENT - Prefs.MIN_KEYBOARD_HEIGHT_PERCENT) / HEIGHT_STEP
        val slider = SeekBar(this).apply {
            max = steps
            progress = (prefs.keyboardHeightPercent - Prefs.MIN_KEYBOARD_HEIGHT_PERCENT) / HEIGHT_STEP
            minimumHeight = ui.dp(48f)
            ui.tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val percent = Prefs.MIN_KEYBOARD_HEIGHT_PERCENT + progress * HEIGHT_STEP
                    show(percent)
                    // Applied while dragging, so an open keyboard resizes live.
                    if (fromUser) prefs.keyboardHeightPercent = percent
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })
        }
        show(prefs.keyboardHeightPercent)
        val reset = ui.secondaryButton(getString(R.string.settings_keyboard_height_reset)) {
            prefs.keyboardHeightPercent = Prefs.DEFAULT_KEYBOARD_HEIGHT_PERCENT
            slider.progress =
                (Prefs.DEFAULT_KEYBOARD_HEIGHT_PERCENT - Prefs.MIN_KEYBOARD_HEIGHT_PERCENT) / HEIGHT_STEP
        }
        val resetRow = LinearLayout(this).apply {
            gravity = Gravity.END
            addView(reset)
        }
        return ui.block(label, slider, resetRow)
    }

    /**
     * Side dock: a left / center / right choice, then the docked width slider
     * (60–90 % in steps of 5). The slider is greyed out while centered, since the
     * keyboard then takes the full width. Both apply to an open keyboard at once.
     */
    /**
     * 空白キー: full-width (default) or half-width, for the kana keyboards with nothing
     * composed (design space-width). Every kana layout, so never greyed out.
     */
    private fun spaceWidthRow(): View {
        val widths = listOf(SpaceWidth.FULL, SpaceWidth.HALF)
        return ui.choiceRow(
            getString(R.string.settings_space_width),
            getString(R.string.settings_space_width_note),
            listOf(getString(R.string.settings_space_width_full), getString(R.string.settings_space_width_half)),
            widths.indexOf(prefs.spaceWidth),
        ) { index -> prefs.spaceWidth = widths[index] }
    }

    private fun dockBlocks(): Array<View> {
        val docks = listOf(KeyboardDock.LEFT, KeyboardDock.CENTER, KeyboardDock.RIGHT)
        val widthBlock = dockWidthBlock()
        fun enableWidth(dock: KeyboardDock) {
            val enabled = dock != KeyboardDock.CENTER
            ui.setRowEnabled(widthBlock.row, enabled)
            widthBlock.controls.forEach { it.isEnabled = enabled }
        }
        val choice = ui.choiceRow(
            getString(R.string.settings_dock),
            getString(R.string.settings_dock_note),
            listOf(
                getString(R.string.settings_dock_left),
                getString(R.string.settings_dock_center),
                getString(R.string.settings_dock_right),
            ),
            docks.indexOf(prefs.keyboardDock),
        ) { index ->
            prefs.keyboardDock = docks[index]
            enableWidth(docks[index])
        }
        enableWidth(prefs.keyboardDock)
        return arrayOf(choice, widthBlock.row)
    }

    /**
     * Candidate bar: the rows choice (1 / 2 / 3), the row height slider (32–56 dp
     * in steps of 2, greyed out with one row, which stays 44 dp) and the text size
     * slider (12–24 sp, for any number of rows). Each change rebuilds the open
     * keyboard, so the sliders apply when released rather than while dragging.
     */
    private fun candidateBlocks(): Array<View> {
        val rows = (Prefs.MIN_CANDIDATE_ROWS..Prefs.MAX_CANDIDATE_ROWS).toList()
        val rowHeightBlock = stepSliderBlock(
            minValue = Prefs.MIN_CANDIDATE_ROW_HEIGHT_DP,
            maxValue = Prefs.MAX_CANDIDATE_ROW_HEIGHT_DP,
            step = CANDIDATE_ROW_HEIGHT_STEP,
            defaultValue = Prefs.DEFAULT_CANDIDATE_ROW_HEIGHT_DP,
            initial = prefs.candidateRowHeightDp,
            labelFormat = R.string.settings_candidate_row_height,
            resetText = R.string.settings_candidate_row_height_reset,
        ) { prefs.candidateRowHeightDp = it }
        fun enableRowHeight(rowCount: Int) {
            val enabled = rowCount > 1
            ui.setRowEnabled(rowHeightBlock.row, enabled)
            rowHeightBlock.controls.forEach { it.isEnabled = enabled }
        }
        val choice = ui.choiceRow(
            getString(R.string.settings_candidate_rows),
            getString(R.string.settings_candidate_rows_note),
            rows.map { getString(R.string.settings_candidate_rows_value, it) },
            rows.indexOf(prefs.candidateRows),
        ) { index ->
            prefs.candidateRows = rows[index]
            enableRowHeight(rows[index])
        }
        enableRowHeight(prefs.candidateRows)
        val fontSizeBlock = stepSliderBlock(
            minValue = Prefs.MIN_CANDIDATE_FONT_SIZE_SP,
            maxValue = Prefs.MAX_CANDIDATE_FONT_SIZE_SP,
            step = CANDIDATE_FONT_SIZE_STEP,
            defaultValue = Prefs.DEFAULT_CANDIDATE_FONT_SIZE_SP,
            initial = prefs.candidateFontSizeSp,
            labelFormat = R.string.settings_candidate_font_size,
            resetText = R.string.settings_candidate_font_size_reset,
        ) { prefs.candidateFontSizeSp = it }
        return arrayOf(choice, rowHeightBlock.row, fontSizeBlock.row)
    }

    /**
     * Slider in the style of [heightBlock] for a setting from [minValue] to [maxValue]
     * in steps of [step] (the candidate bar, 止まり連打の待ち時間). The label follows the
     * thumb; [save] runs when the thumb is released (or on a key press / the reset
     * button), and only when the value changed, since saving may rebuild the open
     * keyboard. [note], when given, is shown under the slider.
     */
    private fun stepSliderBlock(
        minValue: Int,
        maxValue: Int,
        step: Int,
        defaultValue: Int,
        initial: Int,
        labelFormat: Int,
        resetText: Int,
        note: Int? = null,
        save: (Int) -> Unit,
    ): SliderBlock {
        val label = ui.label("")
        fun show(value: Int) {
            label.text = getString(labelFormat, value)
        }
        var saved = initial
        fun commit(value: Int) {
            if (value != saved) {
                saved = value
                save(value)
            }
        }
        var tracking = false
        val slider = SeekBar(this).apply {
            max = (maxValue - minValue) / step
            progress = (initial - minValue) / step
            minimumHeight = ui.dp(48f)
            ui.tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val value = minValue + progress * step
                    show(value)
                    // Arrow keys change it without a drag: save right away.
                    if (fromUser && !tracking) commit(value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    tracking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    tracking = false
                    commit(minValue + seekBar.progress * step)
                }
            })
        }
        show(initial)
        val reset = ui.secondaryButton(getString(resetText)) {
            slider.progress = (defaultValue - minValue) / step
            commit(defaultValue)
        }
        val resetRow = LinearLayout(this).apply {
            gravity = Gravity.END
            addView(reset)
        }
        val views = listOfNotNull(
            label, slider, note?.let { ui.label(getString(it), 14f, ui.secondary) }, resetRow,
        )
        return SliderBlock(ui.block(*views.toTypedArray()), listOf(slider, reset))
    }

    /**
     * 止まり連打の待ち時間 (アルテ word strokes, design §24): the wait from the stop to the
     * 2nd letter (150–600 ms; the 4th on follow it) and from the 2nd to the 3rd
     * (250–1000 ms), in steps of 50. They count the rest on a key and out of the 12 keys
     * alike; the syllable swipe has no rest counts. Saved on release; the open keyboard
     * takes the new schedule from its next touch (no rebuild).
     */
    private fun wordDwellBlocks(): Array<SliderBlock> = arrayOf(
        stepSliderBlock(
            minValue = Prefs.MIN_WORD_DWELL_SECOND_MS,
            maxValue = Prefs.MAX_WORD_DWELL_SECOND_MS,
            step = Prefs.WORD_DWELL_STEP_MS,
            defaultValue = Prefs.DEFAULT_WORD_DWELL_SECOND_MS,
            initial = prefs.wordDwellSecondMs,
            labelFormat = R.string.settings_word_dwell_second,
            resetText = R.string.settings_word_dwell_reset,
            note = R.string.settings_word_dwell_second_note,
        ) { prefs.wordDwellSecondMs = it },
        stepSliderBlock(
            minValue = Prefs.MIN_WORD_DWELL_THIRD_MS,
            maxValue = Prefs.MAX_WORD_DWELL_THIRD_MS,
            step = Prefs.WORD_DWELL_STEP_MS,
            defaultValue = Prefs.DEFAULT_WORD_DWELL_THIRD_MS,
            initial = prefs.wordDwellThirdMs,
            labelFormat = R.string.settings_word_dwell_third,
            resetText = R.string.settings_word_dwell_reset,
            note = R.string.settings_word_dwell_third_note,
        ) { prefs.wordDwellThirdMs = it },
        spillDepthBlock(),
    )

    /**
     * はみ出しの深さ (アルテ word strokes, W2, design §17.3 B): how far out of the 12 keys
     * the finger must go for a spill (T → out right → back = D), in % of the key width
     * (10–45, steps of 5, default 30). Always short of the cancel (50 %). Word strokes
     * only (the syllable swipe has no spills), so greyed out with the dwell sliders.
     * Saved on release; the open keyboard takes it from its next touch.
     */
    private fun spillDepthBlock(): SliderBlock = stepSliderBlock(
        minValue = Prefs.MIN_WORD_SPILL_DEPTH_PERCENT,
        maxValue = Prefs.MAX_WORD_SPILL_DEPTH_PERCENT,
        step = Prefs.WORD_SPILL_DEPTH_STEP_PERCENT,
        defaultValue = Prefs.DEFAULT_WORD_SPILL_DEPTH_PERCENT,
        initial = prefs.wordSpillDepthPercent,
        labelFormat = R.string.settings_word_spill_depth,
        resetText = R.string.settings_word_dwell_reset,
        note = R.string.settings_word_spill_depth_note,
    ) { prefs.wordSpillDepthPercent = it }

    /**
     * 機能キーの幅 ([FunctionKeyWidth]): the function key columns of アルテ, アルテ改,
     * アルテ改2 and the 10-key, 70–110 % of each layout's standard in steps of 5 (default
     * 100, the look before the setting). Saved on release; the service lays the open
     * keyboard out again, and the guide and the stroke debug figures take the placed keys.
     */
    private fun functionKeyWidthBlock(): SliderBlock = stepSliderBlock(
        minValue = FunctionKeyWidth.MIN_PERCENT,
        maxValue = FunctionKeyWidth.MAX_PERCENT,
        step = FunctionKeyWidth.STEP_PERCENT,
        defaultValue = FunctionKeyWidth.DEFAULT_PERCENT,
        initial = prefs.functionKeyWidthPercent,
        labelFormat = R.string.settings_function_key_width,
        resetText = R.string.settings_function_key_width_reset,
        note = R.string.settings_function_key_width_note,
    ) { prefs.functionKeyWidthPercent = it }

    private class SliderBlock(val row: View, val controls: List<View>)

    /** Slider for the width of the docked keyboard, in steps of 5 % of the screen width. */
    private fun dockWidthBlock(): SliderBlock {
        val label = ui.label("")
        fun show(percent: Int) {
            label.text = getString(R.string.settings_dock_width, percent)
        }
        val steps = (Prefs.MAX_DOCK_WIDTH_PERCENT - Prefs.MIN_DOCK_WIDTH_PERCENT) / DOCK_WIDTH_STEP
        val slider = SeekBar(this).apply {
            max = steps
            progress = (prefs.keyboardDockWidthPercent - Prefs.MIN_DOCK_WIDTH_PERCENT) / DOCK_WIDTH_STEP
            minimumHeight = ui.dp(48f)
            ui.tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val percent = Prefs.MIN_DOCK_WIDTH_PERCENT + progress * DOCK_WIDTH_STEP
                    show(percent)
                    // Applied while dragging, so an open keyboard resizes live.
                    if (fromUser) prefs.keyboardDockWidthPercent = percent
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })
        }
        show(prefs.keyboardDockWidthPercent)
        val reset = ui.secondaryButton(getString(R.string.settings_dock_width_reset)) {
            prefs.keyboardDockWidthPercent = Prefs.DEFAULT_DOCK_WIDTH_PERCENT
            slider.progress = (Prefs.DEFAULT_DOCK_WIDTH_PERCENT - Prefs.MIN_DOCK_WIDTH_PERCENT) / DOCK_WIDTH_STEP
        }
        val resetRow = LinearLayout(this).apply {
            gravity = Gravity.END
            addView(reset)
        }
        return SliderBlock(ui.block(label, slider, resetRow), listOf(slider, reset))
    }

    /**
     * Ten-step slider for how easily a touch turns into a flick. Further right is more
     * sensitive, i.e. a shorter threshold, so the steps run from the largest dp value down.
     */
    private fun flickSensitivityBlock(): View {
        val thresholds = Prefs.FLICK_THRESHOLDS_DP.reversedArray()
        val label = ui.label("")
        fun show(progress: Int) {
            val dp = thresholds[progress]
            val format = if (dp == Prefs.DEFAULT_FLICK_THRESHOLD_DP) {
                R.string.settings_flick_sensitivity_default
            } else {
                R.string.settings_flick_sensitivity
            }
            label.text = getString(format, progress + 1, thresholds.size, dp)
        }
        val initial = thresholds.indexOf(prefs.flickThresholdDp)
        val slider = SeekBar(this).apply {
            max = thresholds.size - 1
            progress = initial
            minimumHeight = ui.dp(48f)
            ui.tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    show(progress)
                    // Applied while dragging, so an open keyboard picks it up right away.
                    if (fromUser) prefs.flickThresholdDp = thresholds[progress]
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })
        }
        show(initial)
        return ui.block(
            label,
            slider,
            ui.label(getString(R.string.settings_flick_sensitivity_note), 14f, ui.secondary),
        )
    }

    /** Numbers and flags only; never any typed text. */
    private fun diagnosticsText(): String {
        val zenz = ZenzManager.current
        return buildString {
            append("service=").append(if (MozcEngine.current != null) "running" else "stopped").append('\n')
            append("engine_ready=").append(Diagnostics.engineReady).append('\n')
            append("config_live_conversion=").append(Diagnostics.configLiveConversion).append('\n')
            append("config_zenz=").append(Diagnostics.configZenz).append('\n')
            append("config_zenz_timeout_msec=").append(Diagnostics.configZenzTimeoutMsec).append('\n')
            append("zenz_state=").append(zenz?.state?.name ?: "-").append('\n')
            append("zenz_error=").append(zenz?.lastError ?: "-").append('\n')
            append("keys_sent=").append(Diagnostics.keysSent.get()).append('\n')
            append("live_conversion_callbacks=").append(Diagnostics.liveConversionCallbacks.get()).append('\n')
            append("zenz_callbacks=").append(Diagnostics.zenzCallbacks.get()).append('\n')
            append("zenz_pending_outputs=").append(Diagnostics.zenzPendingOutputs.get()).append('\n')
            append("zenz_applied_outputs=").append(Diagnostics.zenzAppliedOutputs.get()).append('\n')
            append("commit_undo_sent=").append(Diagnostics.commitUndoSent.get()).append('\n')
            append("commit_undo_rejected=").append(Diagnostics.commitUndoRejected.get()).append('\n')
            append("commit_all_sent=").append(Diagnostics.commitAllSent.get()).append('\n')
            append("--- zenz runtime ---\n")
            append(zenz?.nativeStats()?.ifEmpty { "-" } ?: "-")
        }
    }

    private fun statusText(): String {
        val dictionary = hasAsset(MozcEngine.DATA_ASSET)
        val model = hasAsset(ZenzManager.MODEL_ASSET)
        return buildString {
            append(getString(if (dictionary) R.string.status_dictionary_ok else R.string.status_dictionary_missing))
            append('\n')
            append(getString(if (model) R.string.status_model_ok else R.string.status_model_missing))
        }
    }

    private fun hasAsset(path: String): Boolean = try {
        assets.open(path).close()
        true
    } catch (e: IOException) {
        false
    }

    private companion object {
        const val HEIGHT_STEP = 5
        const val DOCK_WIDTH_STEP = 5
        const val CANDIDATE_ROW_HEIGHT_STEP = 2
        const val CANDIDATE_FONT_SIZE_STEP = 1
        const val THEME_COLUMNS = 4
    }
}
