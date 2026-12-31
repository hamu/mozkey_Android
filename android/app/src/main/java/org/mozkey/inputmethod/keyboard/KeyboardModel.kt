package org.mozkey.inputmethod.keyboard

/** Keys that are handled by the IME service rather than typed as text. */
enum class FunctionKey {
    BACKSPACE, ENTER, SPACE, LEFT, RIGHT,
    MODE_KANA, MODE_ALPHABET, MODE_SYMBOL,

    /** アルテ: the S up flick (S → K) switches to the 10-key digits (design §6.5, Phase 3). */
    MODE_ARTE_NUMBER,

    /**
     * アルテ: the ⌫ flick to the left (design §22, W4) erases the rest of the last
     * stroke (the ⌫ itself already went on touch-down). Fired by [KeyboardView], never
     * placed on a key.
     */
    ERASE_STROKE,
    SHIFT, SYMBOL_PAGE, SWITCH_IME, NONE,
}

sealed class KeyAction {
    /** A key code interpreted by Mozc's romaji table (kana modes). */
    data class MozcChar(val code: Int) : KeyAction()

    /** Text committed as is (alphabet and symbol modes). */
    data class Text(val text: String) : KeyAction()

    data class Function(val key: FunctionKey) : KeyAction()

    /**
     * Several key codes sent to Mozc one after another, each as if typed alone
     * (turn flick outputs such as "が" = か + 濁点). Never use [Text] for kana:
     * it commits the composition instead of extending it.
     */
    class MozcSequence(val codes: IntArray) : KeyAction() {
        override fun equals(other: Any?): Boolean = other is MozcSequence && codes.contentEquals(other.codes)
        override fun hashCode(): Int = codes.contentHashCode()
        override fun toString(): String = "MozcSequence(${codes.joinToString { it.toChar().toString() }})"
    }

    /**
     * Text typed into the composition as is (Mozc input_style AS_IS), not through the
     * romaji table: the turn flick digits (design notes §16.1). Half-width stays
     * half-width, and the text being composed is extended rather than committed.
     */
    data class MozcAsIs(val text: String) : KeyAction()
}

/**
 * One flick target of a key. [hint] = drawn as a small hint on the idle key (false for
 * the アルテ 10-key's "back to kana" flicks, which every key has; the bubble of a
 * pressed key still shows them).
 */
class Flick(val label: String, val action: KeyAction, val hint: Boolean = true)

/**
 * The eight absolute directions used by the turn flick. [angle] is in degrees,
 * counterclockwise from east with y pointing up (screen y is flipped).
 */
enum class Dir8(val angle: Float) {
    E(0f), NE(45f), N(90f), NW(135f), W(180f), SW(225f), S(270f), SE(315f);

    val isDiagonal: Boolean get() = ordinal % 2 == 1

    /** Unit vector in screen coordinates (y down). */
    val dx: Float get() = UNIT[ordinal * 2]
    val dy: Float get() = UNIT[ordinal * 2 + 1]

    companion object {
        private const val D = 0.70710677f
        private val UNIT = floatArrayOf(1f, 0f, D, -D, 0f, -1f, -D, -D, -1f, 0f, -D, D, 0f, 1f, D, D)

        /** The direction of a [Key.LEFT]..[Key.DOWN] flick. */
        fun ofFlick(index: Int): Dir8 = when (index) {
            Key.LEFT -> W
            Key.UP -> N
            Key.RIGHT -> E
            else -> S
        }
    }
}

/** How a turn target is shown in the guide. */
enum class GuideStyle {
    /** A key-sized bubble beside its parent (the plain flick targets). */
    BUBBLE,

    /**
     * A small mark ("゛" "゜" "小", "う" after a small ゅ/ょ, 外来音 "ぃ") on a corner of its
     * parent's bubble or cell, or on the middle of a side when [TurnNode.guideAt] is
     * orthogonal.
     */
    CORNER_MARK,

