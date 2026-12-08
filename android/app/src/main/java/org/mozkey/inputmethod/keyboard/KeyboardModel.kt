package org.mozkey.inputmethod.keyboard

/** Keys that are handled by the IME service rather than typed as text. */
enum class FunctionKey {
    BACKSPACE, ENTER, SPACE, LEFT, RIGHT,
    MODE_KANA, MODE_ALPHABET, MODE_SYMBOL,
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

/** One flick target of a key. */
class Flick(val label: String, val action: KeyAction)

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
) {
    val hasFlicks: Boolean get() = flicks.any { it != null }

    companion object {
        const val LEFT = 0
        const val UP = 1
        const val RIGHT = 2
        const val DOWN = 3
    }
}

class KeyboardLayout(val rows: List<List<Key>>, val rowHeightDp: Float)

enum class KeyboardMode { KANA_FLICK, KANA_QWERTY, ALPHABET, SYMBOL_1, SYMBOL_2 }

object KeyboardLayouts {

    fun forMode(mode: KeyboardMode, showSwitchKey: Boolean = true): KeyboardLayout = when (mode) {
        KeyboardMode.KANA_FLICK -> kanaFlick(showSwitchKey)
        KeyboardMode.KANA_QWERTY -> kanaQwerty(showSwitchKey)
        KeyboardMode.ALPHABET -> alphabet
        KeyboardMode.SYMBOL_1 -> symbols1(showSwitchKey)
        KeyboardMode.SYMBOL_2 -> symbols2(showSwitchKey)
    }

    private fun fn(label: String, key: FunctionKey, weight: Float = 1f, repeatable: Boolean = false) =
        Key(label, KeyAction.Function(key), weight = weight, functional = true, repeatable = repeatable)

    /** The IME-switch slot: the real key, or an inert blank key that keeps the
     *  layout's geometry unchanged when the switch key is hidden. */
    private fun switchKeySlot(showSwitchKey: Boolean): Key =
        if (showSwitchKey) fn(LABEL_SWITCH_IME, FunctionKey.SWITCH_IME)
        else Key("", KeyAction.Function(FunctionKey.NONE), functional = true)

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

    /** A 12-key kana key, with its key codes looked up in [FlickCodes.KANA_KEYS]. */
    private fun kana(labels: String): Key = flick(labels, FlickCodes.KANA_KEYS.getValue(labels))

    const val LABEL_BACKSPACE = "⌫"
    const val LABEL_ENTER = "⏎"
    const val LABEL_SPACE = "空白"
    const val LABEL_SWITCH_IME = "🌐"
    const val LABEL_SHIFT = "⇧"

    // ---- かな (12 キー・フリック) ---------------------------------------------
    private fun kanaFlick(showSwitchKey: Boolean) = KeyboardLayout(
        rowHeightDp = 54f,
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
