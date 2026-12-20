package org.mozkey.inputmethod.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import org.mozkey.inputmethod.R
import org.mozkey.inputmethod.keyboard.StrokeAnalysis
import org.mozkey.inputmethod.keyboard.StrokeRecord

/**
 * なぞり入力のデバッグ記録の一覧 (design stroke-debug): the summary, the delete-all
 * button, and the records newest first (time, result, duration; the cells passed
 * underneath). A tap opens [StrokeDebugDetailActivity]. Everything stays on the device.
 */
class StrokeDebugActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var content: LinearLayout
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        content = ui.createPage(this)
    }

    override fun onResume() {
        super.onResume()
        StrokeDebugLog.load(this) { records -> if (!isFinishing && !isDestroyed) render(records) }
    }

    private fun render(records: List<StrokeRecord>) {
        content.removeAllViews()
        content.addView(ui.header(getString(R.string.stroke_debug_title), getString(R.string.stroke_debug_subtitle)))

        val state = getString(if (prefs.strokeDebug) R.string.stroke_debug_state_on else R.string.stroke_debug_state_off)
        content.addView(ui.card(ui.block(ui.label(state, 14f, ui.secondary))))

        content.addView(ui.sectionTitle(getString(R.string.stroke_debug_summary)))
        content.addView(
            ui.card(
                ui.block(
                    ui.label(StrokeAnalysis.summaryText(StrokeAnalysis.summarize(records)), 14f)
                        .apply { setLineSpacing(ui.dp(3f).toFloat(), 1f) },
                ),
                ui.block(
                    ui.secondaryButton(getString(R.string.stroke_debug_clear)) { confirmClear() }
                        .apply { isEnabled = records.isNotEmpty(); alpha = if (records.isEmpty()) 0.4f else 1f },
                ),
            )
        )

        if (records.isEmpty()) return
        content.addView(ui.sectionTitle(getString(R.string.stroke_debug_list, records.size)))
        // Newest first; the index in the file (oldest first) identifies the record for the detail screen.
        val rows = records.indices.reversed().map { i ->
            val r = records[i]
            val subtitle = "${r.mode.label}・${r.outcome.label}\n${StrokeAnalysis.cellPath(r)}"
            ui.actionRow(StrokeAnalysis.listLine(r), subtitle) {
                startActivity(
                    Intent(this, StrokeDebugDetailActivity::class.java)
                        .putExtra(StrokeDebugDetailActivity.EXTRA_INDEX, i)
                        .putExtra(StrokeDebugDetailActivity.EXTRA_STARTED_AT, r.startedAt),
                )
            }
        }
        content.addView(ui.card(*rows.toTypedArray()))
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setMessage(R.string.stroke_debug_clear_confirm)
            .setPositiveButton(R.string.stroke_debug_clear) { _, _ ->
                StrokeDebugLog.clear(this) { StrokeDebugLog.load(this) { if (!isFinishing && !isDestroyed) render(it) } }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