    /**
     * A smaller bubble just outside one side of the first-direction bubble (the
     * "frame"): the small ゃ ゅ ょ of the い段 (design notes §13.6).
     */
    CELL,

    /**
     * A small mark chosen by place, not by turning: the 連母音 "う" (design notes
     * §14.10) and the digits (§16.2). It stands for the plain flick cell on its
     * [TurnNode.guideAt] side, in the row of the key itself (right = where け is for
     * "う", left = where き is for the digits), and is drawn on the middle of that
     * cell's outer side (the right / left side of the guide).
     */
    PLACE_MARK,
}

/** Directions a cell-mode node accepts for one child, in degrees (design notes §13.2.4). */
class Sector(val centerDeg: Float, val halfDeg: Float)

/**
 * One node of a key's turn flick tree. The root is the key itself (tap); its
 * children are the plain flick targets, and deeper nodes are reached by turning.
 * [children] are keyed by the direction the finger has to move to reach them.
 */
class TurnNode(
    /** Text entered on release: kana, or a digit (Phase 5); "" when the node stands for nothing. */
    val output: String,
    /** Sent on release. */
    val action: KeyAction,
    /** Shown in the guide when this node is selected, and on the key without the guide. */
    val label: String = output,
    /** Short glyph for [GuideStyle.CORNER_MARK] targets. */
    val mark: String = label,
    val style: GuideStyle = GuideStyle.BUBBLE,
    /** Where the guide draws this node relative to its parent (side or corner). */
    val guideAt: Dir8? = null,
    val children: Map<Dir8, TurnNode> = emptyMap(),
    /**
     * True when [TurnEngine] judges moves from this node with the cell rules
     * (design notes §13.2): every first-direction bubble with targets and everything
     * below it (the い段 since Phase 3, the う段 / え段 / お段 since Phase 4, §14.2.1).
     */
    val cellMode: Boolean = false,
    /**
     * Directions in which a cell-mode parent accepts this node, overriding the
     * default (the map key's direction ± [TurnEngine.SNAP_DEG]). Used by the "う" of 拗長音.
     */
    val accept: Sector? = null,
)

class Key(
    val label: String,
    val action: KeyAction,
    /** Flick targets in the order left, up, right, down; null where none. */
    val flicks: List<Flick?> = emptyList(),
    val weight: Float = 1f,
    /** Rendered in the secondary key color. */
    val functional: Boolean = false,
    /** Fires on touch down and repeats while held. */
    val repeatable: Boolean = false,
    /**
     * Turn flick tree (root = tap), used only while the turn flick style is on.
     * Null for keys without turn targets; such keys always behave as plain flick keys.
     */
    val turnRoot: TurnNode? = null,
    /**
     * [turnRoot] without the turn flick digits (design notes §16.9-6), used while the
     * numbers setting is off: the Phase 1–4 tree. Null where only the digits made a
     * tree (わ), so such a key keeps the plain flick.
     */
    val turnRootWithoutNumbers: TurnNode? = turnRoot,
    /**
     * The role of a key in the アルテ 12-key area (design §2.1): consonant keys and Y
     * begin strokes ([StrokeEngine]), vowel keys are their targets. Null elsewhere.
     */
    val arte: ArteRole? = null,
    /**
     * アルテ改 (design new-layout §4.1 D): the word strokes register this key on entering
     * its core, as Y, and drop it after a straight pass. Only アルテ改's N has it.
     */
    val arteEntry: Boolean = false,
) {
    val hasFlicks: Boolean get() = flicks.any { it != null }

    companion object {
        const val LEFT = 0
        const val UP = 1
        const val RIGHT = 2
        const val DOWN = 3
    }
}

/**
 * The trim flick of a layout (design notes §12; アルテ design §6.4): [action] is what
 * an armed trim flick sends for "っ", in the encoding of the romaji table the layout
 * runs with. The flick table needs the 12-key codes ([TurnTables.TRIM_ACTION]); the
 * QWERTY mobile table of アルテ needs "xtu". [needsTurnFlick]: only while the turn flick
 * style is on (the 12-key kana flick keyboard); アルテ has it whatever that setting
 * says (owner's decision 8).
 */
