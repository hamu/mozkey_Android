package org.mozkey.inputmethod.keyboard

/** The role of a key in the アルテ 12-key area (design §2.1). */
enum class ArteRole {
    /** K H S T N R: begins a stroke (consonant → vowel). */
    CONSONANT,

    /** Y: begins a stroke like a consonant (Y → A = や), and is a target after one (K → Y = ky). */
    Y,

    /**
     * A I U E O: the targets of strokes. Tap / flick, and a stroke only from a flick
     * consonant (A: c X, I: Q, U: v; design §16).
     */
    VOWEL,
}

/**
 * The アルテローマ字 12-key area (design §2). Every key sends lower-case romaji to
 * Mozc's QWERTY mobile table (`MozcChar` / `MozcSequence`); the labels follow the
 * original (upper case, with a few lower-case flick letters). The symbols the table
 * has no row for (！？（）〜) are sent as full-width text with `MozcAsIs`
 * (owner's decision 7).
 *
 * ```
 *   A (左 c・上 X)            K (上 F・右 G)   H (上 P・右 B)
 *   Y (左 L)                  S (右 z・上 123) T (右 D)
 *   I (左 Q)                  N (右 M)         R (上 J・右 W)
 *   U (左 v・右 。・下 〜)    E (左 ！・右 、・下 （)   O (左 ？・右 ー・下 ）)
 * ```
 *
 * S's up flick (toward K) switches to the 10-key digits ([NUMBER_KEYS], design §6.5,
 * decision 9). [StrokeEngine] decides it on release, after the strokes.
 */
object ArteLayout {

    private fun letter(label: String, code: Char) = Flick(label, KeyAction.MozcChar(code.code))

    private fun asIs(text: String) = Flick(text, KeyAction.MozcAsIs(text))

    private fun key(
        label: String, code: Char, role: ArteRole,
        left: Flick? = null, up: Flick? = null, right: Flick? = null, down: Flick? = null,
        entry: Boolean = false, weight: Float = 1f,
    ) = Key(label, KeyAction.MozcChar(code.code), listOf(left, up, right, down), weight = weight, arte = role, arteEntry = entry)

    /**
     * The horizontal flicks between the bottom-row vowels, keyed by (from, to) vowel:
     * U → E = 。, E → U = ！, E → O = 、, O → E = ？ (the exceptions of the original's
     * vowel pairs). Owner's decision 3: they apply only when the touch starts on the
     * vowel key (a plain flick, which is all Phase 1 has). After a consonant the same
     * moves are ordinary vowel pairs (くえ・けう・けお・こえ) unless
     * [PUNCTUATION_PAIRS_AFTER_CONSONANT] is switched, so the rule is data, not code
     * (the Phase 2 swipe reads it through [isVowelPairAfterConsonant]).
     */
    val VOWEL_PAIR_PUNCTUATION: Map<Pair<Char, Char>, Flick> = mapOf(
        ('u' to 'e') to letter("。", '.'),
        ('e' to 'u') to asIs("！"),
        ('e' to 'o') to letter("、", ','),
        ('o' to 'e') to asIs("？"),
    )

    /** See [VOWEL_PAIR_PUNCTUATION]. False = after a consonant they are vowel pairs (decision 3). */
    const val PUNCTUATION_PAIRS_AFTER_CONSONANT = false

    /**
     * Whether the swipe may go on from vowel [from] to vowel [to] after a consonant
     * (K → E → O = けお). True for every pair while [PUNCTUATION_PAIRS_AFTER_CONSONANT]
     * is false (decision 3). Switched on, the pairs of [VOWEL_PAIR_PUNCTUATION] end the
     * swipe at [from] instead (sending the punctuation within the same stroke would
     * need an action of several kinds, e.g. "ke" + MozcAsIs("！"); not done while the
     * flag is off).
     */
    fun isVowelPairAfterConsonant(from: Char, to: Char): Boolean =
        !(PUNCTUATION_PAIRS_AFTER_CONSONANT && (from to to) in VOWEL_PAIR_PUNCTUATION)

    private fun pair(from: Char, to: Char): Flick = VOWEL_PAIR_PUNCTUATION.getValue(from to to)

    /**
     * The trim flick's "っ" on アルテ (design §6.4, Phase 3): the QWERTY mobile table has
     * "xtu" → っ. [TurnTables.TRIM_ACTION] is in the flick table's key codes and would
     * not make "っ" in this table.
     */
    val TRIM_ACTION: KeyAction = StrokeEngine.actionFor("xtu")

