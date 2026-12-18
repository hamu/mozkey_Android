package org.mozkey.inputmethod.keyboard

/**
 * Romaji → hiragana for the アルテ guide (design §3.6): the kana a stroke would enter
 * ("き", "ぎ", "ky"), shown without asking Mozc. Only the combinations アルテ can send
 * are listed: the vowels, consonant + vowel, consonant + y + vowel (Phase 2) and "nn",
 * including the flick consonants of Y and the vowel keys (l x c q v, design §16).
 * Every entry equals the row of src/data/preedit/qwerty_mobile-hiragana.tsv, the
 * table Mozc uses for アルテ (checked by ArteKanaTest).
 */
object ArteKana {

    val TABLE: Map<String, String> = mapOf(
        "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
        "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
        "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
        "fa" to "ふぁ", "fi" to "ふぃ", "fu" to "ふ", "fe" to "ふぇ", "fo" to "ふぉ",
        "ha" to "は", "hi" to "ひ", "hu" to "ふ", "he" to "へ", "ho" to "ほ",
        "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
        "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
        "sa" to "さ", "si" to "し", "su" to "す", "se" to "せ", "so" to "そ",
        "za" to "ざ", "zi" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
        "ta" to "た", "ti" to "ち", "tu" to "つ", "te" to "て", "to" to "と",
        "da" to "だ", "di" to "ぢ", "du" to "づ", "de" to "で", "do" to "ど",
        "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
        "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
        "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
        "ja" to "じゃ", "ji" to "じ", "ju" to "じゅ", "je" to "じぇ", "jo" to "じょ",
        "wa" to "わ", "wi" to "うぃ", "wu" to "う", "we" to "うぇ", "wo" to "を",
        "ya" to "や", "yu" to "ゆ", "ye" to "いぇ", "yo" to "よ",
        "kya" to "きゃ", "kyi" to "きぃ", "kyu" to "きゅ", "kye" to "きぇ", "kyo" to "きょ",
        "gya" to "ぎゃ", "gyi" to "ぎぃ", "gyu" to "ぎゅ", "gye" to "ぎぇ", "gyo" to "ぎょ",
        "fya" to "ふゃ", "fyu" to "ふゅ", "fyo" to "ふょ",
        "hya" to "ひゃ", "hyi" to "ひぃ", "hyu" to "ひゅ", "hye" to "ひぇ", "hyo" to "ひょ",
        "pya" to "ぴゃ", "pyi" to "ぴぃ", "pyu" to "ぴゅ", "pye" to "ぴぇ", "pyo" to "ぴょ",
        "bya" to "びゃ", "byi" to "びぃ", "byu" to "びゅ", "bye" to "びぇ", "byo" to "びょ",
        "sya" to "しゃ", "syi" to "しぃ", "syu" to "しゅ", "sye" to "しぇ", "syo" to "しょ",
        "zya" to "じゃ", "zyi" to "じぃ", "zyu" to "じゅ", "zye" to "じぇ", "zyo" to "じょ",
        "tya" to "ちゃ", "tyi" to "ちぃ", "tyu" to "ちゅ", "tye" to "ちぇ", "tyo" to "ちょ",
        "dya" to "ぢゃ", "dyi" to "ぢぃ", "dyu" to "ぢゅ", "dye" to "ぢぇ", "dyo" to "ぢょ",
        "nya" to "にゃ", "nyi" to "にぃ", "nyu" to "にゅ", "nye" to "にぇ", "nyo" to "にょ",
        "mya" to "みゃ", "myi" to "みぃ", "myu" to "みゅ", "mye" to "みぇ", "myo" to "みょ",
        "rya" to "りゃ", "ryi" to "りぃ", "ryu" to "りゅ", "rye" to "りぇ", "ryo" to "りょ",
        "jya" to "じゃ", "jyi" to "じぃ", "jyu" to "じゅ", "jye" to "じぇ", "jyo" to "じょ",
        "wyi" to "ゐ", "wye" to "ゑ",
        // The flick consonants of Y and the vowel keys (design §16): L, X, c, Q, v.
        "la" to "ぁ", "li" to "ぃ", "lu" to "ぅ", "le" to "ぇ", "lo" to "ぉ",
        "xa" to "ぁ", "xi" to "ぃ", "xu" to "ぅ", "xe" to "ぇ", "xo" to "ぉ",
        "ca" to "か", "ci" to "し", "cu" to "く", "ce" to "せ", "co" to "こ",
        "qa" to "くぁ", "qi" to "くぃ", "qu" to "く", "qe" to "くぇ", "qo" to "くぉ",
        "va" to "ゔぁ", "vi" to "ゔぃ", "vu" to "ゔ", "ve" to "ゔぇ", "vo" to "ゔぉ",
        "xya" to "ゃ", "xyi" to "ぃ", "xyu" to "ゅ", "xye" to "ぇ", "xyo" to "ょ",
        "lya" to "ゃ", "lyi" to "ぃ", "lyu" to "ゅ", "lye" to "ぇ", "lyo" to "ょ",
        "cya" to "ちゃ", "cyi" to "ちぃ", "cyu" to "ちゅ", "cye" to "ちぇ", "cyo" to "ちょ",
        "vya" to "ゔゃ", "vyi" to "ゔぃ", "vyu" to "ゔゅ", "vye" to "ゔぇ", "vyo" to "ゔょ",
        "nn" to "ん",
    )

    private const val LONGEST = 3

    /**
     * The kana for [romaji], longest match first. Letters without an entry stay as
     * they are, as Mozc shows a pending or unmatched letter: "k" → "k", "ky" → "ky",
     * "yi" → "yい" (the table has no "yi").
     */
    fun preview(romaji: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < romaji.length) {
            var matched = false
            for (length in minOf(LONGEST, romaji.length - i) downTo 1) {
                val kana = TABLE[romaji.substring(i, i + length)] ?: continue
                out.append(kana)
                i += length
                matched = true
                break
            }
            if (!matched) {
                out.append(romaji[i])
                i++
            }
        }
        return out.toString()
    }
}
