package org.mozkey.inputmethod

import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.LinearLayout
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Context as MozcContext
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent as MozcKeyEvent
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Output
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Preedit
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Result
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.SessionCommand
import org.mozc.android.inputmethod.japanese.protobuf.ProtoConfig.Config
import org.mozkey.inputmethod.engine.CandidateSource
import org.mozkey.inputmethod.engine.CommitUndoState
import org.mozkey.inputmethod.engine.Diagnostics
import org.mozkey.inputmethod.engine.EnterLongPress
import org.mozkey.inputmethod.engine.MozcEngine
import org.mozkey.inputmethod.engine.MozcMessages
import org.mozkey.inputmethod.engine.PhraseHistory
import org.mozkey.inputmethod.engine.SpaceKey
import org.mozkey.inputmethod.engine.StrokeEraseState
import org.mozkey.inputmethod.keyboard.CandidateBarView
import org.mozkey.inputmethod.keyboard.CandidatePacking
import org.mozkey.inputmethod.keyboard.CursorExpectation
import org.mozkey.inputmethod.keyboard.FunctionKey
import org.mozkey.inputmethod.keyboard.KeyAction
import org.mozkey.inputmethod.keyboard.KeyboardLayouts
import org.mozkey.inputmethod.keyboard.KeyboardMode
import org.mozkey.inputmethod.keyboard.KeyboardView
import org.mozkey.inputmethod.keyboard.LatinVariants
import org.mozkey.inputmethod.keyboard.LatinWordTracker
import org.mozkey.inputmethod.keyboard.StrokeRecord
import org.mozkey.inputmethod.keyboard.Theme
import org.mozkey.inputmethod.settings.ArteStrokeMode
import org.mozkey.inputmethod.settings.Prefs
import org.mozkey.inputmethod.settings.StrokeDebugLog
import org.mozkey.inputmethod.zenz.ZenzManager
import java.io.File

/**
 * Mozkey for Android: an InputMethodService on top of libmozc.so.
 *
 * Kana input is composed by the Mozc session (key events in, preedit /
 * candidates / result out). Alphabet and symbol keyboards commit text directly.
 * Live conversion and Zenz correction are driven by the session itself: the
 * service only has to honor `Output.callback`, which asks it to send a follow-up
 * session command after a delay.
 */