class TrimSpec(val action: KeyAction, val needsTurnFlick: Boolean)

class KeyboardLayout(
    val rows: List<List<Key>>,
    val rowHeightDp: Float,
    /** The trim flick of this layout; null = none. */
    val trim: TrimSpec? = null,
) {
    /** True when the layout has turn flick keys (the 12-key kana layout). */
    val hasTurnKeys: Boolean = rows.any { row -> row.any { it.turnRoot != null } }

    /**
     * Whether the trim flick applies to this layout (the trim flick setting itself is
     * checked by the view). A layout that needs the turn flick also needs turn keys,
     * exactly as before アルテ.
     */
    fun trimActive(turnFlickEnabled: Boolean): Boolean {
        val spec = trim ?: return false
        return !spec.needsTurnFlick || (turnFlickEnabled && hasTurnKeys)
    }
}

enum class KeyboardMode {
    KANA_FLICK, KANA_QWERTY, KANA_ARTE,

    /**
     * アルテ改 (design new-layout §3.1 A0 + §4.1 D): the アルテ keys in their places with
     * other flicks (G = K up, F = K right, Z = Y left, M = I left) and N registered on entry.
     */
    KANA_ARTE_KAI,

    /**
     * アルテ改2 (design new-layout §8.7 "g44p2"): 4 × 4 keys in the place of アルテ's 12,
     * vowels along the bottom (A U I O, E above A), G Z M keys of their own.
     */
    KANA_ARTE_ZIGZAG,

    /**
     * アルテ改3 (design new-layout §8.9, §8.10.6 案2'): 4 × 5 keys of アルテ改2's size (the
     * keyboard one row taller): X M K G ／ N W S Z ／ Y R T D ／ E P H B ／ A U I O, the
     * vowels along the bottom as on アルテ改2; H B P x keys of their own.
     */
    KANA_ARTE_ZIGZAG5,

    /**
     * The アルテ 10-key digits (design §6.5, Phase 3), reached by the S up flick. A kana
     * mode: the digits go into the composition (half-width, MozcAsIs).
     */
    KANA_ARTE_NUMBER,
    ALPHABET, ALPHABET_FLICK, SYMBOL_1, SYMBOL_2;

    /** The two alphabet keyboards (QWERTY and 12-key flick): direct input, shift applies. */
    val isAlphabet: Boolean get() = this == ALPHABET || this == ALPHABET_FLICK

    /** The kana keyboards: keys go through Mozc, and ⌫ / space edit the composition. */
    val isKana: Boolean
        get() = this == KANA_FLICK || this == KANA_QWERTY || this == KANA_ARTE || this == KANA_ARTE_KAI ||
            this == KANA_ARTE_ZIGZAG || this == KANA_ARTE_ZIGZAG5 || this == KANA_ARTE_NUMBER
}

object KeyboardLayouts {