    /** The label of the S up flick (the 10-key digits) and of the result while it is pending. */
    const val NUMBER_SWITCH_LABEL = "123"

    /**
     * S → up / S → K: the 10-key digits (design §6.5). Not a letter, so [cell] gives it
     * to the stroke cell as [StrokeEngine.Cell.upSwitch], never as a latched consonant.
     */
    private val NUMBER_SWITCH = Flick(NUMBER_SWITCH_LABEL, KeyAction.Function(FunctionKey.MODE_ARTE_NUMBER))

    /** Up / down on any 10-key key: back to アルテ (the kana keyboard, design §6.5). No idle hint. */
    private val BACK_TO_KANA = Flick("あ", KeyAction.Function(FunctionKey.MODE_KANA), hint = false)

    /**
     * A 10-key key: [center] and the side flicks typed into the composition as is,
     * half-width (MozcAsIs, like the turn flick digits), up / down back to アルテ.
     */
    private fun numberKey(center: String, left: String? = null, right: String? = null) = Key(
        center, KeyAction.MozcAsIs(center),
        listOf(left?.let(::asIs), BACK_TO_KANA, right?.let(::asIs), BACK_TO_KANA),
    )

    /**
     * The アルテ 10-key digits (design §6.5, decision 9), phone order. The bottom corners
     * are the symbols numbers are written with (the design left them open; recommended
     * set, design §15): ". (← , → -)" for 3.14 / 1,000 / -5 and
     * "/ (← : → %)" for 12/18 / 10:30 / 50%.
     *
     * ```
     *   1        2   3
     *   4        5   6
     *   7        8   9
     *   . (, -)  0   / (: %)        every key: up / down = back to アルテ
     * ```
     */
    val NUMBER_KEYS: List<List<Key>> = listOf(
        listOf(numberKey("1"), numberKey("2"), numberKey("3")),
        listOf(numberKey("4"), numberKey("5"), numberKey("6")),
        listOf(numberKey("7"), numberKey("8"), numberKey("9")),
        listOf(numberKey(".", left = ",", right = "-"), numberKey("0"), numberKey("/", left = ":", right = "%")),
    )

    /** The 12 keys by row (4 rows × 3), left to right. */
    val KEYS: List<List<Key>> = listOf(
        listOf(
            key("A", 'a', ArteRole.VOWEL, left = letter("c", 'c'), up = letter("X", 'x')),
            key("K", 'k', ArteRole.CONSONANT, up = letter("F", 'f'), right = letter("G", 'g')),
            key("H", 'h', ArteRole.CONSONANT, up = letter("P", 'p'), right = letter("B", 'b')),
        ),
        listOf(
            key("Y", 'y', ArteRole.Y, left = letter("L", 'l')),
            key("S", 's', ArteRole.CONSONANT, up = NUMBER_SWITCH, right = letter("z", 'z')),
            key("T", 't', ArteRole.CONSONANT, right = letter("D", 'd')),
        ),
        listOf(
            key("I", 'i', ArteRole.VOWEL, left = letter("Q", 'q')),
            key("N", 'n', ArteRole.CONSONANT, right = letter("M", 'm')),
            key("R", 'r', ArteRole.CONSONANT, up = letter("J", 'j'), right = letter("W", 'w')),
        ),
        listOf(
            key("U", 'u', ArteRole.VOWEL, left = letter("v", 'v'), right = pair('u', 'e'), down = asIs("〜")),
            key("E", 'e', ArteRole.VOWEL, left = pair('e', 'u'), right = pair('e', 'o'), down = asIs("（")),
            key("O", 'o', ArteRole.VOWEL, left = pair('o', 'e'), right = letter("ー", '-'), down = asIs("）")),
        ),
    )

