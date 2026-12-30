package org.mozkey.inputmethod.settings

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import org.mozkey.inputmethod.R

/**
 * How to use the アルテ word strokes (design §21): one card per gesture, each with an
 * animation of the finger drawing an example word (ArteWordDemoView) over a short
 * explanation. Opened from the settings screen, next to 「アルテのなぞり入力」. The
 * animations show アルテ; with アルテ改 (or アルテ改2) chosen a card on top lists the differences.
 */
class ArteWordHelpActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        content = ui.createPage(this)

        content.addView(ui.header(getString(R.string.arte_help_title), getString(R.string.arte_help_subtitle)))
        content.addView(ui.card(ui.block(note(R.string.arte_help_intro))))
        // アルテ改 (design new-layout §3.1 A0, §4.1 D): the animations are drawn on アルテ;
        // with アルテ改 chosen, a card on top says what differs (no separate animations).
        when (Prefs(this).kanaLayout) {
            KanaLayout.ARTE_KAI -> {
                content.addView(ui.sectionTitle(getString(R.string.arte_help_kai_title)))
                content.addView(ui.card(ui.block(note(R.string.arte_help_kai_text))))
            }
            // アルテ改2 (design new-layout §8.7): the same way, a card on top for the 4 × 4 keys.
            KanaLayout.ARTE_ZIGZAG -> {
                content.addView(ui.sectionTitle(getString(R.string.arte_help_zigzag_title)))
                content.addView(ui.card(ui.block(note(R.string.arte_help_zigzag_text))))
            }
            // アルテ改3 (design new-layout §8.9, §8.10.6): アルテ改2's card for the 4 × 5 keys.
            KanaLayout.ARTE_ZIGZAG5 -> {
                content.addView(ui.sectionTitle(getString(R.string.arte_help_zigzag5_title)))
                content.addView(ui.card(ui.block(note(R.string.arte_help_zigzag5_text))))
            }
            else -> {}
        }

        section(
            R.string.arte_help_corner_title, R.string.arte_help_corner_text,
            ArteWordDemo.KYOUTO to R.string.arte_help_corner_kyouto,
        )
        // The waits as set now (止まり連打の待ち時間, design §24); the animations keep the default.
        val timing = Prefs(this).wordDwellTiming
        section(
            R.string.arte_help_rest_title,
            getString(
                R.string.arte_help_rest_text,
                dwellSecondsText(timing.until(2)), dwellSecondsText(timing.until(3)),
            ),
            ArteWordDemo.KONNICHIWA to R.string.arte_help_rest_konnichiwa,
            ArteWordDemo.KITTE to R.string.arte_help_rest_kitte,
        )
        section(
            R.string.arte_help_spill_title, R.string.arte_help_spill_text,
            ArteWordDemo.TABERU to R.string.arte_help_spill_taberu,
            ArteWordDemo.KOHII to R.string.arte_help_spill_kohii,
            ArteWordDemo.RAPPA to R.string.arte_help_spill_rappa,
        )
        section(
            R.string.arte_help_loop_title, R.string.arte_help_loop_text,
            ArteWordDemo.GAKKOU to R.string.arte_help_loop_gakkou,
            ArteWordDemo.MANGA to R.string.arte_help_loop_manga,
        )
        section(
            R.string.arte_help_cancel_title, R.string.arte_help_cancel_text,
            ArteWordDemo.CANCEL to R.string.arte_help_cancel_example,
        )
        // 6. The ⌫ flick (design §22): its own animation (the text field and ⌫, not the 12 keys).
        content.addView(ui.sectionTitle(getString(R.string.arte_help_erase_title)))
        content.addView(
            ui.card(
                ui.block(note(R.string.arte_help_erase_text)),
                ui.block(
                    ArteEraseDemoView(this, ArteEraseDemo.KYOUTO_IKITAI, ui),
                    ui.label(getString(R.string.arte_help_erase_example), 13f, ui.secondary)
                        .apply { setPadding(0, ui.dp(6f), 0, 0) },
                ),
            )
        )

        content.addView(ui.sectionTitle(getString(R.string.arte_help_modes_title)))
        content.addView(ui.card(ui.block(note(R.string.arte_help_modes_text))))
    }

    /** A titled card: the explanation, then each example's animation with its caption. */
    private fun section(title: Int, text: Int, vararg examples: Pair<ArteWordDemo, Int>) =
        section(title, getString(text), *examples)

    private fun section(title: Int, text: String, vararg examples: Pair<ArteWordDemo, Int>) {
        content.addView(ui.sectionTitle(getString(title)))
        val rows = ArrayList<View>()
        rows.add(ui.block(note(text)))
        for ((demo, caption) in examples) {
            rows.add(
                ui.block(
                    ArteWordDemoView(this, demo, ui),
                    ui.label(getString(caption), 13f, ui.secondary).apply { setPadding(0, ui.dp(6f), 0, 0) },
                )
            )
        }
        content.addView(ui.card(*rows.toTypedArray()))
    }

    private fun note(text: Int) = note(getString(text))

    private fun note(text: String) = ui.label(text, 15f).apply { setLineSpacing(ui.dp(3f).toFloat(), 1f) }
}

/** [ms] as seconds for the help text, without trailing zeros: 250 → "0.25", 400 → "0.4", 1000 → "1". */
internal fun dwellSecondsText(ms: Long): String =
    java.math.BigDecimal.valueOf(ms, 3).stripTrailingZeros().toPlainString()