    /**
     * The layout of [mode]. [functionKeyScale] is the 機能キーの幅 setting (1 = standard,
     * kept within [ArteLayout.MIN_FUNCTION_SCALE]..[ArteLayout.MAX_FUNCTION_SCALE]); it
     * scales the function key columns of the アルテ frames only ([functionKeyWeight]) and
     * leaves the flick, QWERTY, alphabet and symbol keyboards as they are.
     */
    fun forMode(
        mode: KeyboardMode, showSwitchKey: Boolean = true, functionKeyScale: Float = 1f,
    ): KeyboardLayout = when (mode) {
        KeyboardMode.KANA_FLICK -> kanaFlick(showSwitchKey)
        KeyboardMode.KANA_QWERTY -> kanaQwerty(showSwitchKey)
        KeyboardMode.KANA_ARTE -> kanaArte(showSwitchKey, functionKeyWeight(mode, functionKeyScale))
        KeyboardMode.KANA_ARTE_KAI -> kanaArteKai(showSwitchKey, functionKeyWeight(mode, functionKeyScale))
        KeyboardMode.KANA_ARTE_ZIGZAG -> kanaArteZigzag(showSwitchKey, functionKeyWeight(mode, functionKeyScale))
        KeyboardMode.KANA_ARTE_ZIGZAG5 -> kanaArteZigzag5(showSwitchKey, functionKeyWeight(mode, functionKeyScale))
        KeyboardMode.KANA_ARTE_NUMBER -> kanaArteNumber(showSwitchKey, functionKeyWeight(mode, functionKeyScale))
        KeyboardMode.ALPHABET -> alphabet
        KeyboardMode.ALPHABET_FLICK -> if (showSwitchKey) alphabetFlickWithSwitch else alphabetFlickNoSwitch
        KeyboardMode.SYMBOL_1 -> symbols1(showSwitchKey)
        KeyboardMode.SYMBOL_2 -> symbols2(showSwitchKey)
    }

    /** The layouts whose function key columns follow the 機能キーの幅 setting: the アルテ frames. */
    fun hasScalableFunctionKeys(mode: KeyboardMode): Boolean =
        mode == KeyboardMode.KANA_ARTE || mode == KeyboardMode.KANA_ARTE_KAI ||
            mode == KeyboardMode.KANA_ARTE_ZIGZAG || mode == KeyboardMode.KANA_ARTE_ZIGZAG5 ||
            mode == KeyboardMode.KANA_ARTE_NUMBER

    /**
     * The weight of each function key in the side columns of [mode] at the setting
     * [scale]: the standard weight (アルテ改2 and アルテ改3 [ArteLayout.ZIGZAG_FUNCTION_WEIGHT], アルテ,
     * アルテ改 and the 10-key 1) × the scale within its range. At scale 1 it is exactly the
     * standard weight. Layouts without such columns ([hasScalableFunctionKeys]) give 1
     * whatever the scale.
     */
    fun functionKeyWeight(mode: KeyboardMode, scale: Float): Float {
        if (!hasScalableFunctionKeys(mode)) return 1f
        val standard = if (mode == KeyboardMode.KANA_ARTE_ZIGZAG || mode == KeyboardMode.KANA_ARTE_ZIGZAG5) {
            ArteLayout.ZIGZAG_FUNCTION_WEIGHT
        } else {
            1f
        }
        val s = ArteLayout.functionScale(scale)
        return if (s == 1f) standard else standard * s
    }

    /**
     * The label a key or flick target shows: text keys are drawn in upper case while
     * shift is on, exactly as [KeyAction.Text] is committed then. Function keys and
     * the Mozc keys keep their labels; symbols and digits do not change.
     */
    fun casedLabel(label: String, action: KeyAction, shifted: Boolean): String =
        if (shifted && action is KeyAction.Text) label.uppercase() else label

    private fun fn(label: String, key: FunctionKey, weight: Float = 1f, repeatable: Boolean = false) =
        Key(label, KeyAction.Function(key), weight = weight, functional = true, repeatable = repeatable)

    /**
     * The long vowel key ー of アルテ改3's function column: a tap sends '-' to Mozc like
     * O's right flick (the QWERTY mobile romaji table makes it ー). Functional so it is
     * drawn like its column and stays outside the character area; not repeatable, and a
     * long press does nothing of its own (only function actions have one).
     */
    private fun longVowelKey(weight: Float) =
        Key(LABEL_LONG_VOWEL, KeyAction.MozcChar('-'.code), weight = weight, functional = true)

    /** The IME-switch slot: the real key, or an inert blank key that keeps the
     *  layout's geometry unchanged when the switch key is hidden. */
    private fun switchKeySlot(showSwitchKey: Boolean, weight: Float = 1f): Key =
        if (showSwitchKey) fn(LABEL_SWITCH_IME, FunctionKey.SWITCH_IME, weight = weight)
        else Key("", KeyAction.Function(FunctionKey.NONE), weight = weight, functional = true)