class MozkeyInputMethodService :
    InputMethodService(),
    KeyboardView.Listener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private enum class ShiftState { OFF, ONCE, LOCKED }

    private lateinit var prefs: Prefs
    private lateinit var engine: MozcEngine
    private lateinit var zenz: ZenzManager
    private val main = Handler(Looper.getMainLooper())

    private var keyboardView: KeyboardView? = null
    private var candidateBar: CandidateBarView? = null

    /** Left space, panel (candidate bar + keyboard) and right space of the input view. */
    private var dockViews: Array<View>? = null

    private var mode = KeyboardMode.KANA_FLICK
    private var shift = ShiftState.OFF
    private var enterLabel = KeyboardLayouts.LABEL_ENTER

    /** True while the editor shows a Mozc preedit. Updated when an output is rendered. */
    private var hasComposition = false

    /** Commands sent to the engine whose output has not been rendered yet. */
    private var inFlight = 0

    /**
     * Bumped whenever the composition is abandoned on the UI side. Outputs that
     * were requested under an older epoch are dropped instead of being rendered.
     */
    private var epoch = 0

    /** Start of the composing region in the editor, as last reported by the app. */
    private var composingStart = -1

    /** Surrounding text captured when the current composition started. */
    private var compositionContext: MozcContext? = null

    /** App-layer phrase history: phrases committed before, offered again by reading prefix. */
    private lateinit var phraseHistory: PhraseHistory

    /** Reading (concatenated preedit keys) of the composition in the last rendered output. */
    private var lastReading = ""

    /** History phrases currently shown in the candidate bar, by their reserved negative id. */
    private var historyById: Map<Int, PhraseHistory.Entry> = emptyMap()

    private var pendingCallback: Runnable? = null
    private var fieldIncognito = false
    private var fieldIsPassword = false

    /**
     * False where the IME must not rewrite text it committed before (the alphabet
     * word variants, the commit undo): password fields (nothing typed there is
     * remembered, and the text cannot be seen) and editors without a text model
     * (TYPE_NULL, such as terminals), where the text before the cursor cannot be trusted.
     */
    private var fieldAllowsTextRewrite = false

    /** The word being typed on an alphabet keyboard (plan B', design notes §11). */
    private val latinWord = LatinWordTracker()

    /** Tells the cursor reports of our own direct edits from foreign cursor moves. */
    private val cursorExpectation = CursorExpectation()

    /** Word variants currently shown in the candidate bar, by their reserved negative id. */
    private var variantById: Map<Int, String> = emptyMap()

    /** Commits of kana conversions that Mozc's UNDO may take back (commit undo). */
    private val commitUndo = CommitUndoState()

    /** `status.undo_available` of the last rendered output. */
    private var lastUndoAvailable = false

    /** The part of the shown preedit left of the cursor (empty when nothing is composed). */
    private var preeditBeforeCursor = ""

    /** The candidates of the last rendered output, without the undo chip. */
    private var candidateBase: List<CandidateBarView.Candidate> = emptyList()
    private var candidateBaseFocused = -1

    /** True while the candidate bar starts with the undo chip. */
    private var undoChipShown = false

    /** The アルテ strokes a ⌫ flick can erase whole (design §22). */
    private val strokeErase = StrokeEraseState()

    /** なぞり入力のデバッグ記録 (design stroke-debug): each record goes to the app's own file. */
    private val strokeRecordSink: (StrokeRecord) -> Unit = { StrokeDebugLog.append(this, it) }

    private val isKanaMode: Boolean
        get() = mode.isKana

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.raw.registerOnSharedPreferenceChangeListener(this)
        zenz = ZenzManager(applicationContext)
        ZenzManager.current = zenz
        engine = MozcEngine(this)
        MozcEngine.current = engine
        phraseHistory = PhraseHistory(File(filesDir, PHRASE_HISTORY_FILE))
        engine.initialize { ok ->
            Diagnostics.engineReady = ok
            if (ok) {
                engine.setRequest(MozcMessages.mobileRequest(prefs.kanaLayout))
                applyConfig()
                maybeLoadZenz()
            }
        }
    }

    override fun onDestroy() {
        prefs.raw.unregisterOnSharedPreferenceChangeListener(this)
        cancelPendingCallback()
        engine.syncData()
        phraseHistory.flush()
        if (MozcEngine.current === engine) MozcEngine.current = null
        if (ZenzManager.current === zenz) ZenzManager.current = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val theme = Theme.from(this)
        // Side dock: the candidate bar and the keyboard live in one vertical panel,
        // placed in a horizontal row between two spacers. Weights share out the
        // width in percent (see applyDock), so rotation, folding and split screen
        // need no pixel math. The spacers show the root's background.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(theme.background)
            weightSum = 100f
            isBaselineAligned = false
            // Lets the flick guide extend over the candidate bar and the bottom padding.
            clipChildren = false
            clipToPadding = false
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val spaceLeft = View(this)
        val spaceRight = View(this)
        root.addView(spaceLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
        root.addView(panel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 100f))
        root.addView(spaceRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))

        val candidateRows = prefs.candidateRows
        val candidateRowHeightDp = prefs.candidateRowHeightDp.toFloat()
        val bar = CandidateBarView(
            this, candidateRows, prefs.candidateFontSizeSp.toFloat(), candidateRowHeightDp,
        )
        bar.onCandidateSelected = { candidate ->
            val variant = variantById[candidate.id]
            val entry = historyById[candidate.id]
            when {
                candidate.id == UNDO_ID -> requestCommitUndo()
                variant != null -> replaceLatinWord(variant)
                entry != null -> commitHistoryPhrase(entry)
                else -> sendSessionCommand(MozcMessages.submitCandidate(candidate.id))
            }
        }
        // Fixed for the number of rows, however many candidates there are, so the
        // window does not resize while typing.
        val barHeight = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            CandidatePacking.barHeightDp(candidateRows, candidateRowHeightDp),
            resources.displayMetrics,
        ).toInt()
        panel.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight))

        val keyboard = KeyboardView(this)
        keyboard.listener = this
        keyboard.hapticEnabled = prefs.haptic
        keyboard.heightScale = prefs.keyboardHeightPercent / 100f
        keyboard.flickPreviewEnabled = prefs.flickPreview
        keyboard.flickThresholdDp = prefs.flickThresholdDp.toFloat()
        keyboard.turnFlickEnabled = prefs.kanaFlickStyle == Prefs.KanaFlickStyle.TURN
        keyboard.trimFlickEnabled = prefs.trimFlick
        keyboard.turnNumbersEnabled = prefs.turnNumbers
        keyboard.arteWordStroke = prefs.arteStrokeMode == ArteStrokeMode.WORD
        keyboard.wordDwellTiming = prefs.wordDwellTiming
        keyboard.wordDwellRepeat = prefs.wordDwellRepeat
        keyboard.wordSpillDepth = prefs.wordSpillDepth
        // Trim flicks that start on the candidate bar are recognized by the keyboard.
        bar.trimTarget = keyboard
        keyboard.overflowTop = barHeight.toFloat()
        panel.addView(
            keyboard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // Since Android 15 an IME that targets API 35+ draws edge to edge, so the
        // keyboard has to keep its keys clear of the navigation bar and cutouts.
        // Some apps hide the navigation bar, which drops the visible bottom inset
        // to zero and leaves the bottom key row inside the system's gesture area,
        // where its touches are swallowed. Keep the clearance the bar would take
        // if it were shown, so the bottom row always stays clear of that area.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val navBottom = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.navigationBars()
                ).bottom
                val bottom = maxOf(bars.bottom, navBottom)
                view.setPadding(bars.left, 0, bars.right, bottom)
                keyboard.overflowBottom = bottom.toFloat()
                insets
            }
        }

        keyboardView = keyboard
        candidateBar = bar
        dockViews = arrayOf(spaceLeft, panel, spaceRight)
        applyStrokeDebug()
        applyDock()
        updateKeyboard()
        return root
    }

    /**
     * Applies the side dock setting to the current input view: only the layout
     * weights change, so the views are kept (no rebuild) and a change from the
     * settings screen shows at once. The setting holds on every screen width.
     */
    private fun applyDock() {
        val views = dockViews ?: return
        val weights = prefs.keyboardDock.weights(prefs.keyboardDockWidthPercent)
        views.forEachIndexed { index, view ->
            val params = view.layoutParams as LinearLayout.LayoutParams
            if (params.weight != weights[index]) {
                params.weight = weights[index]
                view.layoutParams = params
            }
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        abandonComposition(finishInEditor = false)

        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        fieldIsPassword = inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) || inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        fieldIncognito = info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        fieldAllowsTextRewrite = !fieldIsPassword && info.inputType != InputType.TYPE_NULL
        applyStrokeDebug()
        resetLatinWord()
        cursorExpectation.sync(info.initialSelStart, info.initialSelEnd)

        mode = when {
            inputClass == InputType.TYPE_CLASS_NUMBER ||
                inputClass == InputType.TYPE_CLASS_PHONE ||
                inputClass == InputType.TYPE_CLASS_DATETIME -> KeyboardMode.SYMBOL_1
            fieldIsPassword ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_URI -> alphabetMode()
            else -> kanaMode()
        }
        shift = ShiftState.OFF

        enterLabel = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            KeyboardLayouts.LABEL_ENTER
        } else when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> "実行"
            EditorInfo.IME_ACTION_SEARCH -> "検索"
            EditorInfo.IME_ACTION_SEND -> "送信"
            EditorInfo.IME_ACTION_NEXT -> "次へ"
            EditorInfo.IME_ACTION_DONE -> "完了"
            else -> KeyboardLayouts.LABEL_ENTER
        }

        applyConfig()
        maybeLoadZenz()
        updateKeyboard()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        abandonComposition(finishInEditor = true)
        resetLatinWord()
        engine.syncData()
        phraseHistory.flush()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        abandonComposition(finishInEditor = false)
        resetLatinWord()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        composingStart = candidatesStart
        // Plan B': a cursor move that is not one of our own edits (a tap in the text,
        // a selection, the app changing it) ends the remembered word.
        if (!cursorExpectation.report(newSelStart, newSelEnd)) resetLatinWord()
        // Commit undo: Mozc does not see a tap in the text, a selection or the app
        // moving the cursor, so the IME stops offering the undo after any of them.
        if (commitUndo.depth > 0) {
            commitUndo.onCursorReport(newSelStart, newSelEnd, composing = candidatesStart >= 0)
            if (commitUndo.depth == 0 && undoChipShown) applyCandidateBar()
        }
        // The user (or the app) moved the cursor out of the text being composed:
        // leave that text as it is and start over. A report without a composing
        // region is ignored on purpose, because reports arrive asynchronously and
        // one for an earlier commit can still be in transit after the next
        // composition has started.
        if (hasComposition && candidatesStart >= 0 &&
            (newSelStart != newSelEnd || newSelStart < candidatesStart || newSelStart > candidatesEnd)
        ) {
            abandonComposition(finishInEditor = true)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android 17 enforces per-app memory limits. The Zenz model is the largest
        // allocation in this process and is cheap to reload, so give it back first.
        if (level >= TRIM_MEMORY_BACKGROUND) {
            releaseZenz()
            engine.syncData()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseZenz()
    }

    // ----------------------------------------------------------- configuration

    /** The kana keyboard chosen in the settings (12-key flick, QWERTY or アルテ). */
    private fun kanaMode(): KeyboardMode = prefs.kanaLayout.mode

    /** The alphabet keyboard chosen in the settings (QWERTY or 12-key flick). */
    private fun alphabetMode(): KeyboardMode = prefs.alphabetLayout.mode

    private fun applyConfig() {
        val liveConversion = prefs.liveConversion
        val zenzActive = liveConversion && prefs.zenz && zenz.isLoaded
        val timeout = prefs.zenzTimeoutMsec
        val incognito = prefs.incognito || fieldIncognito || fieldIsPassword
        Diagnostics.configLiveConversion = liveConversion
        Diagnostics.configZenz = zenzActive
        Diagnostics.configZenzTimeoutMsec = timeout
        engine.updateConfig { config ->
            config.sessionKeymap = Config.SessionKeymap.MOBILE
            config.useLiveConversion = liveConversion
            config.useZenzLiveCorrection = zenzActive
            config.zenzLiveCorrectionTimeoutMsec = timeout
            config.incognitoMode = incognito
            // 空白 with nothing composed (SpaceKey): only Precomposition's InsertSpace reads it.
            config.spaceCharacterForm = when (SpaceKey.mozcForm(prefs.spaceWidth)) {
                SpaceKey.MozcForm.FOLLOW_INPUT_MODE -> Config.FundamentalCharacterForm.FUNDAMENTAL_INPUT_MODE
                SpaceKey.MozcForm.HALF_WIDTH -> Config.FundamentalCharacterForm.FUNDAMENTAL_HALF_WIDTH
            }
        }
    }

    private fun maybeLoadZenz() {
        if (!engine.isReady || !prefs.zenz || !prefs.liveConversion) return
        if (zenz.state != ZenzManager.State.UNLOADED) return
        zenz.loadAsync { main.post { applyConfig() } }
    }

    private fun releaseZenz() {
        if (!zenz.isLoaded) return
        // Stop the session from scheduling Zenz requests before the model goes away.
        engine.updateConfig { it.useZenzLiveCorrection = false }
        zenz.unloadAsync()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            Prefs.KEY_KANA_LAYOUT -> {
                abandonComposition(finishInEditor = true)
                if (engine.isReady) engine.setRequest(MozcMessages.mobileRequest(prefs.kanaLayout))
                if (isKanaMode) mode = kanaMode()
                updateKeyboard()
            }
            Prefs.KEY_ALPHABET_LAYOUT -> if (mode.isAlphabet) {
                resetLatinWord()
                mode = alphabetMode()
                shift = ShiftState.OFF
                updateKeyboard()
            }
            Prefs.KEY_LATIN_VARIANTS -> resetLatinWord()
            Prefs.KEY_COMMIT_UNDO -> dropCommitUndo()
            Prefs.KEY_HAPTIC -> keyboardView?.hapticEnabled = prefs.haptic
            // Colors are read when the views are created, so build them again.
            // The candidate rows, row height and text size change the bar's height
            // and content, so likewise.
            Prefs.KEY_KEYBOARD_THEME, Prefs.KEY_KEY_BORDERS, Prefs.KEY_CANDIDATE_ROWS,
            Prefs.KEY_CANDIDATE_ROW_HEIGHT, Prefs.KEY_CANDIDATE_FONT_SIZE ->
                setInputView(onCreateInputView())
            Prefs.KEY_FLICK_PREVIEW -> keyboardView?.flickPreviewEnabled = prefs.flickPreview
            Prefs.KEY_FLICK_SENSITIVITY ->
                keyboardView?.flickThresholdDp = prefs.flickThresholdDp.toFloat()
            Prefs.KEY_KANA_FLICK_STYLE ->
                keyboardView?.turnFlickEnabled = prefs.kanaFlickStyle == Prefs.KanaFlickStyle.TURN
            Prefs.KEY_TRIM_FLICK -> keyboardView?.trimFlickEnabled = prefs.trimFlick
            Prefs.KEY_TURN_NUMBERS -> keyboardView?.turnNumbersEnabled = prefs.turnNumbers
            Prefs.KEY_ARTE_STROKE_MODE ->
                keyboardView?.arteWordStroke = prefs.arteStrokeMode == ArteStrokeMode.WORD
            Prefs.KEY_WORD_DWELL_SECOND, Prefs.KEY_WORD_DWELL_THIRD ->
                keyboardView?.wordDwellTiming = prefs.wordDwellTiming
            Prefs.KEY_WORD_DWELL_REPEAT -> keyboardView?.wordDwellRepeat = prefs.wordDwellRepeat
            Prefs.KEY_WORD_SPILL_DEPTH -> keyboardView?.wordSpillDepth = prefs.wordSpillDepth
            // 機能キーの幅 changes the アルテ frames' key weights: lay the keys out again.
            Prefs.KEY_SHOW_IME_SWITCH_KEY, Prefs.KEY_FUNCTION_KEY_WIDTH -> updateKeyboard()
            Prefs.KEY_KEYBOARD_HEIGHT -> keyboardView?.heightScale = prefs.keyboardHeightPercent / 100f
            Prefs.KEY_KEYBOARD_DOCK, Prefs.KEY_KEYBOARD_DOCK_WIDTH -> applyDock()
            Prefs.KEY_ZENZ, Prefs.KEY_LIVE_CONVERSION -> {
                if (prefs.zenz && prefs.liveConversion) maybeLoadZenz() else releaseZenz()
                applyConfig()
            }
            Prefs.KEY_STROKE_DEBUG -> applyStrokeDebug()
            Prefs.KEY_INCOGNITO -> {
                applyConfig()
                applyStrokeDebug()
            }
            else -> applyConfig()
        }
    }

    /**
     * なぞり入力のデバッグ記録 (design stroke-debug): the keyboard records the アルテ strokes
     * only while the setting is on, and never in a password field, a field that asks
     * for no personalized learning, or in incognito mode. Off = no recorder at all.
     */
    private fun applyStrokeDebug() {
        val keyboard = keyboardView ?: return
        val allowed = prefs.strokeDebug && !fieldIsPassword && !fieldIncognito && !prefs.incognito
        keyboard.strokeRecordSink = if (allowed) strokeRecordSink else null
    }

    // ------------------------------------------------------------------- input

    override fun onKey(action: KeyAction) {
        when (action) {
            is KeyAction.MozcChar -> sendMozcKey(MozcMessages.charKey(action.code), isCharacter = true)
            // Turn flick outputs: each code goes through Mozc in order, exactly as if typed.
            is KeyAction.MozcSequence ->
                for (code in action.codes) sendMozcKey(MozcMessages.charKey(code), isCharacter = true)
            // Turn flick digits: into the composition as is, half-width (design notes §16.1).
            is KeyAction.MozcAsIs -> sendMozcKey(MozcMessages.asIsKey(action.text), isCharacter = true)
            is KeyAction.Text -> commitDirect(action.text)
            is KeyAction.Function -> onFunctionKey(action.key)
        }
    }

    /** An アルテ stroke: sent as usual, remembered for the ⌫ flick (design §22). */
    override fun onStroke(action: KeyAction) {
        strokeErase.stroke { onKey(action) }
        updateStrokeErase()
    }

    override fun onLongPress(action: KeyAction): Boolean {
        if (action !is KeyAction.Function) return false
        return when (action.key) {
            FunctionKey.SWITCH_IME -> {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                true
            }
            // ⏎ held while composing: every segment left at once (EnterLongPress).
            // Not composing: not taken, so ⏎ fires on release as a tap would.
            FunctionKey.ENTER -> when (EnterLongPress.action(hasComposition || inFlight > 0, engine.isReady)) {
                EnterLongPress.Action.COMMIT_ALL -> {
                    Diagnostics.commitAllSent.incrementAndGet()
                    sendSessionCommand(MozcMessages.command(SessionCommand.CommandType.SUBMIT))
                    true
                }
                EnterLongPress.Action.NONE -> false
            }
            else -> false
        }
    }

    private fun onFunctionKey(key: FunctionKey) {
        val composing = hasComposition || inFlight > 0
        when (key) {
            FunctionKey.BACKSPACE ->
                if (isKanaMode && engine.isReady) {
                    // Fires on touch-down: a ⌫ flick that follows erases the rest of the stroke.
                    strokeErase.beforeBackspace()
                    sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.BACKSPACE))
                } else {
                    dropCommitUndo()
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    // One character before the cursor (a selection would already have
                    // ended the word and made the cursor unknown).
                    cursorExpectation.edit(-1)
                    latinWord.backspace()
                    showLatinVariants()
                }
            // Composing: Mozc converts / moves to the next candidate. Nothing composed:
            // Mozc inserts the space in the width of the setting (config, SpaceKey);
            // a half-width one comes back unconsumed and handleUnconsumed commits it.
            FunctionKey.SPACE -> when (SpaceKey.route(isKanaMode, engine.isReady)) {
                SpaceKey.Route.MOZC -> sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.SPACE))
                SpaceKey.Route.DIRECT_HALF -> commitDirect(" ")
            }
            FunctionKey.ENTER ->
                if (composing) sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.VIRTUAL_ENTER))
                else {
                    // Straight to the editor: Mozc never sees it, so its undo stack
                    // would outlive the change. The same for the arrows below.
                    dropCommitUndo()
                    endLatinWordAtUnknownCursor()
                    sendKeyChar('\n')
                }
            FunctionKey.LEFT ->
                if (composing) sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.VIRTUAL_LEFT))
                else {
                    dropCommitUndo()
                    endLatinWordAtUnknownCursor()
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                }
            FunctionKey.RIGHT ->
                if (composing) sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.VIRTUAL_RIGHT))
                else {
                    dropCommitUndo()
                    endLatinWordAtUnknownCursor()
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                }
            FunctionKey.MODE_KANA -> switchMode(kanaMode())
            // アルテ S → K (design §6.5): kana to kana, so the composition stays.
            FunctionKey.MODE_ARTE_NUMBER -> switchMode(KeyboardMode.KANA_ARTE_NUMBER)
            FunctionKey.MODE_ALPHABET -> switchMode(alphabetMode())
            FunctionKey.MODE_SYMBOL -> switchMode(KeyboardMode.SYMBOL_1)
            FunctionKey.SYMBOL_PAGE ->
                switchMode(if (mode == KeyboardMode.SYMBOL_1) KeyboardMode.SYMBOL_2 else KeyboardMode.SYMBOL_1)
            FunctionKey.SHIFT -> {
                shift = when (shift) {
                    ShiftState.OFF -> ShiftState.ONCE
                    ShiftState.ONCE -> ShiftState.LOCKED
                    ShiftState.LOCKED -> ShiftState.OFF
                }
                updateKeyboard()
            }
            FunctionKey.ERASE_STROKE -> {
                sendStrokeErase(strokeErase.requestErase())
                updateStrokeErase()
            }
            FunctionKey.SWITCH_IME ->
                if (!switchToNextInputMethod(false)) {
                    getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                }
            FunctionKey.NONE -> Unit
        }
    }

    private fun switchMode(newMode: KeyboardMode) {
        if (mode == newMode) return
        resetLatinWord()
        val leavingKana = isKanaMode
        mode = newMode
        if (leavingKana && !isKanaMode) {
            // Direct-input keyboards bypass Mozc, so nothing may stay half composed.
            abandonComposition(finishInEditor = true)
        }
        shift = ShiftState.OFF
        updateKeyboard()
    }

    /** Commits text without involving Mozc (alphabet and symbol keyboards). */
    private fun commitDirect(text: String) {
        val connection = currentInputConnection ?: return
        if (hasComposition || inFlight > 0) abandonComposition(finishInEditor = true)
        dropCommitUndo()
        val shifted = shift != ShiftState.OFF && mode.isAlphabet
        val committed = if (shifted) text.uppercase() else text
        val variants = latinVariantsActive()
        // A word that goes on from text already in the editor (the cursor was put
        // inside a word) cannot be followed from its start: not offered.
        val joinsText = variants && committed.firstOrNull()?.let(latinWord::startsWord) == true &&
            LatinVariants.continuesWord(connection.getTextBeforeCursor(1, 0))
        connection.commitText(committed, 1)
        cursorExpectation.edit(committed.length)
        if (variants) {
            latinWord.commit(committed)
            if (joinsText) latinWord.suspend()
            showLatinVariants()
        } else {
            resetLatinWord()
        }
        if (shift == ShiftState.ONCE) {
            shift = ShiftState.OFF
            updateKeyboard()
        }
    }

    // ------------------------------------------------- alphabet word variants

    /** Plan B' is on: an alphabet keyboard, the setting, and a field that allows it. */
    private fun latinVariantsActive(): Boolean =
        mode.isAlphabet && fieldAllowsTextRewrite && prefs.latinVariants

    /** Forgets the remembered word and takes its variants off the candidate bar. */
    private fun resetLatinWord() {
        latinWord.reset()
        if (variantById.isNotEmpty()) {
            variantById = emptyMap()
            candidateBar?.setCandidates(emptyList(), -1)
        }
    }

    /**
     * Enter and the arrow keys end the word. Where the cursor lands is up to the app
     * (an editor action, a line end), so it is unknown until the next report.
     */
    private fun endLatinWordAtUnknownCursor() {
        resetLatinWord()
        cursorExpectation.sync(-1, -1)
    }

    /** Shows the variants of the remembered word, or clears them when there are none. */
    private fun showLatinVariants() {
        val word = latinWord.word
        val forms = if (word.isEmpty() || !latinVariantsActive()) emptyList() else LatinVariants.variants(word)
        if (forms.isEmpty() && variantById.isEmpty()) return
        variantById = forms.mapIndexed { index, form -> variantId(index) to form }.toMap()
        candidateBar?.setCandidates(
            forms.mapIndexed { index, form -> CandidateBarView.Candidate(variantId(index), form, null) },
            -1,
        )
    }

    /**
     * Replaces the remembered word before the cursor with [variant] (a trailing ' or -
     * stays). Only when the editor really has that word right before the cursor:
     * otherwise (the app changed the text, or cannot tell) nothing is deleted.
     */
    private fun replaceLatinWord(variant: String) {
        val connection = currentInputConnection
        val word = latinWord.word
        val suffix = latinWord.suffix
        val typed = word + suffix
        if (connection == null || word.isEmpty() || !latinVariantsActive()) {
            resetLatinWord()
            return
        }
        // The word itself, and no word character in front of it (it must be whole).
        val before = connection.getTextBeforeCursor(typed.length + 1, 0)?.toString()
        if (before == null || !before.endsWith(typed) ||
            LatinVariants.continuesWord(before.substring(0, before.length - typed.length))
        ) {
            resetLatinWord()
            return
        }
        connection.beginBatchEdit()
        connection.deleteSurroundingText(typed.length, 0)
        connection.commitText(variant + suffix, 1)
        connection.endBatchEdit()
        cursorExpectation.edit(variant.length - word.length)
        // Remembered in the chosen form: another form can be chosen, and typing goes on from it.
        latinWord.replaceWord(variant)
        showLatinVariants()
    }

    /**
     * [applyUnconsumed] false: a special key Mozc does not consume is dropped instead of
     * being applied to the editor (the ⌫ flick's BACKSPACEs must never reach committed text).
     */
    private fun sendMozcKey(key: MozcKeyEvent, isCharacter: Boolean = false, applyUnconsumed: Boolean = true) {
        if (!engine.isReady) return
        cancelPendingCallback()
        if (isCharacter && !hasComposition && inFlight == 0) {
            compositionContext = captureContext()
        }
        val sentEpoch = epoch
        inFlight++
        strokeErase.onSent(key = true)
        Diagnostics.keysSent.incrementAndGet()
        engine.sendKey(key, compositionContext) { output ->
            if (sentEpoch != epoch) return@sendKey
            inFlight--
            render(output)
            if (!output.consumed && key.hasSpecialKey() && applyUnconsumed) handleUnconsumed(key.specialKey)
        }
    }

    /** The rest of a stroke erased by a ⌫ flick: [count] BACKSPACEs, within the composition only. */
    private fun sendStrokeErase(count: Int) {
        repeat(count) {
            sendMozcKey(MozcMessages.specialKey(MozcKeyEvent.SpecialKey.BACKSPACE), applyUnconsumed = false)
        }
    }

    /** Tells the keyboard what a ⌫ flick would erase now (nothing while outputs are on their way). */
    private fun updateStrokeErase() {
        keyboardView?.strokeEraseText = strokeErase.erasable()?.text
    }

    /** [undoOf]: the command is an UNDO taking back that commit (checked when it answers). */
    private fun sendSessionCommand(command: SessionCommand, undoOf: CommitUndoState.Commit? = null) {
        if (!engine.isReady) return
        cancelPendingCallback()
        val sentEpoch = epoch
        inFlight++
        strokeErase.onSent(key = false)
        engine.sendCommand(command, compositionContext) { output ->
            if (sentEpoch != epoch) return@sendCommand
            inFlight--
            if (undoOf != null) renderUndo(output, undoOf) else render(output)
        }
    }

    /**
     * Reads the text around the cursor once, at the start of a composition. Mozc
     * uses it for history-aware prediction and Zenz uses it as left/right context.
     * Password fields never expose their content to the engine.
     */
    private fun captureContext(): MozcContext? {
        val builder = MozcContext.newBuilder()
        if (fieldIsPassword) {
            return builder.setInputFieldType(MozcContext.InputFieldType.PASSWORD).build()
        }
        builder.inputFieldType = MozcContext.InputFieldType.NORMAL
        val connection = currentInputConnection ?: return builder.build()
        connection.getTextBeforeCursor(CONTEXT_CHARS, 0)?.let { builder.precedingText = it.toString() }
        connection.getTextAfterCursor(CONTEXT_CHARS, 0)?.let { builder.followingText = it.toString() }
        return builder.build()
    }

    /** A special key Mozc did not handle (no composition): apply it to the editor. */
    private fun handleUnconsumed(key: MozcKeyEvent.SpecialKey) {
        // The editor changes without Mozc: its undo stack no longer matches.
        dropCommitUndo()
        when (key) {
            MozcKeyEvent.SpecialKey.BACKSPACE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            MozcKeyEvent.SpecialKey.SPACE -> currentInputConnection?.commitText(" ", 1)
            MozcKeyEvent.SpecialKey.VIRTUAL_ENTER, MozcKeyEvent.SpecialKey.ENTER -> sendKeyChar('\n')
            MozcKeyEvent.SpecialKey.VIRTUAL_LEFT -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            MozcKeyEvent.SpecialKey.VIRTUAL_RIGHT -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            else -> {}
        }
    }

    // ------------------------------------------------------------------ output

    private fun render(output: Output) {
        val connection = currentInputConnection
        val hasPreedit = output.hasPreedit() && output.preedit.segmentCount > 0
        val committed = output.hasResult() && output.result.type == Result.ResultType.STRING

        // Phrase history learns from commits. The reading of the part that was
        // just committed precedes the reading of what is still being composed.
        val remainingReading =
            if (hasPreedit) output.preedit.segmentList.joinToString("") { it.key } else ""
        val recordedReading = if (committed) recordPhrase(output.result.value, remainingReading) else null
        lastReading = remainingReading

        // Commit undo: a commit Mozc can take back is remembered; an output without
        // undo_available (typing, ⌫, a reset...) means nothing can be taken back.
        lastUndoAvailable = output.hasStatus() && output.status.undoAvailable
        commitUndo.onOutput(lastUndoAvailable, if (committed) output.result.value else null, recordedReading)

        preeditBeforeCursor = ""
        if (connection != null) {
            connection.beginBatchEdit()
            if (output.hasDeletionRange()) {
                val range = output.deletionRange
                // Mozc counts the range from the start of the preedit (commands.proto
                // DeletionRange), the editor from the cursor: the preedit goes first.
                // The lengths are in Unicode characters (Util::CharsLen), so code
                // points, or a surrogate pair (emoji, 𠮷) would be cut in half.
                if (hasComposition) connection.setComposingText("", 1)
                connection.deleteSurroundingTextInCodePoints(
                    (-range.offset).coerceAtLeast(0), (range.length + range.offset).coerceAtLeast(0),
                )
                commitUndo.expectCursorMove()
            }
            if (committed) {
                connection.commitText(output.result.value, 1)
            }
            if (hasPreedit) {
                preeditBeforeCursor = showPreedit(connection, output.preedit)
            } else if (hasComposition && !committed) {
                connection.setComposingText("", 1)
            }
            connection.endBatchEdit()
        }

        hasComposition = hasPreedit
        if (committed || !hasPreedit) {
            // The text around the cursor changed; read it again for the next composition.
            compositionContext = null
        }

        showCandidates(output)
        candidateBar?.setStatus(
            when {
                !hasPreedit -> CandidateBarView.Status.NONE
                output.zenzLiveCorrectionApplied -> CandidateBarView.Status.ZENZ_APPLIED
                output.zenzLiveCorrectionPending -> CandidateBarView.Status.ZENZ_PENDING
                else -> CandidateBarView.Status.NONE
            }
        )
        if (output.zenzLiveCorrectionPending) Diagnostics.zenzPendingOutputs.incrementAndGet()
        if (output.zenzLiveCorrectionApplied) Diagnostics.zenzAppliedOutputs.incrementAndGet()
        updateDynamicLabels()
        scheduleCallback(output)

        // ⌫ flick (design §22): the composition as Mozc now has it, and what can be erased.
        sendStrokeErase(strokeErase.onRendered(remainingReading, !hasPreedit || editableAtEnd(output.preedit)))
        updateStrokeErase()
    }

    /** Nothing under conversion and the caret at the end: a BACKSPACE takes the last character. */
    private fun editableAtEnd(preedit: Preedit): Boolean {
        var length = 0
        for (segment in preedit.segmentList) {
            if (segment.annotation == Preedit.Segment.Annotation.HIGHLIGHT) return false
            length += segment.value.codePointCount(0, segment.value.length)
        }
        return preedit.cursor == length
    }

    /** Shows [preedit] in the editor. Returns the part of it left of the cursor. */
    private fun showPreedit(connection: InputConnection, preedit: Preedit): String {
        val text = StringBuilder()
        val spans = ArrayList<Triple<Int, Int, Boolean>>()
        var converted = false
        for (segment in preedit.segmentList) {
            val start = text.length
            text.append(segment.value)
            val highlighted = segment.annotation == Preedit.Segment.Annotation.HIGHLIGHT
            if (highlighted) converted = true
            spans.add(Triple(start, text.length, highlighted))
        }
        val styled = SpannableString(text)
        val focusColor = Theme.from(this).candidateFocus
        for ((start, end, highlighted) in spans) {
            if (start == end) continue
            styled.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (highlighted) {
                styled.setSpan(BackgroundColorSpan(focusColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attribute = TextAttribute.Builder()
            if (Build.VERSION.SDK_INT >= API_ANDROID_17) {
                // Android 17 accessibility: tell screen readers whether this text is
                // a chosen conversion candidate or still the raw reading.
                attribute.setTextSuggestionSelected(converted)
            }
            connection.setComposingText(styled, 1, attribute.build())
        } else {
            connection.setComposingText(styled, 1)
        }

        // Mozc reports the caret in Unicode characters from the start of the preedit.
        val length = text.codePointCount(0, text.length)
        val cursor = preedit.cursor
        if (cursor in 0 until length && composingStart >= 0) {
            val inPreedit = text.offsetByCodePoints(0, cursor)
            val offset = composingStart + inPreedit
            connection.setSelection(offset, offset)
            return text.substring(0, inPreedit)
        }
        // setComposingText(..., 1) leaves the cursor at the end of the preedit.
        return text.toString()
    }

    /**
     * Mozc's answer to an UNDO for [commit]. It is applied only when it deletes
     * exactly that commit (checked against the editor before the UNDO was sent).
     * Otherwise Mozc's stack held something else (a commit Mozc did not record,
     * such as the Enter on a Zenz correction): the editor is left as it is and
     * the session starts over.
     */
    private fun renderUndo(output: Output, commit: CommitUndoState.Commit) {
        val range = if (output.hasDeletionRange()) output.deletionRange else null
        if (!CommitUndoState.deletionMatches(range != null, range?.offset ?: 0, range?.length ?: 0, commit.text)) {
            Diagnostics.commitUndoRejected.incrementAndGet()
            abandonComposition(finishInEditor = true)
            return
        }
        // The undone commit is no longer a phrase the user chose.
        commit.recordedReading?.let { phraseHistory.unrecord(it, commit.text) }
        // The composing region moves with the deletion; let the next report say where.
        composingStart = -1
        render(output)
    }

    private fun showCandidates(output: Output) {
        val bar = candidateBar ?: return
        val list = ArrayList<CandidateBarView.Candidate>()
        var focused = -1
        // During live conversion only candidate_window holds ids Mozc accepts for
        // SUBMIT_CANDIDATE; all_candidate_words is then the hidden conversion list.
        val source = CandidateSource.pick(
            liveConversion = output.liveConversion,
            liveConversionPending = output.liveConversionPending,
            hasAllCandidateWords = output.hasAllCandidateWords() && output.allCandidateWords.candidatesCount > 0,
            hasCandidateWindow = output.hasCandidateWindow() && output.candidateWindow.candidateCount > 0,
        )
        if (source == CandidateSource.Source.ALL_CANDIDATE_WORDS) {
            val words = output.allCandidateWords
            for (word in words.candidatesList) {
                list.add(
                    CandidateBarView.Candidate(
                        word.id, word.value,
                        if (word.hasAnnotation() && word.annotation.hasDescription()) word.annotation.description else null,
                    )
                )
            }
            if (words.hasFocusedIndex()) focused = words.focusedIndex
        } else if (source == CandidateSource.Source.CANDIDATE_WINDOW) {
            val window = output.candidateWindow
            for (candidate in window.candidateList) {
                list.add(
                    CandidateBarView.Candidate(
                        candidate.id, candidate.value,
                        if (candidate.hasAnnotation() && candidate.annotation.hasDescription()) {
                            candidate.annotation.description
                        } else null,
                    )
                )
            }
            if (window.hasFocusedIndex()) focused = window.focusedIndex
        }
        // History phrases go first: they are what the user most likely wants
        // to type again, and they never carry the conversion focus.
        val history = historySuggestions(output)
        historyById = if (history.isEmpty()) {
            emptyMap()
        } else {
            history.mapIndexed { index, entry -> historyId(index) to entry }.toMap()
        }
        if (history.isNotEmpty()) {
            val chips = history.mapIndexed { index, entry ->
                CandidateBarView.Candidate(historyId(index), entry.value, HISTORY_DESCRIPTION)
            }
            list.addAll(0, chips)
            if (focused >= 0) focused += chips.size
        }
        candidateBase = list
        candidateBaseFocused = focused
        applyCandidateBar(bar)
    }

    /**
     * Shows the candidates of the last output, led by the undo chip while a commit
     * can be taken back. Called again (without a new output) when the undo ends.
     */
    private fun applyCandidateBar(bar: CandidateBarView? = candidateBar) {
        if (bar == null) return
        val offer = CommitUndoState.shouldOfferChip(
            enabled = prefs.commitUndo,
            kanaMode = isKanaMode,
            fieldAllowsRewrite = fieldAllowsTextRewrite,
            undoAvailable = lastUndoAvailable,
            depth = commitUndo.depth,
        )
        undoChipShown = offer
        if (offer) {
            val list = ArrayList<CandidateBarView.Candidate>(candidateBase.size + 1)
            list.add(CandidateBarView.Candidate(UNDO_ID, UNDO_LABEL, null))
            list.addAll(candidateBase)
            bar.setCandidates(list, if (candidateBaseFocused >= 0) candidateBaseFocused + 1 else -1)
        } else {
            bar.setCandidates(candidateBase, candidateBaseFocused)
        }
    }

    // ------------------------------------------------------------ commit undo

    /** Stops offering the commit undo (Mozc's stack is left alone: no command is sent). */
    private fun dropCommitUndo() {
        commitUndo.invalidate()
        if (undoChipShown) applyCandidateBar()
    }

    /**
     * The undo chip was tapped. UNDO goes to Mozc only when the editor still shows
     * the commit right before the composition (or the cursor), with nothing
     * selected (design notes §6.3); otherwise the undo just ends.
     */
    private fun requestCommitUndo() {
        val commit = commitUndo.top
        val connection = currentInputConnection
        val offered = CommitUndoState.shouldOfferChip(
            prefs.commitUndo, isKanaMode, fieldAllowsTextRewrite, lastUndoAvailable, commitUndo.depth,
        )
        // A tap while a command is on its way (a quick second tap on the chip) is
        // ignored: the answer may still change what the next UNDO would take back.
        if (inFlight > 0) return
        if (commit == null || connection == null || !offered || !engine.isReady) {
            dropCommitUndo()
            return
        }
        val preedit = if (hasComposition) preeditBeforeCursor else ""
        val before = connection.getTextBeforeCursor(commit.text.length + preedit.length + 1, 0)
        val selected = connection.getSelectedText(0)
        if (!CommitUndoState.matchesEditor(before, selected, commit.text, preedit)) {
            dropCommitUndo()
            return
        }
        commitUndo.popForUndo()
        Diagnostics.commitUndoSent.incrementAndGet()
        sendSessionCommand(MozcMessages.command(SessionCommand.CommandType.UNDO), undoOf = commit)
    }

    // --------------------------------------------------------- phrase history

    /** Phrase history is learned and offered only where Mozc itself would learn. */
    private fun phraseLearningAllowed(): Boolean =
        prefs.phraseHistory && !prefs.incognito && !fieldIncognito && !fieldIsPassword

    /**
     * Records one committed conversion in the phrase history. [remainingReading]
     * is the reading of the part still being composed after the commit (empty
     * when the commit finished the composition); the committed part's reading
     * is what precedes it in [lastReading]. Returns the reading it was recorded
     * under, or null when nothing was recorded.
     */
    private fun recordPhrase(value: String, remainingReading: String): String? {
        if (!phraseLearningAllowed()) return null
        val committedReading = when {
            remainingReading.isEmpty() -> lastReading
            lastReading.endsWith(remainingReading) ->
                lastReading.dropLast(remainingReading.length)
            else -> return null
        }
        if (committedReading.isEmpty()) return null
        return if (phraseHistory.record(committedReading, value)) committedReading else null
    }

    /**
     * Previously committed phrases whose reading starts with the current one.
     * Only in the plain suggestion state: once a segment is highlighted, the
     * bar belongs to the conversion candidates.
     */
    private fun historySuggestions(output: Output): List<PhraseHistory.Entry> {
        if (!phraseLearningAllowed()) return emptyList()
        if (!output.hasPreedit() || output.preedit.segmentCount == 0) return emptyList()
        if (output.preedit.segmentList.any {
                it.annotation == Preedit.Segment.Annotation.HIGHLIGHT
            }
        ) return emptyList()
        val reading = output.preedit.segmentList.joinToString("") { it.key }
        if (reading.isEmpty()) return emptyList()
        return phraseHistory.suggest(reading)
    }

    /** Commits a history phrase directly, replacing the current composition. */
    private fun commitHistoryPhrase(entry: PhraseHistory.Entry) {
        // Count the reuse under the phrase's own reading, not the typed prefix.
        phraseHistory.record(entry.reading, entry.value)
        val connection = currentInputConnection
        abandonComposition(finishInEditor = false)
        connection?.commitText(entry.value, 1)
    }

    /**
     * Live conversion and Zenz correction are asynchronous on the session side.
     * The session asks for a follow-up command (apply the debounced conversion,
     * poll the Zenz result) through `Output.callback`; stale callbacks carry a
     * generation number and are rejected by the session itself.
     */
    private fun scheduleCallback(output: Output) {
        cancelPendingCallback()
        if (!output.hasCallback() || !output.callback.hasSessionCommand()) return
        val command = output.callback.sessionCommand
        when (command.type) {
            SessionCommand.CommandType.APPLY_LIVE_CONVERSION ->
                Diagnostics.liveConversionCallbacks.incrementAndGet()
            SessionCommand.CommandType.APPLY_ZENZ_LIVE_CORRECTION ->
                Diagnostics.zenzCallbacks.incrementAndGet()
            else -> {}
        }
        val delay = output.callback.delayMillisec.toLong().coerceIn(0L, 10_000L)
        val runnable = Runnable {
            pendingCallback = null
            sendSessionCommand(command)
        }
        pendingCallback = runnable
        main.postDelayed(runnable, delay)
    }

    private fun cancelPendingCallback() {
        pendingCallback?.let { main.removeCallbacks(it) }
        pendingCallback = null
    }

    /**
     * Drops the current composition. With [finishInEditor] the visible preedit is
     * kept as plain text; either way the session context is reset and every output
     * that is still on its way is ignored.
     */
    private fun abandonComposition(finishInEditor: Boolean) {
        cancelPendingCallback()
        val hadWork = hasComposition || inFlight > 0
        if (finishInEditor && hadWork) currentInputConnection?.finishComposingText()
        epoch++
        inFlight = 0
        hasComposition = false
        compositionContext = null
        composingStart = -1
        lastReading = ""
        historyById = emptyMap()
        latinWord.reset()
        variantById = emptyMap()
        // RESET_CONTEXT below empties Mozc's undo stack too.
        commitUndo.invalidate()
        lastUndoAvailable = false
        strokeErase.reset()
        keyboardView?.strokeEraseText = null
        preeditBeforeCursor = ""
        candidateBase = emptyList()
        candidateBaseFocused = -1
        undoChipShown = false
        if (engine.isReady) {
            // RESET_CONTEXT cancels any composition and confirms pending learning.
            // REVERT must not be used here: with no composition it undoes the
            // learning of the last committed conversion.
            engine.sendCommand(MozcMessages.command(SessionCommand.CommandType.RESET_CONTEXT))
        }
        candidateBar?.setCandidates(emptyList(), -1)
        candidateBar?.setStatus(CandidateBarView.Status.NONE)
        updateDynamicLabels()
    }

    // ---------------------------------------------------------------------- UI

    private fun updateKeyboard() {
        val keyboard = keyboardView ?: return
        keyboard.setLayout(KeyboardLayouts.forMode(mode, prefs.showImeSwitchKey, prefs.functionKeyScale))
        keyboard.setShifted(shift != ShiftState.OFF, locked = shift == ShiftState.LOCKED)
        updateDynamicLabels()
    }

    private fun updateDynamicLabels() {
        val keyboard = keyboardView ?: return
        keyboard.setEnterLabel(if (hasComposition) "確定" else enterLabel)
        keyboard.setSpaceLabel(if (hasComposition && isKanaMode) "変換" else null)
    }

    companion object {
        /** Characters of surrounding text handed to the engine on each side. */
        private const val CONTEXT_CHARS = 64

        /** File in the app's private storage holding the phrase history. */
        private const val PHRASE_HISTORY_FILE = "phrase_history.tsv"

        /** Candidate-bar description shown on history phrases. */
        private const val HISTORY_DESCRIPTION = "履歴"

        /** History candidates use reserved negative ids; Mozc's own ids are never negative. */
        private const val HISTORY_ID_BASE = -1_000_000

        private fun historyId(index: Int): Int = HISTORY_ID_BASE - index

        /** Alphabet word variants use their own reserved range, apart from the history ids. */
        private const val VARIANT_ID_BASE = -2_000_000

        private fun variantId(index: Int): Int = VARIANT_ID_BASE - index

        /** The commit undo chip, in a reserved id of its own (apart from the history and variant ranges). */
        private const val UNDO_ID = -3_000_000

        /**
         * Label of the undo chip. The candidate bar draws only a candidate's value
         * (a description is read out, not shown), so "戻す" is part of the label.
         */
        private const val UNDO_LABEL = "↶ 戻す"

        /** Build.VERSION_CODES for Android 17. */
        private const val API_ANDROID_17 = 37
    }
}