    /**
     * アルテローマ字改 (design new-layout §3.1 A0, §5.1 "D-A0", improved by §9 "E＋R＋F＋TN",
     * the owner's choice of 2027-01-01): アルテ's keys but T and N swapped, with the flicks
     * moved so that no loop (W3) is needed in a word:
     *
     * ```
     *   A (左 F・上 X)            K (上 G)              H (上 P・右 B)
     *   Y (左 Z)                  S (右 z・上 123)      N (右 D)
     *   I (左 M)                  T (右 d)              R (上 J・右 W)
     *   U (左 v・右 。・下 〜)    E (左 ！・右 、・下 （)   O (左 ？・右 ー・下 ）)
     * ```
     *
     * G is K's up flick and F A's left (out of the 12 keys: spills in a word); Z is Y's
     * left and M I's left (spills). N is on the right end of the second row (§9.2 s_TN: N
     * is no longer crossed straight between the vowels, となり・てんき・せんせい) and keeps D
     * on its right, where T had it: だ行 is the same finger move as before (out of the
     * second row's right key to the right). T is in the middle of the third row with d on
     * its right, and S keeps z: both inward, for the first letter's latch (lower case:
     * the same letter in two places). L, Q, c and K's F are gone (no word is spelt with
     * L Q c; ぁ ぃ … stay on A → up = X; F has its spill on A).
     *
     * S T N R are registered on entering their core like Y ([Key.arteEntry], design §4.1
     * D, §9.2 E): the word strokes keep one crossed at a shallow angle (だろう, あそこ,
     * ほしゅう), and drop one crossed straight. K and H, on the outer row, are corners only.
     */
    val KAI_KEYS: List<List<Key>> = listOf(
        listOf(
            key("A", 'a', ArteRole.VOWEL, left = letter("F", 'f'), up = letter("X", 'x')),
            key("K", 'k', ArteRole.CONSONANT, up = letter("G", 'g')),
            key("H", 'h', ArteRole.CONSONANT, up = letter("P", 'p'), right = letter("B", 'b')),
        ),
        listOf(
            key("Y", 'y', ArteRole.Y, left = letter("Z", 'z')),
            key("S", 's', ArteRole.CONSONANT, up = NUMBER_SWITCH, right = letter("z", 'z'), entry = true),
            key("N", 'n', ArteRole.CONSONANT, right = letter("D", 'd'), entry = true),
        ),
        listOf(
            key("I", 'i', ArteRole.VOWEL, left = letter("M", 'm')),
            key("T", 't', ArteRole.CONSONANT, right = letter("d", 'd'), entry = true),
            key("R", 'r', ArteRole.CONSONANT, up = letter("J", 'j'), right = letter("W", 'w'), entry = true),
        ),
        KEYS[3],
    )

    /**
     * アルテ改: the flick consonants of vowel keys that are consonants of a word (I → left
     * = M, A → left = F), not a small kana after the vowel as X v are (かぁ): spilled out of
     * the 12 keys in a word stroke they replace the vowel the corner registered (はま = H →
     * A → I, out left, → A; そふぁ = S → O → A, out left, → A), as on a consonant key —
     * unless the finger rested on the vowel first: then the vowel stays (きも = K → I, a
     * short rest, out left, → O; design new-layout §9.2 rule R) ([WordStrokeEngine]).
     */
    const val KAI_VOWEL_KEY_CONSONANTS = "mf"

    /**
     * The key weight of アルテ改2's 4 × 4 keys: four of them take the width of アルテ's
     * three (weight 1; design new-layout §8.3).
     */
    const val ZIGZAG_KEY_WEIGHT = 0.75f

    /**
     * The weight of アルテ改2's function key columns (アルテ's are 1). The owner asked for
     * wider main keys (2026-12-28): the function keys give up a little of their width, so a
     * row weighs 0.8 + 4 × 0.75 + 0.8 = 4.6 instead of 5 and the 4 × 4 keys grow by 5 / 4.6
     * (+8.7 %). On a 350 dp row the keys go 52.5 → 57.1 dp and the function keys
     * 70 → 60.9 dp; side-docked (210 dp) 31.5 → 34.2 dp and 42 → 36.5 dp. The function keys
     * stay a little wider than the main keys. Only アルテ改2: アルテ, アルテ改 and the 10-key
     * keep weight 1. Both are the standard of the 機能キーの幅 setting ([functionScale]).
     */
    const val ZIGZAG_FUNCTION_WEIGHT = 0.8f

    /**
     * 機能キーの幅 (setting, 2026-12-28): the function key columns of アルテ, アルテ改,
     * アルテ改2 and the 10-key weigh their standard weight (1, アルテ改2 [ZIGZAG_FUNCTION_WEIGHT])
     * × a scale from [MIN_FUNCTION_SCALE] to [MAX_FUNCTION_SCALE]; 1 keeps the standard.
     * The range keeps the main keys wide: on a 350 dp row at the widest scale they lose
     * under 4 % (アルテ 70 → 67.3 dp, アルテ改2 57.1 → 55.1 dp), and side-docked (210 dp)
     * at the narrowest the function keys are still 28.5 dp (アルテ改2).
     */
    const val MIN_FUNCTION_SCALE = 0.7f
    const val MAX_FUNCTION_SCALE = 1.1f

    /** [scale] within [MIN_FUNCTION_SCALE]..[MAX_FUNCTION_SCALE] (anything not a number reads as 1). */
    fun functionScale(scale: Float): Float =
        if (scale.isNaN()) 1f else scale.coerceIn(MIN_FUNCTION_SCALE, MAX_FUNCTION_SCALE)

