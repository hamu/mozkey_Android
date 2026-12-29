package org.mozkey.inputmethod.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.mozkey.inputmethod.engine.StrokeEraseState
import kotlin.math.abs
import kotlin.math.sign

/**
 * Software keyboard: draws a [KeyboardLayout] and turns touches into [KeyAction]s.
 *
 * Supports tap, four-direction flick, key repeat and long press. A second finger
 * landing while the first is still down commits the first key, so fast two-thumb
 * typing on the QWERTY layouts does not drop characters.
 *
 * In the turn flick style, and always on アルテ, it also recognizes the trim flick
 * (design notes §12, アルテ design §6.4): a touch that starts on a release-fired
 * function key, or on the candidate bar (handed over through
 * [CandidateBarView.TrimTarget]), and is released inside the character key area
 * types "っ" (sent in the encoding of the layout's table, [KeyboardLayout.trim]).
 *
 * On the アルテ layout, a touch that starts on a consonant key or Y is recognized by
 * [StrokeEngine] (design arte-romaji §3, §6): tap, flick consonant, a stroke to a vowel
 * cell, or a swipe through several cells (きょう, てん), sent once on release.
 * With [arteWordStroke], every アルテ key starts a [WordStrokeEngine] touch instead: a
 * whole word in one stroke (design arte-romaji §17), with its own guide.
 */
class KeyboardView(context: Context) : View(context), CandidateBarView.TrimTarget {

    interface Listener {
        fun onKey(action: KeyAction)

        /**
         * Called once a release-fired key has been held (not flicked) for [LONG_PRESS_MS].
         * Returns true when the long press was handled and the key must not fire on
         * release (felt as a long-press haptic); false leaves the key a plain tap.
         */
        fun onLongPress(action: KeyAction): Boolean

        /**
         * What an アルテ stroke entered (a word stroke, or a syllable stroke that left its
         * key): sent like [onKey], but remembered so a ⌫ flick can erase it whole (design §22).
         */
        fun onStroke(action: KeyAction) = onKey(action)
    }

    var listener: Listener? = null
    var hapticEnabled = true

    /** Shows the flick targets around a pressed flick key. */
    var flickPreviewEnabled = true

    /** Distance a finger has to move before a touch becomes a flick, in dp. */
    var flickThresholdDp = DEFAULT_FLICK_THRESHOLD_DP
        set(value) {
            field = value
            flickThreshold = dp(value)
        }

    /**
     * Turn flick style: keys with a [Key.turnRoot] are recognized by [TurnEngine]
     * and show the turn guide. Off = the plain flick, untouched.
     */
    var turnFlickEnabled = false
        set(value) {
            if (field != value) {
                field = value
                // A touch in progress keeps the style it started with.
                invalidate()
            }
        }

    /**
     * Trim flick (design notes §12): on the 12-key kana flick keyboard only together
     * with [turnFlickEnabled]; on アルテ also without it (decision 8). See
     * [KeyboardLayout.trimActive]. Off = everything behaves as before.
     */
    var trimFlickEnabled = true

    /**
     * Turn flick digits (design notes §16.9-6): off = keys use
     * [Key.turnRootWithoutNumbers], so no digit is selected or shown in the guide. Only
     * used together with [turnFlickEnabled]; a touch in progress keeps its tree.
     */
    var turnNumbersEnabled = true

    /**
     * アルテ: resting in a vowel cell registers it (owner's decision 10), as a corner
     * would in a swipe. Implemented but off; no setting yet.
     */
    var strokeDwellRegister = false

    /**
     * アルテ word strokes (design arte-romaji §17, the setting "なぞり入力: 単語"): every
     * アルテ key starts a [WordStrokeEngine] touch. Off = the syllable swipe of
     * [StrokeEngine], untouched. A touch in progress keeps the engine it started with.
     */
    var arteWordStroke = false

    /**
     * The word strokes' rest schedule (design §24, the settings 「止まり連打の待ち時間」):
     * on a cell and out of the 12 keys alike. The syllable swipe does not use it. A touch
     * in progress keeps the schedule it started with.
     */
    var wordDwellTiming = WordStrokeEngine.DwellTiming.DEFAULT

    /**
     * The word strokes' 止まり連打 (the setting 「長押しで繰り返す（止まり連打）」): false = a
     * rest never adds the same letter again ([WordStrokeEngine.dwellRepeat]). The syllable
     * swipe does not use it. A touch in progress keeps what it started with.
     */
    var wordDwellRepeat = true

    /**
     * The word strokes' spill depth in cell widths (W2, the setting 「はみ出しの深さ」):
     * the spill itself, its guide and feedback and the rest out there. A touch in
     * progress keeps the depth it started with.
     */
    var wordSpillDepth = WordStrokeEngine.SPILL_DISTANCE_FACTOR

    /**
     * What a ⌫ flick to the left would erase whole (the last stroke, "きょうと"), or null
     * when there is nothing to erase that way (design §22, set by the service after every
     * output). Read when ⌫ is pressed: only then does ⌫ follow a flick and show its guide.
     */
    var strokeEraseText: String? = null

    /**
     * なぞり入力のデバッグ記録 (design stroke-debug): set by the service while the setting
     * is on and the field may be recorded (not a password / incognito field). Each アルテ
     * touch that moved past the flick distance is handed over on release, on the main
     * thread. Null = nothing is recorded (no recorder, no observer: no cost). A touch in
     * progress keeps what it started with.
     */
    var strokeRecordSink: ((StrokeRecord) -> Unit)? = null

    /** Space above / below this view that the flick guide may draw into, in pixels. */
    var overflowTop = 0f
    var overflowBottom = 0f

    /** User-selected multiplier for the key height (1.0 = default). */
    var heightScale = 1f
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    private var theme = Theme.from(context)
    private var keyboardLayout: KeyboardLayout = KeyboardLayouts.forMode(KeyboardMode.KANA_FLICK)
    private val placed = ArrayList<PlacedKey>()

    private var shifted = false
    private var shiftLocked = false
    private var enterLabel: String = KeyboardLayouts.LABEL_ENTER
    private var spaceLabel: String? = null

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val gap = dp(3f)
    private val padding = dp(4f)
    private val corner = dp(7f)
    private var flickThreshold = dp(DEFAULT_FLICK_THRESHOLD_DP)
    private val previewRect = RectF()
    private val turnBubble = RectF()
    private val turnAnchorRect = RectF()
    private val guideCell = RectF()
    private val guideParent = RectF()
    private val guidePlace = RectF()
    private val markOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trailPath = android.graphics.Path()
    private val ringRect = RectF()

    private val timer = Handler(Looper.getMainLooper())
    private var active: ActiveTouch? = null

    /** Bounding box of the character (non-function) keys: where a trim flick lands. */
    private var charArea = TrimTracker.Area(0f, 0f, 0f, 0f)

    /** The アルテ keys of the current layout and their [StrokeEngine] cells (same order). */
    private var arteKeys: List<PlacedKey> = emptyList()
    private var arteCells: List<StrokeEngine.Cell> = emptyList()

    /** A trim flick that started on the candidate bar ([startExternalTrim]). */
    private class ExternalTrim(val pointerId: Int, val offsetX: Float, val offsetY: Float, val tracker: TrimTracker)

    private var externalTrim: ExternalTrim? = null
    private val sourceLocation = IntArray(2)
    private val ownLocation = IntArray(2)

    private class PlacedKey(val key: Key, val rect: RectF)

    private class ActiveTouch(val pointerId: Int, val placed: PlacedKey, val downX: Float, val downY: Float) {
        /** -1 = center, otherwise Key.LEFT..Key.DOWN (or [TURN_OFF_CENTER] with [turn]). */
        var direction = -1
        var consumed = false

        /** Set when this touch is recognized as a turn flick. */
        var turn: TurnEngine? = null

        /** Set when this touch started on a key that can begin a trim flick. */
        var trim: TrimTracker? = null

        /** Set when this touch started on an アルテ consonant key or Y. */
        var stroke: StrokeEngine? = null

        /** Set when this touch started on an アルテ key with [arteWordStroke] on. */
        var word: WordStrokeEngine? = null

        /** The debug log of a [word] / [stroke] touch while [strokeRecordSink] is set. */
        var recorder: StrokeRecorder? = null

        /** [StrokeEngine.switchPending] as last shown (one tap of feedback when it turns on). */
        var switchShown = false

        /** [WordStrokeEngine.spillReady] as last shown (one tap of feedback when it turns on). */
        var spillShown = false

        /** ⌫ pressed while [strokeEraseText] was set: what a flick to the left erases (design §22). */
        var eraseText: String? = null

        /** The finger on ⌫ has started to the left: the erase guide shows (not on a plain tap). */
        var eraseHint = false

        /** The ⌫ flick is recognized: releasing erases the stroke (the repeat is stopped). */
        var eraseArmed = false

        /** The key repeat has started: a ⌫ flick is no longer followed. */
        var repeating = false
    }

    private val repeatRunnable = object : Runnable {
        override fun run() {
            val touch = active ?: return
            if (!touch.placed.key.repeatable) return
            if (!touch.repeating) {
                touch.repeating = true
                // Held down: the erase guide gives way to the repeat.
                if (touch.eraseText != null) invalidate()
            }
            fire(touch.placed.key.action)
            timer.postDelayed(this, REPEAT_INTERVAL_MS)
        }
    }

