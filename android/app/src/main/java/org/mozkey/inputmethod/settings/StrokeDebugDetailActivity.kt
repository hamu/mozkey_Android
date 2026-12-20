package org.mozkey.inputmethod.settings

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import org.mozkey.inputmethod.R
import org.mozkey.inputmethod.keyboard.StrokeAnalysis
import org.mozkey.inputmethod.keyboard.StrokeRecord
import kotlin.math.roundToInt

/**
 * One recorded stroke (design stroke-debug): [StrokeTraceView] with its replay buttons,
 * then the result, the cells passed and registered, and the timeline of corners,
 * events and 惜しい曲がり, with a legend.
 */
class StrokeDebugDetailActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        content = ui.createPage(this)
        val index = intent.getIntExtra(EXTRA_INDEX, -1)
        val startedAt = intent.getLongExtra(EXTRA_STARTED_AT, -1L)
        StrokeDebugLog.load(this) { records ->
            if (isFinishing || isDestroyed) return@load
            // The index first; the time decides if the file changed meanwhile (oldest dropped).
            val record = records.getOrNull(index)?.takeIf { it.startedAt == startedAt }
                ?: records.lastOrNull { it.startedAt == startedAt }
            if (record == null) {
                content.addView(ui.header(getString(R.string.stroke_debug_title), getString(R.string.stroke_debug_missing)))
            } else {
                render(record)
            }
        }
    }

    private fun render(r: StrokeRecord) {
        val title = if (r.romaji.isEmpty()) r.outcome.label else r.kana
        content.addView(
            ui.header(title, "${StrokeAnalysis.time(r.startedAt)}・${r.mode.label}・${r.outcome.label}・${r.durationMs} ms"),
        )

        val trace = StrokeTraceView(this, ui).apply { show(r) }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ui.dp(12f), 0, 0)
            addView(
                ui.primaryButton(getString(R.string.stroke_debug_play)) { trace.play(1f) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                ui.secondaryButton(getString(R.string.stroke_debug_play_slow)) { trace.play(0.25f) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(8f) },
            )
        }
        content.addView(ui.card(ui.block(trace, buttons)))

        val passed = StrokeAnalysis.passedCells(r)
        val registered = StrokeAnalysis.registeredCells(r)
        val notRegistered = passed.filter { it >= 0 && it !in registered }.distinct()
        val facts = buildString {
            append("送られたローマ字: ").append(r.romaji.ifEmpty { "（なし）" })
            if (r.romaji.isNotEmpty()) append(" → ").append(r.kana)
            append("\n所要時間: ").append(r.durationMs).append(" ms")
            append("\n通ったセル: ").append(StrokeAnalysis.cellPath(r, passed))
            append("\n文字になったセル: ").append(registered.joinToString(" ") { r.cells.getOrNull(it)?.label ?: "?" })
            if (notRegistered.isNotEmpty()) {
                append("\n通っただけのセル: ").append(notRegistered.joinToString(" ") { r.cells[it].label })
            }
            val misses = StrokeAnalysis.nearMisses(r)
            if (misses.isNotEmpty()) {
                append("\n惜しい曲がり（推定）: ")
                append(misses.joinToString("、") { "${r.cells.getOrNull(it.cell)?.label ?: "外"} ${it.bendDeg.roundToInt()}°" })
            }
        }
        content.addView(ui.sectionTitle(getString(R.string.stroke_debug_facts)))
        content.addView(ui.card(ui.block(ui.label(facts, 14f).apply { setLineSpacing(ui.dp(3f).toFloat(), 1f) })))

        val timeline = StrokeAnalysis.timeline(r)
        content.addView(ui.sectionTitle(getString(R.string.stroke_debug_timeline)))
        content.addView(
            ui.card(
                ui.block(
                    ui.label(timeline.joinToString("\n").ifEmpty { getString(R.string.stroke_debug_timeline_empty) }, 12.5f)
                        .apply {
                            typeface = Typeface.MONOSPACE
                            setTextIsSelectable(true)
                            setLineSpacing(ui.dp(2f).toFloat(), 1f)
                        },
                ),
            )
        )

        content.addView(ui.sectionTitle(getString(R.string.stroke_debug_legend_title)))
        content.addView(
            ui.card(
                ui.block(
                    ui.label(getString(R.string.stroke_debug_legend), 13f, ui.secondary)
                        .apply { setLineSpacing(ui.dp(3f).toFloat(), 1f) },
                ),
            )
        )
    }

    companion object {
        const val EXTRA_INDEX = "index"
        const val EXTRA_STARTED_AT = "started_at"
    }
}