    private fun zigzag(
        label: String, code: Char, role: ArteRole,
        left: Flick? = null, up: Flick? = null, right: Flick? = null, down: Flick? = null,
    ) = key(label, code, role, left, up, right, down, weight = ZIGZAG_KEY_WEIGHT)

    /**
     * アルテ改2 (design new-layout §8.7 "g44p2", §8.8): 4 columns × 4 rows, the vowels
     * A U I O along the bottom and E just above A, the consonants on the three rows above,
     * so a word stroke zigzags (consonant → vowel always down, vowel → consonant always
     * up; corners near 90°, far from the 45° threshold, and N on the top row is never
     * crossed straight). G Z M are keys of their own:
     *
     * ```
     *   M (左 V・上 P)   N            K (上 H)      D (右 B)
     *   Y (左 F)         T            R             S (上 123)
     *   E (左 〜・右 F)  G            Z             W
     *   A (左 X・下 ？)  U (下 、)     I (下 。)     O (右 ー・下 ！)
     * ```
     *
     * P V H B x ー and Y's F face the outside of the keys (a spill in a word, W2); E's F is
     * its inward flick (toward G: a loop in a word, W3, the only one). F is in both places
     * (the owner could not type it with the loop alone, 2026-12-30): Y → left, empty
     * before, a spill as Y → left is on アルテ (L) and アルテ改 (Z); the loop stays. Y
     * keeps its stroke role (K → Y = ky, Y → A = や). The vowel keys' other
     * flicks point down out of the keys (or left from E), so no flick of a vowel key
     * points at another vowel and a word may start A → U, U → I … ; （ ） are on the
     * symbol keyboard. S's up flick (toward D) is the 10-key, as on アルテ. N is no
     * entry key (design §8.6: N is never crossed straight here, so no D rule).
     */
    val ZIGZAG_KEYS: List<List<Key>> = listOf(
        listOf(
            zigzag("M", 'm', ArteRole.CONSONANT, left = letter("V", 'v'), up = letter("P", 'p')),
            zigzag("N", 'n', ArteRole.CONSONANT),
            zigzag("K", 'k', ArteRole.CONSONANT, up = letter("H", 'h')),
            zigzag("D", 'd', ArteRole.CONSONANT, right = letter("B", 'b')),
        ),
        listOf(
            zigzag("Y", 'y', ArteRole.Y, left = letter("F", 'f')),
            zigzag("T", 't', ArteRole.CONSONANT),
            zigzag("R", 'r', ArteRole.CONSONANT),
            zigzag("S", 's', ArteRole.CONSONANT, up = NUMBER_SWITCH),
        ),
        listOf(
            zigzag("E", 'e', ArteRole.VOWEL, left = asIs("〜"), right = letter("F", 'f')),
            zigzag("G", 'g', ArteRole.CONSONANT),
            zigzag("Z", 'z', ArteRole.CONSONANT),
            zigzag("W", 'w', ArteRole.CONSONANT),
        ),
        listOf(
            zigzag("A", 'a', ArteRole.VOWEL, left = letter("X", 'x'), down = asIs("？")),
            zigzag("U", 'u', ArteRole.VOWEL, down = letter("、", ',')),
            zigzag("I", 'i', ArteRole.VOWEL, down = letter("。", '.')),
            zigzag("O", 'o', ArteRole.VOWEL, right = letter("ー", '-'), down = asIs("！")),
        ),
    )