    /** Applies the stroke timeouts (unlatch / cancel by resting, dwell) while the finger is still. */
    private val strokeTick = Runnable {
        val touch = active ?: return@Runnable
        touch.word?.let { word ->
            val previousRegistrations = word.registrations
            if (word.tick(SystemClock.uptimeMillis())) wordChanged(touch, word, previousRegistrations)
            scheduleWordTick(word)
            return@Runnable
        }
        val stroke = touch.stroke ?: return@Runnable
        val previousTarget = stroke.target
        val previousRegistrations = stroke.registrations
        if (stroke.tick(SystemClock.uptimeMillis())) strokeChanged(touch, stroke, previousTarget, previousRegistrations)
        scheduleStrokeTick(stroke)
    }

    private val longPressRunnable = Runnable {
        val touch = active ?: return@Runnable
        if (touch.direction != -1 || touch.consumed) return@Runnable
        if (listener?.onLongPress(touch.placed.key.action) == true) {
            touch.consumed = true
            // The long press did something (⏎: everything committed, the IME picker):
            // felt at once, before the finger lifts. A long press not taken stays silent.
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }

    fun setLayout(newLayout: KeyboardLayout) {
        if (keyboardLayout === newLayout) return
        cancelTouch()
        finishExternalTrim(fire = false)
        keyboardLayout = newLayout
        requestLayout()
        invalidate()
    }

    /** Shift on (text keys drawn in upper case); [locked] shows the shift key as "⇪". */
    fun setShifted(value: Boolean, locked: Boolean = false) {
        val lock = value && locked
        if (shifted != value || shiftLocked != lock) {
            shifted = value
            shiftLocked = lock
            invalidate()
        }
    }

    /** A flick target's label, in upper case while shift is on (alphabet flick keys). */
    private fun flickLabel(flick: Flick): String = KeyboardLayouts.casedLabel(flick.label, flick.action, shifted)

    fun setEnterLabel(label: String) {
        if (enterLabel != label) {
            enterLabel = label
            invalidate()
        }
    }

    /** Overrides the space key label (for example "変換" while composing); null restores it. */
    fun setSpaceLabel(label: String?) {
        if (spaceLabel != label) {
            spaceLabel = label
            invalidate()
        }
    }

    fun refreshTheme() {
        theme = Theme.from(context)
        invalidate()
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun rowHeightPx(): Float {
        // Shrink the keys on short (landscape) windows so the app stays visible.
        val screenHeightDp = resources.configuration.screenHeightDp
        val scale = if (screenHeightDp in 1 until 480) 0.78f else 1f
        return dp(keyboardLayout.rowHeightDp * scale * heightScale)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (rowHeightPx() * keyboardLayout.rows.size + padding * 2).toInt()
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        placeKeys(w)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        placeKeys(width)
    }

    private fun placeKeys(viewWidth: Int) {
        placed.clear()
        charArea = TrimTracker.Area(0f, 0f, 0f, 0f)
        arteKeys = emptyList()
        arteCells = emptyList()
        if (viewWidth <= 0) return
        val rowHeight = rowHeightPx()
        val available = viewWidth - padding * 2
        // All rows share the unit width of the widest row so columns line up.
        val maxWeight = keyboardLayout.rows.maxOf { row -> row.sumOf { it.weight.toDouble() } }.toFloat()
        val unit = available / maxWeight
        var top = padding
        for (row in keyboardLayout.rows) {
            val rowWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            var left = padding + (available - rowWeight * unit) / 2f
            for (key in row) {
                val keyWidth = key.weight * unit
                placed.add(
                    PlacedKey(
                        key,
                        RectF(left + gap / 2, top + gap / 2, left + keyWidth - gap / 2, top + rowHeight - gap / 2),
                    )
                )
                left += keyWidth
            }
            top += rowHeight
        }
        // Gaps between the character keys belong to the area as well.
        val chars = placed.filter { !it.key.functional }
        if (chars.isNotEmpty()) {
            charArea = TrimTracker.Area(
                chars.minOf { it.rect.left }, chars.minOf { it.rect.top },
                chars.maxOf { it.rect.right }, chars.maxOf { it.rect.bottom },
            )
        }
        val arte = placed.mapNotNull { item ->
            val r = item.rect
            ArteLayout.cell(item.key, TrimTracker.Area(r.left, r.top, r.right, r.bottom))?.let { item to it }
        }
        arteKeys = arte.map { it.first }
        arteCells = arte.map { it.second }
    }

    private fun displayLabel(key: Key): String {
        val action = key.action
        if (action is KeyAction.Function) {
            when (action.key) {
                FunctionKey.ENTER -> return enterLabel
                FunctionKey.SPACE -> spaceLabel?.let { return it }
                FunctionKey.SHIFT -> if (shiftLocked) return KeyboardLayouts.LABEL_SHIFT_LOCKED
                else -> {}
            }
        }
        return KeyboardLayouts.casedLabel(key.label, action, shifted)
    }

    override fun onDraw(canvas: Canvas) {
        // Fill only this view's own area: the parent does not clip its children, so
        // Canvas.drawColor() would also paint over the candidate bar above.
        keyPaint.color = theme.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), keyPaint)
        outlinePaint.color = theme.hintText
        outlinePaint.strokeWidth = dp(1f)
        val touch = active
        val guide = flickPreviewEnabled
        val trimKey = trimTarget()
        for (item in placed) {
            val key = item.key
            val rect = item.rect
            // An armed trim flick will not fire the key it started on: drawn unpressed.
            val pressed = touch != null && touch.placed === item && touch.trim?.armed != true
            // Without the guide, the character key under an armed trim flick shows "っ".
            val trimHere = !guide && item === trimKey
            val shiftOn = shifted && (key.action as? KeyAction.Function)?.key == FunctionKey.SHIFT

            // With the flick guide the pressed key stands for "no flick" and is
            // highlighted only while the center is selected.
            val centerSelected = pressed && key.hasFlicks && (!guide || touch.direction == -1)
            // The enter key is the one accent-colored key, as on most keyboards.
            val isEnter = (key.action as? KeyAction.Function)?.key == FunctionKey.ENTER
            val accented = centerSelected || shiftOn || (isEnter && !pressed) || trimHere
            keyPaint.color = when {
                accented -> theme.accent
                pressed -> theme.pressedKey
                key.functional -> theme.functionalKey
                else -> theme.key
            }
            // Borderless themes draw a key shape only where it carries meaning.
            if (theme.keyBorders || accented || pressed) {
                canvas.drawRoundRect(rect, corner, corner, keyPaint)
            }

            var label = displayLabel(key)
            val turn = if (pressed) touch.turn else null
            val stroke = if (pressed) touch.stroke else null
            val word = if (pressed) touch.word else null
            if (word != null) {
                if (word.switchPending) {
                    if (!guide) label = ArteLayout.NUMBER_SWITCH_LABEL
                } else if (word.plainDirection >= 0) {
                    if (!guide) key.flicks.getOrNull(word.plainDirection)?.let { label = flickLabel(it) }
                } else if (!guide) {
                    // Without the guide the key shows what a release would enter ("きょうと", "×"),
                    // and the flick letter coming back would add while spilled out ("たB", W2).
                    if (!word.atRest) {
                        label = when {
                            word.cancelPending -> CANCEL_MARK
                            word.spillReady -> RomajiComposer.compose(word.registeredRomajiBeforeSpill()) + spillLetters(word)
                            // A loop under way (W3): what closing it puts in ("あG").
                            word.loopCell >= 0 -> RomajiComposer.compose(word.registeredRomajiBeforeLoop()) + loopLetters(word)
                            else -> RomajiComposer.compose(word.romaji())
                        }
                    }
                } else if (word.leftOrigin && word.latchedFlick >= 0) {
                    key.flicks.getOrNull(word.latchedFlick)?.let { label = it.label }
                }
            } else if (stroke != null) {
                if (stroke.switchPending) {
                    // S → up / S → K: the 10-key (Phase 3); with the guide its bubble is highlighted.
                    if (!guide) label = ArteLayout.NUMBER_SWITCH_LABEL
                } else if (stroke.plainDirection >= 0) {
                    // A vowel key's plain flick: as any flick key (the guide highlights the bubble).
                    if (!guide) key.flicks.getOrNull(stroke.plainDirection)?.let { label = flickLabel(it) }
                } else if (!guide) {
                    // Without the guide the key shows what a release would enter ("ぎ", "ky").
                    if (!stroke.atRest) label = ArteKana.preview(stroke.romaji())
                } else if (stroke.leftOrigin && stroke.latchedFlick >= 0) {
                    // The flick bubbles are gone: the key shows the latched consonant ("G").
                    key.flicks.getOrNull(stroke.latchedFlick)?.let { label = it.label }
                }
            } else if (turn != null) {
                // Without the guide the key shows what a release would enter ("ぎ").
                if (!guide && !turn.atRoot) label = turn.node.label
            } else if (pressed && !guide && touch.direction >= 0) {
                key.flicks.getOrNull(touch.direction)?.let { label = flickLabel(it) }
            }
            if (trimHere) label = TurnTables.TRIM_OUTPUT
            // Without the guide, ⌫ flicked shows what goes ("×きょうと").
            if (pressed && !guide && touch.eraseArmed) touch.eraseText?.let { label = CANCEL_MARK + it }

            labelPaint.color = if (accented) theme.onAccent else theme.text
            val base = rect.height() * if (key.functional || label.length > 1) 0.30f else 0.42f
            labelPaint.textSize = base
            // Long labels ("space", "小゛゜") must not overflow the key.
            val maxWidth = rect.width() - dp(6f)
            val measured = labelPaint.measureText(label)
            if (measured > maxWidth) labelPaint.textSize = base * maxWidth / measured
            val baseline = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(label, rect.centerX(), baseline, labelPaint)

            if (key.hasFlicks && !pressed) drawFlickHints(canvas, key, rect)
        }
        val wordTouch = touch?.word
        if (flickPreviewEnabled && touch != null && wordTouch != null) {
            drawWordGuide(canvas, touch, wordTouch)
        } else if (flickPreviewEnabled && touch != null && touch.placed.key.hasFlicks) {
            val turn = touch.turn
            val stroke = touch.stroke
            when {
                stroke != null -> drawStrokeGuide(canvas, touch, stroke)
                turn != null -> drawTurnGuide(canvas, touch, turn)
                else -> drawFlickPreview(canvas, touch)
            }
        }
        if (guide && touch != null) drawEraseGuide(canvas, touch)
        // Trim flick guide: a "っ" bubble over the character key under the finger.
        if (guide && trimKey != null) {
            val rect = trimKey.rect
            drawTurnBubble(canvas, rect, TurnTables.TRIM_OUTPUT, true, rect.height())
        }
    }