    private fun text(label: String, weight: Float = 1f) = Key(label, KeyAction.Text(label), weight = weight)

    private fun textRow(characters: String): List<Key> =
        characters.codePoints().toArray().map { text(String(Character.toChars(it))) }

    private fun mozc(label: String, code: Char, weight: Float = 1f) =
        Key(label, KeyAction.MozcChar(code.code), weight = weight)

    /**
     * A 12-key flick key. [codes] are the five key codes (center, left, up, right,
     * down) and [labels] the matching characters, exactly as defined by
     * src/data/preedit/flick-hiragana.tsv. A space in [labels] means "no flick".
     */
    private fun flick(labels: String, codes: String): Key {
        require(labels.length == 5 && codes.length == 5)
        val flicks = (1..4).map { i ->
            if (labels[i] == ' ') null
            else Flick(labels[i].toString(), KeyAction.MozcChar(codes[i].code))
        }
        val action = KeyAction.MozcChar(codes[0].code)
        return Key(
            labels[0].toString(), action, flicks,
            turnRoot = TurnTables.build(labels, action, flicks),
            turnRootWithoutNumbers = TurnTables.build(labels, action, flicks, numbers = false),
        )
    }

    /**
     * A 12-key direct-input key (the alphabet flick keyboard). [chars] are the five
     * characters center, left, up, right, down; a space means "no flick". Each one is
     * committed as is ([KeyAction.Text]), never through Mozc. No turn tree: this alone
     * keeps the turn flick and the trim flick off on such keys (design §7).
     */
    private fun textFlick(chars: String): Key {
        require(chars.length == 5)
        val flicks = (1..4).map { i ->
            if (chars[i] == ' ') null else Flick(chars[i].toString(), KeyAction.Text(chars[i].toString()))
        }
        return Key(chars[0].toString(), KeyAction.Text(chars[0].toString()), flicks)
    }

    /** A 12-key kana key, with its key codes looked up in [FlickCodes.KANA_KEYS]. */
    private fun kana(labels: String): Key = flick(labels, FlickCodes.KANA_KEYS.getValue(labels))

    const val LABEL_BACKSPACE = "⌫"
    const val LABEL_LONG_VOWEL = "ー"
    const val LABEL_ENTER = "⏎"
    const val LABEL_SPACE = "空白"
    const val LABEL_SWITCH_IME = "🌐"
    const val LABEL_SHIFT = "⇧"
    const val LABEL_SHIFT_LOCKED = "⇪"