    /**
     * アルテ改3 (design new-layout §8.9, §8.10; 案2' of §8.10.6, the owner's choice of
     * 2026-12-30): 4 columns × 5 rows of アルテ改2's key size (the keyboard one row, 54 dp,
     * taller than アルテ改2), laid out to be easy to remember:
     *
     * ```
     *   X (左 V)         M            K             G
     *   N                W            S             Z
     *   Y (左 F)         R            T             D (上 123)
     *   E (左 〜・右 F)  P            H             B
     *   A (左 X・下 ？)  U (下 、)     I (下 。)     O (右 ー・下 ！)
     * ```
     *
     * The right two columns are か・さ・た・は from the top with the voiced consonant to
     * the right (K G, S Z, T D, H B); P H B (ぱ・は・ば) share the fourth row; W is to the
     * right of N (わ・を・ん), R to the right of Y (や・ら), M to the right of X. The vowels
     * stay along the bottom and E above A, so a word still zigzags (consonant → vowel
     * down, vowel → consonant up). N stays on the left end of the second row with x
     * above it (a corner for ん + consonant, design §8.10.3); with K S T Z D in the right
     * two columns ん + か行・ざ行 bend deeper (かんじ). The simulation reads 0.08 points
     * fewer words (frequency weighted) than XPHB／NMKD but more words by count (§8.10.6).
     * Weak spots: A → E → R runs almost straight up and E drops (かんがえる, かえれば: a
     * short rest on E makes it sure), R → Y → A (そりゃ), and P on the fourth row after
     * N (さんぽ, えんぴつ: a short rest on P). Flicks: V on X's left (a spill out of the
     * top-left corner), F on Y's left (a spill) and E's right (a loop in a word), x on
     * A's left, ー on O's right, and D's up flick is the 10-key (as S's on アルテ改2; the
     * 123 key on the left does the same). No D rule (N is a corner).
     */
    val ZIGZAG5_KEYS: List<List<Key>> = listOf(
        listOf(
            zigzag("X", 'x', ArteRole.CONSONANT, left = letter("V", 'v')),
            zigzag("M", 'm', ArteRole.CONSONANT),
            zigzag("K", 'k', ArteRole.CONSONANT),
            zigzag("G", 'g', ArteRole.CONSONANT),
        ),
        listOf(
            zigzag("N", 'n', ArteRole.CONSONANT),
            zigzag("W", 'w', ArteRole.CONSONANT),
            zigzag("S", 's', ArteRole.CONSONANT),
            zigzag("Z", 'z', ArteRole.CONSONANT),
        ),
        listOf(
            zigzag("Y", 'y', ArteRole.Y, left = letter("F", 'f')),
            zigzag("R", 'r', ArteRole.CONSONANT),
            zigzag("T", 't', ArteRole.CONSONANT),
            zigzag("D", 'd', ArteRole.CONSONANT, up = NUMBER_SWITCH),
        ),
        listOf(
            zigzag("E", 'e', ArteRole.VOWEL, left = asIs("〜"), right = letter("F", 'f')),
            zigzag("P", 'p', ArteRole.CONSONANT),
            zigzag("H", 'h', ArteRole.CONSONANT),
            zigzag("B", 'b', ArteRole.CONSONANT),
        ),
        ZIGZAG_KEYS[3],
    )

    /**
     * Flick consonants after which Y is not a target: the QWERTY mobile table has no
     * "qy…" row at all (Q → Y → A would enter "qや"). x l c v have their rows
     * (xya = ゃ, lya = ゃ, cya = ちゃ, vya = ゔゃ).
     */
    const val CONSONANTS_WITHOUT_Y = "q"

    /**
     * The [StrokeEngine] cell of an アルテ key placed at [area], or null for any other
     * key. The flick consonants are the letter flicks of every key: those of the
     * consonant keys (F G P B z D M J W), Y's L, and the vowel keys' c X Q v; all of
     * them go on to a vowel (design §16: decision 6 revised on the owner's request of
     * 2026-12-18, for la / xa = ぁ). A vowel key's other flicks (。、！？ー〜（）)
     * become the cell's [StrokeEngine.Cell.plain] flicks. A function flick of a
     * consonant key (S up = the 10-key) becomes the cell's [StrokeEngine.Cell.upSwitch].
     */
    fun cell(key: Key, area: TrimTracker.Area): StrokeEngine.Cell? {
        val role = key.arte ?: return null
        val letter = (key.action as? KeyAction.MozcChar)?.code?.toChar() ?: return null
        val flicks = (Key.LEFT..Key.DOWN).map { i ->
            (key.flicks.getOrNull(i)?.action as? KeyAction.MozcChar)?.code?.toChar()?.takeIf { it in 'a'..'z' }
        }
        val plain = if (role == ArteRole.VOWEL) {
            (Key.LEFT..Key.DOWN).map { i -> if (flicks[i] == null) key.flicks.getOrNull(i)?.action else null }
        } else {
            listOf(null, null, null, null)
        }
        val upSwitch = if (role == ArteRole.CONSONANT) key.flicks.getOrNull(Key.UP)?.action as? KeyAction.Function else null
        return StrokeEngine.Cell(
            area, role, letter, flicks, flicksStroke = true, upSwitch = upSwitch, plain = plain,
            entryRegisters = key.arteEntry,
        )
    }

    /** Whether a touch on [cell] is followed by [StrokeEngine]: consonant keys, Y, and vowel keys with a flick consonant (A I U). */
    fun strokes(cell: StrokeEngine.Cell): Boolean =
        cell.role != ArteRole.VOWEL || cell.flicks.any { it != null }
}