    /**
     * ⌫ flick guide (design §22): once the finger on ⌫ (with a stroke to erase, before
     * the repeat starts) has started to the left, a bubble above ⌫ reaching left,
     * "← まるごと きょうと"; once the flick is recognized it turns to the accent color,
     * "きょうと をまるごと消す". Above the key row so the finger moving left does not hide
     * it; not on a plain tap, so quick taps do not flash it.
     */
    private fun drawEraseGuide(canvas: Canvas, touch: ActiveTouch) {
        val text = touch.eraseText ?: return
        val armed = touch.eraseArmed
        if (!armed && (touch.repeating || !touch.eraseHint)) return
        val label = if (armed) "$text$ERASE_ARMED_SUFFIX" else "$ERASE_HINT_PREFIX$text"
        val r = touch.placed.rect
        val keyHeight = r.height()
        labelPaint.textSize = keyHeight * 0.42f
        val w = (labelPaint.measureText(label) + dp(16f))
            .coerceAtLeast(r.width() * 1.5f)
            .coerceAtMost(r.right - padding)
        val room = r.top - gap + overflowTop
        val h = keyHeight.coerceAtMost(room).coerceAtLeast(keyHeight * 0.45f)
        val bottom = r.top - gap
        previewRect.set(r.right - w, bottom - h, r.right, bottom)
        drawTurnBubble(canvas, previewRect, label, armed, keyHeight)
    }

    /** The character key under an armed trim flick, or null. */
    private fun trimTarget(): PlacedKey? {
        val tracker = active?.trim?.takeIf { it.armed } ?: externalTrim?.tracker?.takeIf { it.armed } ?: return null
        return findCharKey(tracker.x, tracker.y)
    }

    /**
     * Flick guide: one bubble per flick target, placed on the side of the pressed
     * key the finger has to move to, with the currently selected one highlighted.
     * Bubbles may extend over the candidate bar (top row) and into the padding
     * below the keys; the parent view disables child clipping for that.
     */
    private fun drawFlickPreview(canvas: Canvas, touch: ActiveTouch) {
        val key = touch.placed.key
        val rect = touch.placed.rect
        val minimum = rect.height() * 0.45f

        for (direction in Key.LEFT..Key.DOWN) {
            val flick = key.flicks.getOrNull(direction) ?: continue
            when (direction) {
                Key.LEFT -> previewRect.set(rect.left - gap - rect.width(), rect.top, rect.left - gap, rect.bottom)
                Key.RIGHT -> previewRect.set(rect.right + gap, rect.top, rect.right + gap + rect.width(), rect.bottom)
                Key.UP -> {
                    // Room above: the rest of this view plus the candidate bar.
                    val room = rect.top - gap + overflowTop
                    val bubble = rect.height().coerceAtMost(room).coerceAtLeast(minimum)
                    val bottom = rect.top - gap
                    previewRect.set(rect.left, bottom - bubble, rect.right, bottom)
                }
                else -> {
                    // Room below: the rest of this view plus the padding under it.
                    // Without enough room the bubble overlaps the lower part of the key.
                    val room = height - rect.bottom - gap + overflowBottom
                    val bubble = rect.height().coerceAtMost(room).coerceAtLeast(minimum)
                    val top = (rect.bottom + gap).coerceAtMost(height + overflowBottom - bubble)
                    previewRect.set(rect.left, top, rect.right, top + bubble)
                }
            }
            // Keep the side bubbles inside the keyboard.
            if (previewRect.left < 0f) previewRect.offset(-previewRect.left, 0f)
            if (previewRect.right > width) previewRect.offset(width - previewRect.right, 0f)

            val selected = touch.direction == direction
            keyPaint.color = if (selected) theme.accent else theme.key
            canvas.drawRoundRect(previewRect, corner, corner, keyPaint)
            if (!selected) canvas.drawRoundRect(previewRect, corner, corner, outlinePaint)

            labelPaint.color = if (selected) theme.onAccent else theme.text
            labelPaint.textSize = minOf(rect.height() * 0.42f, previewRect.height() * 0.62f)
            val baseline = previewRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(flickLabel(flick), previewRect.centerX(), baseline, labelPaint)
        }
    }

    /**
     * アルテ stroke guide (design arte-romaji §5). While the finger is on its key, the
     * plain flick bubbles (the latched one highlighted). Once it has left the key: every
     * target cell shows what a release there would enter (か き く け こ / ky), the
     * current target is filled with the accent color, and a bubble one key above the
     * finger shows the result ("き"), since the finger hides the cell under it.
     *
     * Swipe (Phase 2): the cells registered so far (Y, vowel 1, N …) get an accent
     * ring, the map shows what each next cell would make of the whole swipe
     * (after K → O: こあ こい こう こえ こん), the target stays highlighted while it is
     * the element just registered (the finger still on Y or on vowel 1), and the result
     * bubble widens for several kana ("きょう").
     *
     * Phase 3: while a release would switch to the 10-key (S → K), the plain flick
     * bubbles are shown with S's "123" bubble selected.
     */
    private fun drawStrokeGuide(canvas: Canvas, touch: ActiveTouch, stroke: StrokeEngine) {
        // A pending up switch (S → K, Phase 3) keeps the flick bubbles: the "123" bubble
        // above the key (over K) is the selected one.
        // A vowel key's plain flick (no flick consonant latched) keeps the flick bubbles too.
        if (!stroke.leftOrigin || stroke.switchPending || stroke.plainDirection >= 0) {
            drawFlickPreview(canvas, touch)
            return
        }
        val keyRect = touch.placed.rect
        val keyHeight = keyRect.height()
        val result = ArteKana.preview(stroke.romaji())
        for (i in stroke.elements) {
            val rect = arteKeys.getOrNull(i)?.rect ?: continue
            markOutlinePaint.color = theme.accent
            markOutlinePaint.strokeWidth = dp(2f)
            previewRect.set(rect)
            previewRect.inset(dp(1f), dp(1f))
            canvas.drawRoundRect(previewRect, corner, corner, markOutlinePaint)
        }
        val targets = stroke.targets()
        for (i in targets) {
            val rect = arteKeys.getOrNull(i)?.rect ?: continue
            val kana = ArteKana.preview(stroke.romajiAt(i))
            if (i == stroke.target) drawTurnBubble(canvas, rect, kana, true, keyHeight)
            else drawCenterMark(canvas, rect, kana, keyHeight)
        }
        if (stroke.target >= 0 && stroke.target !in targets) {
            arteKeys.getOrNull(stroke.target)?.rect?.let { drawTurnBubble(canvas, it, result, true, keyHeight) }
        }
        // Result bubble: at least key-sized (wider for several kana), its center one key
        // height above the finger, kept inside the keyboard sideways and below the top
        // of the candidate bar.
        labelPaint.textSize = keyHeight * 0.42f
        val w = maxOf(keyRect.width(), labelPaint.measureText(result) + dp(12f)).coerceAtMost(width.toFloat())
        val left = (stroke.x - w / 2f).coerceIn(0f, (width - w).coerceAtLeast(0f))
        val top = (stroke.y - keyHeight * 1.5f).coerceAtLeast(-overflowTop)
        guideCell.set(left, top, left + w, top + keyHeight)
        drawTurnBubble(canvas, guideCell, result, true, keyHeight)
    }