    // ---- かな (12 キー・フリック) ---------------------------------------------
    private fun kanaFlick(showSwitchKey: Boolean) = KeyboardLayout(
        rowHeightDp = 54f,
        trim = TrimSpec(TurnTables.TRIM_ACTION, needsTurnFlick = true),
        rows = listOf(
            listOf(
                switchKeySlot(showSwitchKey),
                kana("あいうえお"),
                kana("かきくけこ"),
                kana("さしすせそ"),
                fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, repeatable = true),
            ),
            listOf(
                fn("←", FunctionKey.LEFT, repeatable = true),
                kana("たちつてと"),
                kana("なにぬねの"),
                kana("はひふへほ"),
                fn("→", FunctionKey.RIGHT, repeatable = true),
            ),
            listOf(
                fn("記号", FunctionKey.MODE_SYMBOL),
                kana("まみむめも"),
                kana("や(ゆ)よ"),
                kana("らりるれろ"),
                fn(LABEL_SPACE, FunctionKey.SPACE),
            ),
            listOf(
                fn("ABC", FunctionKey.MODE_ALPHABET),
                Key("小゛゜", KeyAction.MozcChar('*'.code)),
                kana("わをんー〜"),
                kana("、。？！…"),
                fn(LABEL_ENTER, FunctionKey.ENTER),
            ),
        ),
    )

    // ---- かな (アルテローマ字) -------------------------------------------------
    // The function key columns of the kana flick keyboard (same shape and height, so
    // switching to ABC / 記号 and back keeps the keyboard height) around the アルテ
    // 12-key area (ArteLayout.KEYS, design §2.1).
    private fun kanaArte(showSwitchKey: Boolean, functionWeight: Float): KeyboardLayout =
        arteFrame(ArteLayout.KEYS, showSwitchKey, TrimSpec(ArteLayout.TRIM_ACTION, needsTurnFlick = false), functionWeight)

    // ---- かな (アルテローマ字改) -----------------------------------------------
    // The same frame around ArteLayout.KAI_KEYS (design new-layout §3.1 A0, §9).
    private fun kanaArteKai(showSwitchKey: Boolean, functionWeight: Float): KeyboardLayout =
        arteFrame(ArteLayout.KAI_KEYS, showSwitchKey, TrimSpec(ArteLayout.TRIM_ACTION, needsTurnFlick = false), functionWeight)

    // ---- かな (アルテローマ字改2) ----------------------------------------------
    // The same frame around ArteLayout.ZIGZAG_KEYS (design new-layout §8.7): four keys of
    // weight 0.75 per row where アルテ has three of weight 1, and slimmer function key
    // columns (ArteLayout.ZIGZAG_FUNCTION_WEIGHT at the standard 機能キーの幅) so the main
    // keys get wider. The height stays as it is, and the side dock narrows all alike.
    private fun kanaArteZigzag(showSwitchKey: Boolean, functionWeight: Float): KeyboardLayout =
        arteFrame(
            ArteLayout.ZIGZAG_KEYS, showSwitchKey, TrimSpec(ArteLayout.TRIM_ACTION, needsTurnFlick = false),
            functionWeight,
        )

    // ---- かな (アルテローマ字改3) ----------------------------------------------
    // ArteLayout.ZIGZAG5_KEYS (design new-layout §8.9, §8.10.6): 4 × 5 keys with アルテ改2's key
    // and function key weights. The rows keep their 54 dp, so the keyboard is one row
    // (54 dp) taller than アルテ改2 (KeyboardView measures rows × row height) and the keys
    // keep their size; the side dock narrows the width only, as on アルテ改2. The function
    // columns stay as on アルテ改2 counted from the bottom (←/→, 記号/空白, ABC/⏎ by the
    // thumb), 🌐 stays in the top left corner, and the new row between them gets the
    // 10-key (123, also D → up) on the left. On the right ⌫ is in the top right corner
    // (owner's decision: delete on top, as with a hardware Backspace) and the second row,
    // a second ⌫ until 2026-12-31, is the long vowel key ー: the same '-' as O's right
    // flick, through the romaji table (ー in the composition). It is drawn and placed as a
    // function key so the character area (trim flick, strokes) stays the 4 × 5 keys.
    private fun kanaArteZigzag5(showSwitchKey: Boolean, functionWeight: Float): KeyboardLayout {
        val k = ArteLayout.ZIGZAG5_KEYS
        val w = functionWeight
        return KeyboardLayout(
            rowHeightDp = 54f,
            trim = TrimSpec(ArteLayout.TRIM_ACTION, needsTurnFlick = false),
            rows = listOf(
                listOf(switchKeySlot(showSwitchKey, w)) + k[0] +
                    fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = w, repeatable = true),
                listOf(fn(ArteLayout.NUMBER_SWITCH_LABEL, FunctionKey.MODE_ARTE_NUMBER, weight = w)) + k[1] +
                    longVowelKey(w),
                listOf(fn("←", FunctionKey.LEFT, weight = w, repeatable = true)) + k[2] +
                    fn("→", FunctionKey.RIGHT, weight = w, repeatable = true),
                listOf(fn("記号", FunctionKey.MODE_SYMBOL, weight = w)) + k[3] + fn(LABEL_SPACE, FunctionKey.SPACE, weight = w),
                listOf(fn("ABC", FunctionKey.MODE_ALPHABET, weight = w)) + k[4] + fn(LABEL_ENTER, FunctionKey.ENTER, weight = w),
            ),
        )
    }

    // ---- かな (アルテ・テンキー) ------------------------------------------------
    // The same function key columns around the phone-order digits (ArteLayout.NUMBER_KEYS,
    // design §6.5). No trim flick: "っ" has no use among digits, and the digits' own
    // flicks (up / down = back to アルテ) stay plain flicks.
    private fun kanaArteNumber(showSwitchKey: Boolean, functionWeight: Float): KeyboardLayout =
        arteFrame(ArteLayout.NUMBER_KEYS, showSwitchKey, trim = null, functionWeight = functionWeight)

    private fun arteFrame(
        k: List<List<Key>>, showSwitchKey: Boolean, trim: TrimSpec?, functionWeight: Float,
    ): KeyboardLayout {
        val w = functionWeight
        return KeyboardLayout(
            rowHeightDp = 54f,
            trim = trim,
            rows = listOf(
                listOf(switchKeySlot(showSwitchKey, w)) + k[0] +
                    fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = w, repeatable = true),
                listOf(fn("←", FunctionKey.LEFT, weight = w, repeatable = true)) + k[1] +
                    fn("→", FunctionKey.RIGHT, weight = w, repeatable = true),
                listOf(fn("記号", FunctionKey.MODE_SYMBOL, weight = w)) + k[2] + fn(LABEL_SPACE, FunctionKey.SPACE, weight = w),
                listOf(fn("ABC", FunctionKey.MODE_ALPHABET, weight = w)) + k[3] + fn(LABEL_ENTER, FunctionKey.ENTER, weight = w),
            ),
        )
    }

    // ---- かな (QWERTY ローマ字) -----------------------------------------------
    private fun kanaQwerty(showSwitchKey: Boolean) = KeyboardLayout(
        rowHeightDp = 48f,
        rows = listOf(
            "qwertyuiop".map { mozc(it.toString(), it) },
            "asdfghjkl".map { mozc(it.toString(), it) } + mozc("ー", '-'),
            listOf(fn("ABC", FunctionKey.MODE_ALPHABET, weight = 1.5f)) +
                "zxcvbnm".map { mozc(it.toString(), it) } +
                fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = 1.5f, repeatable = true),
            listOf(
                fn("記号", FunctionKey.MODE_SYMBOL, weight = 1.3f),
                switchKeySlot(showSwitchKey),
                mozc("、", ','),
                fn(LABEL_SPACE, FunctionKey.SPACE, weight = 2.7f),
                mozc("。", '.'),
                fn("←", FunctionKey.LEFT, repeatable = true),
                fn("→", FunctionKey.RIGHT, repeatable = true),
                fn(LABEL_ENTER, FunctionKey.ENTER, weight = 1.5f),
            ),
        ),
    )

    // ---- 英字 (直接入力) -------------------------------------------------------
    private val alphabet = KeyboardLayout(
        rowHeightDp = 48f,
        rows = listOf(
            textRow("qwertyuiop"),
            textRow("asdfghjkl"),
            listOf(fn(LABEL_SHIFT, FunctionKey.SHIFT, weight = 1.5f)) +
                textRow("zxcvbnm") +
                fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = 1.5f, repeatable = true),
            listOf(
                fn("あ", FunctionKey.MODE_KANA, weight = 1.3f),
                fn("記号", FunctionKey.MODE_SYMBOL, weight = 1.3f),
                text(","),
                fn("space", FunctionKey.SPACE, weight = 3.4f),
                text("."),
                fn(LABEL_ENTER, FunctionKey.ENTER, weight = 1.5f),
            ),
        ),
    )

    // ---- 英字 (12 キー・フリック、直接入力) ----------------------------------------
    // Same shape as the kana flick keyboard (5 × 4, 54 dp), so switching between them
    // keeps the keyboard height. Letters follow the phone keypad (か = abc … ら = wxyz),
    // the down flick is the digit of the position (あ = 1 … ら = 9, わ = 0).

    /** The five characters (center, left, up, right, down) of each alphabet flick key, by row. */
    val ALPHABET_FLICK_KEYS: List<List<String>> = listOf(
        listOf("@-_/1", "abc 2", "def 3"),
        listOf("ghi 4", "jkl 5", "mno 6"),
        listOf("pqrs7", "tuv 8", "wxyz9"),
        listOf("'\"()0", ".,?!:"),
    )

    private fun alphabetFlick(showSwitchKey: Boolean): KeyboardLayout {
        val k = ALPHABET_FLICK_KEYS.map { row -> row.map(::textFlick) }
        return KeyboardLayout(
            rowHeightDp = 54f,
            rows = listOf(
                listOf(
                    switchKeySlot(showSwitchKey),
                    k[0][0], k[0][1], k[0][2],
                    fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, repeatable = true),
                ),
                listOf(
                    fn("←", FunctionKey.LEFT, repeatable = true),
                    k[1][0], k[1][1], k[1][2],
                    fn("→", FunctionKey.RIGHT, repeatable = true),
                ),
                listOf(
                    fn("記号", FunctionKey.MODE_SYMBOL),
                    k[2][0], k[2][1], k[2][2],
                    fn("space", FunctionKey.SPACE),
                ),
                listOf(
                    fn("あ", FunctionKey.MODE_KANA),
                    fn(LABEL_SHIFT, FunctionKey.SHIFT),
                    k[3][0], k[3][1],
                    fn(LABEL_ENTER, FunctionKey.ENTER),
                ),
            ),
        )
    }

    // Built once: the view skips setLayout() for the same instance, so a shift change
    // (which calls setLayout again) does not cancel a touch in progress.
    private val alphabetFlickWithSwitch = alphabetFlick(showSwitchKey = true)
    private val alphabetFlickNoSwitch = alphabetFlick(showSwitchKey = false)

    // ---- 数字・記号 (直接入力) --------------------------------------------------
    private fun symbolBottomRow(showSwitchKey: Boolean) = listOf(
        fn("あ", FunctionKey.MODE_KANA, weight = 1.3f),
        fn("ABC", FunctionKey.MODE_ALPHABET, weight = 1.3f),
        switchKeySlot(showSwitchKey),
        fn("space", FunctionKey.SPACE, weight = 2.4f),
        fn("←", FunctionKey.LEFT, repeatable = true),
        fn("→", FunctionKey.RIGHT, repeatable = true),
        fn(LABEL_ENTER, FunctionKey.ENTER, weight = 1.5f),
    )

    private fun symbols1(showSwitchKey: Boolean) = KeyboardLayout(
        rowHeightDp = 48f,
        rows = listOf(
            textRow("1234567890"),
            textRow("-/:;()¥&@\""),
            listOf(fn("2/2", FunctionKey.SYMBOL_PAGE, weight = 1.5f)) +
                textRow(".,?!'、。") +
                fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = 1.5f, repeatable = true),
            symbolBottomRow(showSwitchKey),
        ),
    )

    private fun symbols2(showSwitchKey: Boolean) = KeyboardLayout(
        rowHeightDp = 48f,
        rows = listOf(
            textRow("[]{}#%^*+="),
            textRow("_\\|~<>€$£・"),
            listOf(fn("1/2", FunctionKey.SYMBOL_PAGE, weight = 1.5f)) +
                textRow("「」ー〜…＠※") +
                fn(LABEL_BACKSPACE, FunctionKey.BACKSPACE, weight = 1.5f, repeatable = true),
            symbolBottomRow(showSwitchKey),
        ),
    )
}
