package org.mozkey.inputmethod.keyboard

/**
 * Kana ⇄ key codes of the 12-key romaji table (src/data/preedit/flick-hiragana.tsv).
 *
 * Every plain kana is one key code; voiced, semi-voiced and small kana are the
 * plain kana followed by a modifier code that the table already defines
 * ([DAKUTEN], [HANDAKUTEN], [SMALL]). So any kana string can be typed as a key
 * code sequence without touching the table.
 */
object FlickCodes {

    /**
     * The 12-key kana keys: characters (center, left, up, right, down) → their key
     * codes, exactly as defined by flick-hiragana.tsv. A space means "no flick".
     * The kana layout is built from this map, so the two cannot drift apart.
     */
    val KANA_KEYS: Map<String, String> = linkedMapOf(
        "あいうえお" to "1_;:@",
        "かきくけこ" to "2abc|",
        "さしすせそ" to "3def~",
        "たちつてと" to "4ghi$",
        "なにぬねの" to "5jkl%",
        "はひふへほ" to "6mno&",
        "まみむめも" to "7pqrs",
        "や(ゆ)よ" to "8tuv^",
        "らりるれろ" to "9wxyz",
        "わをんー〜" to "0+/-<",
        "、。？！…" to "#,?!>",
    )

    /** Adds a dakuten to the pending kana (か[ → が). */
    const val DAKUTEN = '['

    /** Adds a handakuten to the pending kana (は] → ぱ). */
    const val HANDAKUTEN = ']'

    /** Makes the pending kana small (あ` → ぁ). */
    const val SMALL = '`'

    /** Voiced kana → plain kana. */
    val DAKUTEN_PAIRS: Map<Char, Char> = pairs(
        "がか ぎき ぐく げけ ごこ ざさ じし ずす ぜせ ぞそ だた ぢち づつ でて どと " +
            "ばは びひ ぶふ べへ ぼほ ゔう"
    )

    /** Semi-voiced kana → plain kana. */
    val HANDAKUTEN_PAIRS: Map<Char, Char> = pairs("ぱは ぴひ ぷふ ぺへ ぽほ")

    /** Small kana → plain kana (everything the table can make small). */
    val SMALL_PAIRS: Map<Char, Char> = pairs("ぁあ ぃい ぅう ぇえ ぉお っつ ゃや ゅゆ ょよ ゎわ")

    private val plain: Map<Char, Char> = buildMap {
        for ((labels, codes) in KANA_KEYS) {
            for (i in labels.indices) if (labels[i] != ' ') put(labels[i], codes[i])
        }
    }

    private fun pairs(spec: String): Map<Char, Char> =
        spec.split(' ').filter { it.isNotEmpty() }.associate { it[0] to it[1] }

    /** The key codes of one character, or null when the table cannot produce it. */
    private fun codesOf(c: Char): String? {
        plain[c]?.let { return it.toString() }
        DAKUTEN_PAIRS[c]?.let { base -> plain[base]?.let { return "$it$DAKUTEN" } }
        HANDAKUTEN_PAIRS[c]?.let { base -> plain[base]?.let { return "$it$HANDAKUTEN" } }
        SMALL_PAIRS[c]?.let { base -> plain[base]?.let { return "$it$SMALL" } }
        return null
    }

    /**
     * Key codes that type [text] (for example "ぎ" → `a[`), or null when some
     * character has no key code sequence.
     */
    fun encode(text: String): IntArray? {
        if (text.isEmpty()) return null
        val out = StringBuilder()
        for (c in text) out.append(codesOf(c) ?: return null)
        return IntArray(out.length) { out[it].code }
    }
}