    /**
     * アルテ word stroke guide (design arte-romaji §17.5). While the finger is on its key
     * (and for a vowel key's plain flick, or S → K), the plain flick bubbles. Once it
     * has left the key:
     *  1. the trail: a line through the cells registered so far (in order) to the
     *     finger, a dot on each, "×2" … where a cell counts more than once; cells
     *     crossed in a straight line are not on it;
     *  2. the syllable being made: while the letters end in consonants, each vowel
     *     cell shows what the syllable becomes there (T: た ち つ て と; the first
     *     consonant also Y = ky), the cell under the finger is highlighted;
     *  3. the word so far in a band over the candidate bar (the fixed part in the text
     *     color, what the cell under the finger adds in the accent color), or
     *     "× 取り消し" while a release would cancel the stroke;
     *  4. a ring around the finger filling up while it rests (one more of the letter
     *     when it closes);
     *  5. the result bubble above the finger only for short results (up to 2 kana);
     *  6. spilling out of the 12 keys (W2): a bubble beside the cell the finger left
     *     them from, on that side, with the flick letter coming back would put in ("B"),
     *     filled once the finger is far enough out; on the trail a spilled letter is a
     *     point on the cell's edge with its label. Resting out there counts the letter
     *     (§19.7): the ring of 4. runs there, the bubble shows "P×2", the band "らPP".
     *  7. a loop in a cell (W3, design §20): while it turns, an arc around the cell
     *     filling up with the turn (closed = the letter), the letter on the cell's corner
     *     and above the finger, the band "あG"; on the trail a looped letter is a ringed
     *     dot with its label.
     */
    private fun drawWordGuide(canvas: Canvas, touch: ActiveTouch, word: WordStrokeEngine) {
        if (!word.leftOrigin || word.switchPending || word.plainDirection >= 0) {
            if (touch.placed.key.hasFlicks) drawFlickPreview(canvas, touch)
            // A loop on the first key (K, loop = G) shows before the finger leaves it.
            if (!word.leftOrigin) drawLoopGuide(canvas, word, touch.placed.rect.height())
            return
        }
        val keyHeight = touch.placed.rect.height()
        val accent = theme.accent

        // 1. The trail.
        val items = word.items
        trailPath.reset()
        items.forEachIndexed { i, e ->
            val r = arteKeys.getOrNull(e.cell)?.rect ?: return@forEachIndexed
            val px = trailX(r, e)
            val py = trailY(r, e)
            if (i == 0) trailPath.moveTo(px, py) else trailPath.lineTo(px, py)
        }
        trailPath.lineTo(word.x, word.y)
        trailPaint.color = (accent and 0x00FFFFFF) or 0x99000000.toInt()
        trailPaint.strokeWidth = dp(4f)
        canvas.drawPath(trailPath, trailPaint)
        for (e in items) {
            val placed = arteKeys.getOrNull(e.cell) ?: continue
            val r = placed.rect
            keyPaint.color = accent
            canvas.drawCircle(trailX(r, e), trailY(r, e), dp(4.5f), keyPaint)
            if (e.spill >= 0) {
                placed.key.flicks.getOrNull(e.spill)?.let { drawCornerMark(canvas, r, Dir8.ofFlick(e.spill), flickLabel(it), true, keyHeight) }
            }
            if (e.loop >= 0) {
                // W3: a ring around the dot and the letter on the cell's corner.
                trailPaint.color = accent
                trailPaint.strokeWidth = dp(2f)
                canvas.drawCircle(r.centerX(), r.centerY(), dp(9f), trailPaint)
                placed.key.flicks.getOrNull(e.loop)?.let { drawCornerMark(canvas, r, Dir8.NW, flickLabel(it), true, keyHeight) }
            }
            if (e.count > 1) drawCornerMark(canvas, r, Dir8.NE, "×${e.count}", true, keyHeight)
        }

        // 6. Spilled out of the 12 keys: the flick letter coming back would put in.
        val spillCell = word.spillCell
        if (spillCell >= 0) {
            val placed = arteKeys.getOrNull(spillCell)
            val flick = placed?.key?.flicks?.getOrNull(word.spillDirection)
            if (placed != null && flick != null) {
                val r = placed.rect
                when (word.spillDirection) {
                    Key.LEFT -> previewRect.set(r.left - gap - r.width(), r.top, r.left - gap, r.bottom)
                    Key.RIGHT -> previewRect.set(r.right + gap, r.top, r.right + gap + r.width(), r.bottom)
                    else -> {
                        val bubble = r.height().coerceAtMost(r.top - gap + overflowTop).coerceAtLeast(r.height() * 0.45f)
                        previewRect.set(r.left, r.top - gap - bubble, r.right, r.top - gap)
                    }
                }
                // Rested out there (§19.7): how many of it so far ("P×2").
                val count = word.spillCount
                drawTurnBubble(canvas, previewRect, flickLabel(flick) + if (count > 1) "×$count" else "", word.spillReady, keyHeight)
            }
        }

        // 2. The syllable being made, and the cell under the finger.
        val map = word.syllableMap()
        for ((i, mark) in map) {
            val rect = arteKeys.getOrNull(i)?.rect ?: continue
            if (i == word.current) drawTurnBubble(canvas, rect, mark, true, keyHeight)
            else drawCenterMark(canvas, rect, mark, keyHeight)
        }
        if (word.current >= 0 && map.none { it.first == word.current } && !word.cancelPending) {
            arteKeys.getOrNull(word.current)?.rect?.let { rect ->
                markOutlinePaint.color = accent
                markOutlinePaint.strokeWidth = dp(2.5f)
                previewRect.set(rect)
                previewRect.inset(dp(1f), dp(1f))
                canvas.drawRoundRect(previewRect, corner, corner, markOutlinePaint)
            }
        }

        // 3. The word so far, over the candidate bar.
        val result = RomajiComposer.compose(word.romaji())
        drawWordBand(canvas, word, result, keyHeight)

        // 4. The rest ring.
        val progress = word.restProgress(SystemClock.uptimeMillis())
        if (progress >= 0f) {
            if (progress > REST_RING_DELAY) {
                val radius = keyHeight * 0.42f
                ringRect.set(word.x - radius, word.y - radius, word.x + radius, word.y + radius)
                trailPaint.color = accent
                trailPaint.strokeWidth = dp(3f)
                canvas.drawArc(ringRect, -90f, 360f * progress, false, trailPaint)
            }
            // Keep the ring moving while the finger rests.
            postInvalidateOnAnimation()
        }

        // 7. A loop under way.
        drawLoopGuide(canvas, word, keyHeight)

        // 5. Short results also above the finger (not while spilled out: the bubble of 6.
        // is the result there; nor while a loop turns: 7. shows its letter there).
        if (!word.cancelPending && spillCell < 0 && word.loopCell < 0 && result.length <= 2) {
            labelPaint.textSize = keyHeight * 0.42f
            val w = maxOf(touch.placed.rect.width(), labelPaint.measureText(result) + dp(12f)).coerceAtMost(width.toFloat())
            val left = (word.x - w / 2f).coerceIn(0f, (width - w).coerceAtLeast(0f))
            val top = (word.y - keyHeight * 1.5f).coerceAtLeast(-overflowTop)
            guideCell.set(left, top, left + w, top + keyHeight)
            drawTurnBubble(canvas, guideCell, result, true, keyHeight)
        }
    }

    /**
     * The word band (design §17.5-2, decision 11): over the candidate bar (inside the
     * top of the keyboard when there is no room above), the whole width, the fixed part
     * in the text color and the part the cell under the finger adds in the accent color.
     */
    private fun drawWordBand(canvas: Canvas, word: WordStrokeEngine, result: String, keyHeight: Float) {
        val bandHeight = minOf(keyHeight * 0.8f, maxOf(overflowTop - dp(4f), keyHeight * 0.6f))
        val top = if (overflowTop >= bandHeight + dp(2f)) -overflowTop + (overflowTop - bandHeight) / 2f else dp(2f)
        guideCell.set(padding, top, width - padding, top + bandHeight)
        keyPaint.color = theme.key
        canvas.drawRoundRect(guideCell, corner, corner, keyPaint)
        markOutlinePaint.color = theme.accent
        markOutlinePaint.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(guideCell, corner, corner, markOutlinePaint)
        val cancel = word.cancelPending
        val spill = if (word.spillReady) spillLetters(word) else ""
        // A loop under way (W3): the letter closing it puts in ("あG").
        val loop = if (spill.isEmpty() && word.loopCell >= 0) loopLetters(word) else ""
        val fixed = when {
            cancel -> ""
            spill.isNotEmpty() -> RomajiComposer.compose(word.registeredRomajiBeforeSpill())
            loop.isNotEmpty() -> RomajiComposer.compose(word.registeredRomajiBeforeLoop())
            else -> RomajiComposer.compose(word.registeredRomaji())
        }
        // Spilled far enough out (W2): the flick letter is what coming back adds.
        val text = when {
            cancel && spill.isNotEmpty() -> "$CANCEL_LABEL $SPILL_BACK_LABEL$spill"
            cancel -> CANCEL_LABEL
            spill.isNotEmpty() -> fixed + spill
            loop.isNotEmpty() -> fixed + loop
            else -> result
        }
        val head = if (!cancel && text.startsWith(fixed)) fixed else ""
        val tail = text.substring(head.length)
        labelPaint.textSize = bandHeight * 0.6f
        val maxWidth = guideCell.width() - dp(16f)
        val measured = labelPaint.measureText(text)
        if (measured > maxWidth) labelPaint.textSize *= maxWidth / measured
        val baseline = guideCell.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        val headWidth = labelPaint.measureText(head)
        val start = guideCell.centerX() - labelPaint.measureText(text) / 2f
        labelPaint.textAlign = Paint.Align.LEFT
        labelPaint.color = theme.text
        canvas.drawText(head, start, baseline, labelPaint)
        labelPaint.color = theme.accent
        canvas.drawText(tail, start + headWidth, baseline, labelPaint)
        labelPaint.textAlign = Paint.Align.CENTER
    }

    /** The trail point of [e] in [r]: the middle of the cell, a spilled flick letter on the cell's edge on its side. */
    private fun trailX(r: RectF, e: WordStrokeEngine.Element): Float = when (e.spill) {
        Key.LEFT -> r.left
        Key.RIGHT -> r.right
        else -> r.centerX()
    }

    private fun trailY(r: RectF, e: WordStrokeEngine.Element): Float = if (e.spill == Key.UP) r.top else r.centerY()

    /** The label of the flick letter a word stroke spilled out of the 12 keys would put in ("B", "ー"), or "". */
    private fun spillLabel(word: WordStrokeEngine): String =
        arteKeys.getOrNull(word.spillCell)?.key?.flicks?.getOrNull(word.spillDirection)?.let(::flickLabel) ?: ""

    /** [spillLabel] as many times as the word has it out there (rested there, §19.7: "PP", "ーー"), at least once. */
    private fun spillLetters(word: WordStrokeEngine): String = spillLabel(word).repeat(word.spillCount.coerceAtLeast(1))

    /** The label of the inward flick letter the loop under way puts in ("G", "z", "M", "J"), or "" (W3). */
    private fun loopLabel(word: WordStrokeEngine): String =
        arteKeys.getOrNull(word.loopCell)?.key?.flicks?.getOrNull(word.loopSide)?.let(::flickLabel) ?: ""

    /** [loopLabel] as many times as closing the loop makes it (a second loop, a rested kk: "GG"). */
    private fun loopLetters(word: WordStrokeEngine): String = loopLabel(word).repeat(word.loopCount.coerceAtLeast(1))

    /**
     * 7. of [drawWordGuide] (W3, design §20): while the finger turns in a cell with an
     * inward flick letter, an arc around the cell filling up with the turn (in the
     * direction it turns; the loop closes when it is full), the letter on the cell's
     * corner and in a bubble above the finger ("G", "G×2" for a second loop).
     */
    private fun drawLoopGuide(canvas: Canvas, word: WordStrokeEngine, keyHeight: Float) {
        val cell = word.loopCell
        val placed = arteKeys.getOrNull(cell) ?: return
        val label = loopLabel(word)
        if (label.isEmpty()) return
        val r = placed.rect
        val progress = word.loopProgress.coerceIn(0f, 1f)
        val radius = minOf(r.width(), r.height()) * 0.42f
        ringRect.set(r.centerX() - radius, r.centerY() - radius, r.centerX() + radius, r.centerY() + radius)
        trailPaint.color = (theme.accent and 0x00FFFFFF) or 0x55000000
        trailPaint.strokeWidth = dp(3f)
        canvas.drawCircle(r.centerX(), r.centerY(), radius, trailPaint)
        trailPaint.color = theme.accent
        trailPaint.strokeWidth = dp(4f)
        canvas.drawArc(ringRect, -90f, (if (word.loopClockwise) 360f else -360f) * progress, false, trailPaint)
        drawCornerMark(canvas, r, Dir8.NW, label, false, keyHeight)
        val count = word.loopCount
        val text = label + if (count > 1) "×$count" else ""
        labelPaint.textSize = keyHeight * 0.42f
        val w = maxOf(r.width(), labelPaint.measureText(text) + dp(12f)).coerceAtMost(width.toFloat())
        val left = (word.x - w / 2f).coerceIn(0f, (width - w).coerceAtLeast(0f))
        val top = (word.y - keyHeight * 1.5f).coerceAtLeast(-overflowTop)
        guideCell.set(left, top, left + w, top + keyHeight)
        drawTurnBubble(canvas, guideCell, text, false, keyHeight)
    }

    /** A small round mark with [mark] in the middle of [r] (the アルテ target map). */
    private fun drawCenterMark(canvas: Canvas, r: RectF, mark: String, keyHeight: Float) {
        val radius = minOf(keyHeight * 0.26f, r.width() * 0.4f)
        keyPaint.color = theme.key
        canvas.drawCircle(r.centerX(), r.centerY(), radius, keyPaint)
        markOutlinePaint.color = theme.hintText
        markOutlinePaint.strokeWidth = dp(1f)
        canvas.drawCircle(r.centerX(), r.centerY(), radius, markOutlinePaint)
        labelPaint.color = theme.text
        labelPaint.textSize = radius * 1.1f
        val maxWidth = radius * 1.7f
        val measured = labelPaint.measureText(mark)
        if (measured > maxWidth) labelPaint.textSize *= maxWidth / measured
        val baseline = r.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(mark, r.centerX(), baseline, labelPaint)
    }

    /**
     * Turn guide (design notes §5), drawn instead of [drawFlickPreview] in the turn
     * flick style so the plain guide stays exactly as it is.
     *
     * The plain flick bubbles are shown as usual. The turn targets of the selected
     * bubble (or of the key itself while nothing is selected) appear as small marks
     * on its corners ("゛" "゜" "小"); the selected bubble and mark are highlighted and
     * the bubble shows what a release would enter ("ぎ"). Everything is read from the
     * key's [TurnNode] tree, so deeper levels only need more data.
     */
    private fun drawTurnGuide(canvas: Canvas, touch: ActiveTouch, turn: TurnEngine) {
        val rect = touch.placed.rect
        val path = turn.path()
        val root = path[0]
        val first = path.getOrNull(1)
        val current = turn.node
        // The node whose corner targets are shown, and the rectangle it is drawn in.
        var anchorNode = root
        turnAnchorRect.set(rect)

        for ((dir, child) in root.children) {
            if (child.style != GuideStyle.BUBBLE) continue
            turnBubbleRect(rect, dir, turnBubble)
            val onPath = child === first
            if (onPath) {
                anchorNode = child
                turnAnchorRect.set(turnBubble)
            }
            drawTurnBubble(canvas, turnBubble, if (onPath) current.label else child.label, onPath, rect.height())
        }
        if (anchorNode === root && first != null) {
            // A diagonal target straight from the center (が): the key itself shows it.
            drawTurnBubble(canvas, rect, current.label, true, rect.height())
        }

        val anchorIndex = path.indexOf(anchorNode)
        if (anchorNode.cellMode) {
            drawCellGuide(canvas, path, anchorIndex, rect)
            return
        }
        val next = path.getOrNull(anchorIndex + 1)
        for (child in anchorNode.children.values) {
            if (child.style != GuideStyle.CORNER_MARK) continue
            val corner = child.guideAt ?: continue
            drawCornerMark(canvas, turnAnchorRect, corner, child.mark, child === next, turnAnchorRect.height())
        }
    }

    /**
     * The part of the turn guide below a cell-mode first direction (the い段, design
     * notes §13.6): the nodes on the path after the frame ([turnAnchorRect]) are
     * highlighted, and only the children of the current node are offered. Cells
     * (ゃ ゅ ょ) sit on the sides of the frame; corner marks (゛ ゜ 小, "う") on the
     * corners of the bubble or cell their parent is drawn as. Cells are drawn first
     * so that marks stay on top. Siblings and the children of ancestors are not
     * shown, so "う" after ょ and the ゛ of き are never on screen together.
     * Place marks (the 連母音 "う", design notes §14.10) are drawn where they are chosen:
     * on the outer side of the plain flick bubble of their side, in the row of the
     * pressed key [keyRect] (the middle of the guide's right side, where け is).
     */
    private fun drawCellGuide(canvas: Canvas, path: List<TurnNode>, anchorIndex: Int, keyRect: RectF) {
        val keyHeight = keyRect.height()
        val current = path.last()
        // Pass 1: cells.
        for (i in anchorIndex + 1 until path.size) {
            val node = path[i]
            if (node.style != GuideStyle.CELL) continue
            val side = node.guideAt ?: continue
            turnCellRect(turnAnchorRect, side, keyHeight, guideCell)
            drawTurnBubble(canvas, guideCell, node.mark, true, keyHeight)
        }
        for (child in current.children.values) {
            if (child.style != GuideStyle.CELL) continue
            val side = child.guideAt ?: continue
            turnCellRect(turnAnchorRect, side, keyHeight, guideCell)
            drawTurnBubble(canvas, guideCell, child.mark, false, keyHeight)
        }
        // Pass 2: corner marks, on the rectangle of their parent.
        guideParent.set(turnAnchorRect)
        for (i in anchorIndex + 1 until path.size) {
            val node = path[i]
            when (node.style) {
                GuideStyle.CELL -> turnCellRect(turnAnchorRect, node.guideAt ?: continue, keyHeight, guideParent)
                GuideStyle.CORNER_MARK -> {
                    val corner = node.guideAt ?: continue
                    drawCornerMark(canvas, guideParent, corner, node.mark, true, keyHeight)
                }
                GuideStyle.PLACE_MARK -> drawPlaceMark(canvas, keyRect, node, true)
                GuideStyle.BUBBLE -> Unit
            }
        }
        for (child in current.children.values) {
            when (child.style) {
                GuideStyle.CORNER_MARK -> {
                    val corner = child.guideAt ?: continue
                    drawCornerMark(canvas, guideParent, corner, child.mark, false, keyHeight)
                }
                GuideStyle.PLACE_MARK -> drawPlaceMark(canvas, keyRect, child, false)
                else -> Unit
            }
        }
    }

    /** A [GuideStyle.PLACE_MARK] on the outer side of the flick bubble beside [keyRect] on its side. */
    private fun drawPlaceMark(canvas: Canvas, keyRect: RectF, node: TurnNode, selected: Boolean) {
        val side = node.guideAt ?: return
        turnBubbleRect(keyRect, side, guidePlace)
        drawCornerMark(canvas, guidePlace, side, node.mark, selected, keyRect.height())
    }

    /**
     * A cell (ゃ ゅ ょ) just outside the [side] of the [frame]: 0.6 × the key height,
     * centered on that side. Like the bubbles it shrinks (down to 0.45 ×) where there
     * is not enough room above or below, then overlaps the frame; it never leaves
     * the keyboard sideways.
     */
    private fun turnCellRect(frame: RectF, side: Dir8, keyHeight: Float, out: RectF) {
        val size = keyHeight * 0.6f
        val minimum = keyHeight * 0.45f
        val cx = frame.centerX()
        val cy = frame.centerY()
        when (side) {
            Dir8.E -> out.set(frame.right + gap, cy - size / 2f, frame.right + gap + size, cy + size / 2f)
            Dir8.W -> out.set(frame.left - gap - size, cy - size / 2f, frame.left - gap, cy + size / 2f)
            Dir8.N -> {
                val room = frame.top - gap + overflowTop
                val cell = size.coerceAtMost(room).coerceAtLeast(minimum)
                val top = (frame.top - gap - cell).coerceAtLeast(-overflowTop)
                out.set(cx - cell / 2f, top, cx + cell / 2f, top + cell)
            }
            else -> {
                val room = height - frame.bottom - gap + overflowBottom
                val cell = size.coerceAtMost(room).coerceAtLeast(minimum)
                val top = (frame.bottom + gap).coerceAtMost(height + overflowBottom - cell)
                out.set(cx - cell / 2f, top, cx + cell / 2f, top + cell)
            }
        }
        if (out.left < 0f) out.offset(-out.left, 0f)
        if (out.right > width) out.offset(width - out.right, 0f)
    }

    /** Where the turn guide puts the bubble of a first direction (same places as the flick guide). */
    private fun turnBubbleRect(rect: RectF, dir: Dir8, out: RectF) {
        val minimum = rect.height() * 0.45f
        when (dir) {
            Dir8.W -> out.set(rect.left - gap - rect.width(), rect.top, rect.left - gap, rect.bottom)
            Dir8.E -> out.set(rect.right + gap, rect.top, rect.right + gap + rect.width(), rect.bottom)
            Dir8.N -> {
                val room = rect.top - gap + overflowTop
                val bubble = rect.height().coerceAtMost(room).coerceAtLeast(minimum)
                val bottom = rect.top - gap
                out.set(rect.left, bottom - bubble, rect.right, bottom)
            }
            else -> {
                val room = height - rect.bottom - gap + overflowBottom
                val bubble = rect.height().coerceAtMost(room).coerceAtLeast(minimum)
                val top = (rect.bottom + gap).coerceAtMost(height + overflowBottom - bubble)
                out.set(rect.left, top, rect.right, top + bubble)
            }
        }
        if (out.left < 0f) out.offset(-out.left, 0f)
        if (out.right > width) out.offset(width - out.right, 0f)
    }

    private fun drawTurnBubble(canvas: Canvas, r: RectF, label: String, selected: Boolean, keyHeight: Float) {
        keyPaint.color = if (selected) theme.accent else theme.key
        canvas.drawRoundRect(r, corner, corner, keyPaint)
        if (!selected) canvas.drawRoundRect(r, corner, corner, outlinePaint)
        labelPaint.color = if (selected) theme.onAccent else theme.text
        val base = minOf(keyHeight * 0.42f, r.height() * 0.62f)
        labelPaint.textSize = base
        val maxWidth = r.width() - dp(6f)
        val measured = labelPaint.measureText(label)
        if (measured > maxWidth) labelPaint.textSize = base * maxWidth / measured
        val baseline = r.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, r.centerX(), baseline, labelPaint)
    }

    /**
     * A turn target mark biting into the [corner] of [r]. Where it would leave the
     * drawable area, or reach over the candidate bar from a key inside the keyboard
     * (top row), it is tucked inside the corner instead. Only the drawing moves;
     * the gesture that reaches the target stays the same. The size follows
     * [keyHeight], so marks on small cells are as large as on bubbles.
     */
    private fun drawCornerMark(canvas: Canvas, r: RectF, corner: Dir8, mark: String, selected: Boolean, keyHeight: Float) {
        val radius = keyHeight * 0.35f / 2f
        val sx = sign(corner.dx)
        val sy = sign(corner.dy)
        val x0 = if (sx < 0) r.left else if (sx > 0) r.right else r.centerX()
        val y0 = if (sy < 0) r.top else if (sy > 0) r.bottom else r.centerY()
        val topLimit = if (r.top >= 0f) 0f else -overflowTop
        val bottomLimit = height + overflowBottom
        var cx = x0 - sx * radius * 0.35f
        var cy = y0 - sy * radius * 0.35f
        if (cx - radius < 0f || cx + radius > width || cy - radius < topLimit || cy + radius > bottomLimit) {
            cx = x0 - sx * (radius + dp(2f))
            cy = y0 - sy * (radius + dp(2f))
        }
        cx = cx.coerceIn(radius, (width - radius).coerceAtLeast(radius))
        cy = cy.coerceIn(topLimit + radius, (bottomLimit - radius).coerceAtLeast(topLimit + radius))

        keyPaint.color = if (selected) theme.accent else theme.key
        canvas.drawCircle(cx, cy, radius, keyPaint)
        markOutlinePaint.color = if (selected) theme.onAccent else theme.hintText
        markOutlinePaint.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, radius, markOutlinePaint)
        labelPaint.color = if (selected) theme.onAccent else theme.text
        labelPaint.textSize = radius * 1.25f
        val baseline = cy - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(mark, cx, baseline, labelPaint)
    }

    private fun drawFlickHints(canvas: Canvas, key: Key, rect: RectF) {
        hintPaint.color = theme.hintText
        hintPaint.textSize = rect.height() * 0.17f
        val inset = hintPaint.textSize * 0.75f
        val middle = rect.centerY() - (hintPaint.descent() + hintPaint.ascent()) / 2f
        fun hint(direction: Int): Flick? = key.flicks.getOrNull(direction)?.takeIf { it.hint }
        hint(Key.LEFT)?.let { canvas.drawText(flickLabel(it), rect.left + inset, middle, hintPaint) }
        hint(Key.RIGHT)?.let { canvas.drawText(flickLabel(it), rect.right - inset, middle, hintPaint) }
        hint(Key.UP)?.let {
            canvas.drawText(flickLabel(it), rect.centerX(), rect.top + inset - hintPaint.ascent() * 0.35f, hintPaint)
        }
        hint(Key.DOWN)?.let {
            canvas.drawText(flickLabel(it), rect.centerX(), rect.bottom - inset * 0.45f, hintPaint)
        }
    }

    private fun findKey(x: Float, y: Float): PlacedKey? {
        var best: PlacedKey? = null
        var bestDistance = Float.MAX_VALUE
        for (item in placed) {
            val r = item.rect
            // Distance to the key rectangle; touches in the gaps go to the nearest key.
            val dx = if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f
            val dy = if (y < r.top) r.top - y else if (y > r.bottom) y - r.bottom else 0f
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = item
            }
        }
        return best
    }

    /** Nearest character (non-function) key, like [findKey]. */
    private fun findCharKey(x: Float, y: Float): PlacedKey? {
        var best: PlacedKey? = null
        var bestDistance = Float.MAX_VALUE
        for (item in placed) {
            if (item.key.functional) continue
            val r = item.rect
            val dx = if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f
            val dy = if (y < r.top) r.top - y else if (y > r.bottom) y - r.bottom else 0f
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = item
            }
        }
        return best
    }

    // ---------------------------------------------------------------- trim flick

    /**
     * Trim flicks are recognized (design notes §12.2.1): on the 12-key kana flick
     * keyboard with the turn flick style, and on アルテ whatever the turn flick setting
     * (アルテ design §6.4, decision 8). See [KeyboardLayout.trimActive].
     */
    override val trimAvailable: Boolean
        get() = trimFlickEnabled && keyboardLayout.trimActive(turnFlickEnabled) && !charArea.isEmpty

    /** What an armed trim flick sends: "っ" in the encoding of the current layout's table. */
    private val trimAction: KeyAction
        get() = keyboardLayout.trim?.action ?: TurnTables.TRIM_ACTION

    private fun newTrimTracker(downX: Float, downY: Float) = TrimTracker(
        charArea,
        TrimTracker.Thresholds(flick = flickThreshold, depth = dp(TrimTracker.depthDp(flickThresholdDp))),
        downX, downY,
    )

    /**
     * Feeds the batched (historical) points first. [offsetX] / [offsetY] translate the
     * event's coordinates into this view's. Returns true when the armed state changed.
     */
    private fun feedTrim(
        tracker: TrimTracker, event: MotionEvent, index: Int, offsetX: Float = 0f, offsetY: Float = 0f,
    ): Boolean {
        val before = tracker.armed
        for (h in 0 until event.historySize) {
            tracker.move(event.getHistoricalX(index, h) + offsetX, event.getHistoricalY(index, h) + offsetY)
        }
        tracker.move(event.getX(index) + offsetX, event.getY(index) + offsetY)
        // One tap of feedback when the trim becomes armed; none when it is released.
        if (!before && tracker.armed && hapticEnabled) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        return before != tracker.armed
    }

    override fun startExternalTrim(source: View, pointerId: Int, x: Float, y: Float): Boolean {
        if (!trimAvailable) return false
        // A new finger commits whatever the previous finger was holding.
        finishExternalTrim(fire = true)
        releaseActive(fire = true)
        source.getLocationInWindow(sourceLocation)
        getLocationInWindow(ownLocation)
        val offsetX = (sourceLocation[0] - ownLocation[0]).toFloat()
        val offsetY = (sourceLocation[1] - ownLocation[1]).toFloat()
        externalTrim = ExternalTrim(pointerId, offsetX, offsetY, newTrimTracker(x + offsetX, y + offsetY))
        return true
    }

    override fun onExternalTrimEvent(event: MotionEvent) {
        val trim = externalTrim ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(trim.pointerId)
                if (index < 0) return
                if (feedTrim(trim.tracker, event, index, trim.offsetX, trim.offsetY)) invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == trim.pointerId) finishExternalTrim(fire = true)
            }
            MotionEvent.ACTION_CANCEL -> finishExternalTrim(fire = false)
        }
    }

    /** Ends the candidate bar trim: an armed one types "っ", otherwise nothing happens. */
    private fun finishExternalTrim(fire: Boolean) {
        val trim = externalTrim ?: return
        externalTrim = null
        if (fire && trim.tracker.armed) fire(trimAction)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // A finger on the keyboard ends a trim flick coming from the candidate bar.
                finishExternalTrim(fire = true)
                // A new finger commits whatever the previous finger was holding.
                releaseActive(fire = true)
                val index = event.actionIndex
                val item = findKey(event.getX(index), event.getY(index)) ?: return true
                val touch = ActiveTouch(event.getPointerId(index), item, event.getX(index), event.getY(index))
                val turnRoot = if (turnNumbersEnabled) item.key.turnRoot else item.key.turnRootWithoutNumbers
                if (turnFlickEnabled && turnRoot != null) {
                    touch.turn = TurnEngine(turnRoot, turnThresholds(item.rect.height())).also {
                        it.down(touch.downX, touch.downY, event.eventTime)
                    }
                }
                // Word strokes (design §17): every アルテ key, the vowel keys E and O included.
                val arteCell = arteKeys.indexOf(item)
                if (arteWordStroke && arteCell >= 0) {
                    val thresholds = StrokeEngine.Thresholds(flickThreshold, dp(1f))
                    touch.word = WordStrokeEngine(
                        arteCells, arteCell, thresholds, wordDwellTiming, wordSpillDepth, wordDwellRepeat,
                    ).also {
                        it.down(touch.downX, touch.downY, event.eventTime)
                        it.observer = newRecorder(touch, StrokeMode.WORD, arteCell, event.eventTime)
                    }
                }
                // Consonant keys, Y, and the vowel keys with a flick consonant (A I U, design §16).
                val arteIndex = arteCell.takeIf { !arteWordStroke && it >= 0 && ArteLayout.strokes(arteCells[it]) } ?: -1
                if (arteIndex >= 0) {
                    val thresholds = StrokeEngine.Thresholds(flickThreshold, dp(1f), strokeDwellRegister)
                    touch.stroke = StrokeEngine(arteCells, arteIndex, thresholds).also {
                        it.down(touch.downX, touch.downY, event.eventTime)
                        it.observer = newRecorder(touch, StrokeMode.SYLLABLE, arteIndex, event.eventTime)
                    }
                }
                // Release-fired function keys can begin a trim flick; the repeat keys
                // (⌫ ← →) fire on touch-down and are left exactly as they are.
                if (trimAvailable && item.key.functional && !item.key.repeatable) {
                    touch.trim = newTrimTracker(touch.downX, touch.downY)
                }
                // ⌫ with a stroke to erase (design §22): it still fires on touch-down as
                // always; a flick to the left before the repeat starts erases the rest.
                if ((item.key.action as? KeyAction.Function)?.key == FunctionKey.BACKSPACE) {
                    touch.eraseText = strokeEraseText
                }
                active = touch
                if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (item.key.repeatable) {
                    fire(item.key.action)
                    touch.consumed = true
                    timer.postDelayed(repeatRunnable, REPEAT_START_MS)
                } else {
                    timer.postDelayed(longPressRunnable, LONG_PRESS_MS)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val touch = active ?: return true
                val index = event.findPointerIndex(touch.pointerId)
                if (index < 0) return true
                val trim = touch.trim
                if (trim != null) {
                    // After a long press (the IME picker) the key is done; nothing to track.
                    if (!touch.consumed && feedTrim(trim, event, index)) {
                        if (trim.armed) timer.removeCallbacks(longPressRunnable)
                        invalidate()
                    }
                    return true
                }
                // Before the flick check: strokes are tracked across the keys.
                val word = touch.word
                if (word != null) {
                    moveWord(event, index, touch, word)
                    return true
                }
                val stroke = touch.stroke
                if (stroke != null) {
                    moveStroke(event, index, touch, stroke)
                    return true
                }
                if (touch.eraseText != null) {
                    moveErase(event, index, touch)
                    return true
                }
                if (!touch.placed.key.hasFlicks) return true
                val turn = touch.turn
                if (turn != null) {
                    moveTurn(event, index, touch, turn)
                    return true
                }
                val dx = event.getX(index) - touch.downX
                val dy = event.getY(index) - touch.downY
                val direction = when {
                    abs(dx) < flickThreshold && abs(dy) < flickThreshold -> -1
                    abs(dx) >= abs(dy) -> if (dx < 0) Key.LEFT else Key.RIGHT
                    else -> if (dy < 0) Key.UP else Key.DOWN
                }
                if (direction != touch.direction) {
                    touch.direction = direction
                    if (direction != -1) timer.removeCallbacks(longPressRunnable)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val touch = active ?: return true
                if (event.getPointerId(event.actionIndex) == touch.pointerId) {
                    releaseActive(fire = true, releaseTime = event.eventTime)
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelTouch()
        }
        return true
    }

    /**
     * ⌫ held with a stroke to erase (design §22). A flick to the left (the plain flick
     * distance, more sideways than up or down) before the repeat starts arms the erase
     * and stops the repeat for this touch; coming back disarms it (the ⌫ of the
     * touch-down stays, as a tap). Once the repeat runs, movements are ignored.
     */
    private fun moveErase(event: MotionEvent, index: Int, touch: ActiveTouch) {
        if (touch.repeating && !touch.eraseArmed) return
        val dx = event.getX(index) - touch.downX
        val dy = event.getY(index) - touch.downY
        val armed = StrokeEraseState.isEraseFlick(dx, dy, flickThreshold)
        val hint = armed || StrokeEraseState.isEraseFlick(dx, dy, flickThreshold * StrokeEraseState.HINT_FRACTION)
        if (armed == touch.eraseArmed && hint == touch.eraseHint) return
        val newlyArmed = armed && !touch.eraseArmed
        touch.eraseArmed = armed
        touch.eraseHint = hint
        if (newlyArmed) {
            timer.removeCallbacks(repeatRunnable)
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        invalidate()
    }

    private fun turnThresholds(keyHeight: Float) = TurnEngine.Thresholds(
        flick = flickThreshold,
        turn = dp(TurnEngine.turnThresholdDp(flickThresholdDp)),
        noise = dp(TurnEngine.NOISE_DP),
        keyHeight = keyHeight,
    )

    /** Feeds the batched (historical) points first, so fast turns are not missed. */
    private fun moveTurn(event: MotionEvent, index: Int, touch: ActiveTouch, turn: TurnEngine) {
        var changed = false
        for (h in 0 until event.historySize) {
            changed = turn.move(
                event.getHistoricalX(index, h), event.getHistoricalY(index, h), event.getHistoricalEventTime(h),
            ) || changed
        }
        changed = turn.move(event.getX(index), event.getY(index), event.eventTime) || changed
        if (changed) {
            touch.direction = if (turn.atRoot) -1 else TURN_OFF_CENTER
            if (!turn.atRoot) timer.removeCallbacks(longPressRunnable)
            invalidate()
        }
    }

    /** Feeds the batched (historical) points first, like [moveTurn]. */
    private fun moveStroke(event: MotionEvent, index: Int, touch: ActiveTouch, stroke: StrokeEngine) {
        val previousTarget = stroke.target
        val previousRegistrations = stroke.registrations
        var changed = false
        val recorder = touch.recorder
        for (h in 0 until event.historySize) {
            recorder?.point(event.getHistoricalX(index, h), event.getHistoricalY(index, h), event.getHistoricalEventTime(h))
            changed = stroke.move(
                event.getHistoricalX(index, h), event.getHistoricalY(index, h), event.getHistoricalEventTime(h),
            ) || changed
        }
        recorder?.point(event.getX(index), event.getY(index), event.eventTime)
        changed = stroke.move(event.getX(index), event.getY(index), event.eventTime) || changed
        if (changed) {
            strokeChanged(touch, stroke, previousTarget, previousRegistrations)
        } else if (stroke.leftOrigin && flickPreviewEnabled) {
            // The result bubble follows the finger.
            invalidate()
        }
        scheduleStrokeTick(stroke)
    }

    private fun strokeChanged(touch: ActiveTouch, stroke: StrokeEngine, previousTarget: Int, previousRegistrations: Int) {
        val switchPending = stroke.switchPending
        touch.direction = when {
            switchPending -> Key.UP
            // A vowel key's plain flick (。〜 …): its bubble is selected, as before.
            stroke.plainDirection >= 0 -> stroke.plainDirection
            stroke.leftOrigin -> TURN_OFF_CENTER
            stroke.latchedFlick >= 0 -> stroke.latchedFlick
            stroke.inTapZone -> -1
            else -> TURN_OFF_CENTER
        }
        if (touch.direction != -1) timer.removeCallbacks(longPressRunnable)
        // One tap of feedback each time a target is selected or an element is registered
        // by a corner (design §1.4); the Y registered on entry comes with its target.
        // Likewise when a release would switch to the 10-key (S → K).
        val selected = stroke.target >= 0 && stroke.target != previousTarget ||
            switchPending && !touch.switchShown
        touch.switchShown = switchPending
        if ((selected || stroke.registrations != previousRegistrations) && hapticEnabled) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        invalidate()
    }

    /** Feeds the batched (historical) points first, like [moveStroke]. */
    private fun moveWord(event: MotionEvent, index: Int, touch: ActiveTouch, word: WordStrokeEngine) {
        val previousRegistrations = word.registrations
        var changed = false
        val recorder = touch.recorder
        for (h in 0 until event.historySize) {
            val time = event.getHistoricalEventTime(h)
            recorder?.point(event.getHistoricalX(index, h), event.getHistoricalY(index, h), time)
            changed = word.move(event.getHistoricalX(index, h), event.getHistoricalY(index, h), time) || changed
            recorder?.let { observeWord(it, word, time) }
        }
        recorder?.point(event.getX(index), event.getY(index), event.eventTime)
        changed = word.move(event.getX(index), event.getY(index), event.eventTime) || changed
        recorder?.let { observeWord(it, word, event.eventTime) }
        if (changed) {
            wordChanged(touch, word, previousRegistrations)
        } else if (word.leftOrigin && flickPreviewEnabled) {
            // The trail and the ring follow the finger.
            invalidate()
        }
        scheduleWordTick(word)
    }

    private fun wordChanged(touch: ActiveTouch, word: WordStrokeEngine, previousRegistrations: Int) {
        val switchPending = word.switchPending
        touch.direction = when {
            switchPending -> Key.UP
            word.plainDirection >= 0 -> word.plainDirection
            word.leftOrigin -> TURN_OFF_CENTER
            word.latchedFlick >= 0 -> word.latchedFlick
            word.inTapZone -> -1
            else -> TURN_OFF_CENTER
        }
        if (touch.direction != -1) timer.removeCallbacks(longPressRunnable)
        // One tap of feedback for each letter registered or counted once more by resting
        // (design §17.2.3), when a release would switch to the 10-key (S → K), and when
        // the finger is far enough out for a spilled flick letter (W2).
        val spillReady = word.spillReady
        val feedback = word.registrations != previousRegistrations ||
            switchPending && !touch.switchShown ||
            spillReady && !touch.spillShown
        touch.switchShown = switchPending
        touch.spillShown = spillReady
        if (feedback && hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidate()
    }

    /**
     * The debug recorder of a touch that starts on an アルテ key, or null while
     * [strokeRecordSink] is not set. Kept on [touch]; returned as the engine's observer.
     */
    private fun newRecorder(touch: ActiveTouch, mode: StrokeMode, origin: Int, downTime: Long): StrokeRecorder? {
        if (strokeRecordSink == null) return null
        return StrokeRecorder(
            mode, arteCells, origin, dp(1f), System.currentTimeMillis(), downTime, touch.downX, touch.downY, flickThreshold,
        ).also { touch.recorder = it }
    }

    /** What the word guide shows of loops and spills, for the recorder's near misses. */
    private fun observeWord(recorder: StrokeRecorder, word: WordStrokeEngine, time: Long) {
        recorder.loopState(time, word.loopCell, word.loopProgress)
        recorder.spillState(time, word.spillCell, word.spillReady)
    }

    /** Hands the finished record of [touch] to [strokeRecordSink] (taps are not recorded). */
    private fun record(touch: ActiveTouch, releaseTime: Long?, romaji: String, outcome: StrokeOutcome) {
        val recorder = touch.recorder ?: return
        touch.recorder = null
        val sink = strokeRecordSink ?: return
        recorder.finish(releaseTime, romaji, outcome)?.let(sink)
    }

    private fun scheduleWordTick(word: WordStrokeEngine) {
        timer.removeCallbacks(strokeTick)
        val deadline = word.nextDeadline() ?: return
        if (deadline > SystemClock.uptimeMillis()) timer.postAtTime(strokeTick, deadline + 1)
    }

    private fun scheduleStrokeTick(stroke: StrokeEngine) {
        timer.removeCallbacks(strokeTick)
        val deadline = stroke.nextDeadline() ?: return
        if (deadline > SystemClock.uptimeMillis()) timer.postAtTime(strokeTick, deadline + 1)
    }

    /**
     * [releaseTime] is the time the finger lifted; turns made just before it are
     * ignored (see [TurnEngine.release]). Null when another finger commits this touch.
     */
    private fun releaseActive(fire: Boolean, releaseTime: Long? = null) {
        val touch = active ?: return
        active = null
        timer.removeCallbacks(repeatRunnable)
        timer.removeCallbacks(longPressRunnable)
        timer.removeCallbacks(strokeTick)
        // ⌫ flicked to the left (design §22): the rest of the last stroke goes too.
        if (fire && touch.eraseArmed) fire(KeyAction.Function(FunctionKey.ERASE_STROKE))
        if (fire && !touch.consumed) {
            val turn = touch.turn
            val stroke = touch.stroke
            val word = touch.word
            if (touch.trim?.armed == true) {
                // Released in the character area: "っ" instead of the function key.
                fire(trimAction)
            } else if (word != null) {
                // Null = cancelled outside the 12 keys: nothing is sent (design §17.6).
                val result = word.release(releaseTime)
                result.action?.let { fireStroke(it, result.romaji, word.leftOrigin) }
                if (touch.recorder != null) {
                    val outcome = when {
                        result.action == null -> StrokeOutcome.CANCEL
                        releaseTime == null -> StrokeOutcome.INTERRUPTED
                        result.romaji.isEmpty() -> StrokeOutcome.SYMBOL
                        !word.leftOrigin -> StrokeOutcome.KEY
                        else -> StrokeOutcome.STROKE
                    }
                    record(touch, releaseTime, result.romaji, outcome)
                }
            } else if (stroke != null) {
                val result = stroke.release(releaseTime)
                fireStroke(result.action, result.romaji, stroke.leftOrigin)
                if (touch.recorder != null) {
                    val outcome = when {
                        releaseTime == null -> StrokeOutcome.INTERRUPTED
                        result.romaji.isEmpty() -> StrokeOutcome.SYMBOL
                        !stroke.leftOrigin -> StrokeOutcome.KEY
                        else -> StrokeOutcome.STROKE
                    }
                    record(touch, releaseTime, result.romaji, outcome)
                }
            } else if (turn != null) {
                fire(turn.release(releaseTime).action)
            } else {
                val key = touch.placed.key
                val flick = if (touch.direction >= 0) key.flicks.getOrNull(touch.direction) else null
                // A flick toward a direction without a target falls back to the center.
                fire(flick?.action ?: key.action)
            }
        }
        invalidate()
    }

    private fun cancelTouch() = releaseActive(fire = false)

    private fun fire(action: KeyAction) {
        listener?.onKey(action)
    }

    /**
     * The release of an アルテ stroke touch. Letters entered by a real stroke (the finger
     * left its key, or several letters such as a loop on the first key) go through
     * [Listener.onStroke], so a ⌫ flick can erase them whole (design §22); a tap, a
     * plain flick (symbols, a latched consonant alone) and the 10-key switch as before.
     */
    private fun fireStroke(action: KeyAction, romaji: String, leftOrigin: Boolean) {
        val letters = action is KeyAction.MozcChar || action is KeyAction.MozcSequence
        if (letters && (leftOrigin || romaji.length > 1)) listener?.onStroke(action) else fire(action)
    }

    override fun onDetachedFromWindow() {
        cancelTouch()
        finishExternalTrim(fire = false)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val REPEAT_START_MS = 400L
        private const val REPEAT_INTERVAL_MS = 55L
        private const val LONG_PRESS_MS = 500L
        const val DEFAULT_FLICK_THRESHOLD_DP = 18f

        /** [ActiveTouch.direction] of a turn flick or stroke touch that has left the center. */
        private const val TURN_OFF_CENTER = 4

        /** The word band while a release would cancel the stroke, and the key label without the guide. */
        private const val CANCEL_LABEL = "× 取り消し"
        private const val CANCEL_MARK = "×"

        /** The ⌫ flick guide (design §22): "← まるごと きょうと" while held, "きょうと をまるごと消す" once flicked. */
        private const val ERASE_HINT_PREFIX = "← まるごと "
        private const val ERASE_ARMED_SUFFIX = " をまるごと消す"

        /** After "× 取り消し" while a spilled flick letter is ready: coming back puts it in ("戻ると B"). */
        private const val SPILL_BACK_LABEL = "戻ると "

        /** The rest ring appears once this much of a count has passed (not while merely slowing down). */
        private const val REST_RING_DELAY = 0.2f
    }
}
