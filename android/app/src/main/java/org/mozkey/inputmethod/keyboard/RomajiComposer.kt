package org.mozkey.inputmethod.keyboard

/**
 * A small model of Mozc's composer for the アルテ word stroke guide (design §17.5):
 * the kana a romaji string becomes in the QWERTY mobile table, shown without asking
 * Mozc ("kyouto" → きょうと, "gakkou" → がっこう, "kanzi" → かんじ, "konnnitiha" →
 * こんにちは).
 *
 * [TABLE] holds every row of src/data/preedit/qwerty_mobile-hiragana.tsv whose romaji
 * consists of the letters アルテ can send in a word (a–z, and "-" = ー since W2: O's
 * flick spilled out of the 12 keys; without the punctuation rows), with
 * its kana and the letters left pending ("kk" → っ, pending "k"). RomajiComposerTest
 * checks that it equals the tsv.
 *
 * Composition, as Mozc's composer does it with this table: a letter that may still
 * grow into a longer row stays pending; when the next letter cannot extend it, the
 * pending letters are written as their own row if they have one ("n" → ん before a
 * consonant), else as they are. Letters still pending at the end are shown as they
 * are ("k", "ky"), as Mozc shows them while composing.
 */
object RomajiComposer {

    /** Rows "romaji kana [pending]" separated by " | " (generated from the tsv). */
    private val TABLE_TEXT = """
        zh ← | zj ↓ | zk ↑ | zl → | va ゔぁ | vi ゔぃ | vu ゔ | ve ゔぇ
        vo ゔぉ | vya ゔゃ | vyi ゔぃ | vyu ゔゅ | vye ゔぇ | vyo ゔょ | qq っ q | vv っ v
        ll っ l | xx っ x | kk っ k | gg っ g | ss っ s | zz っ z | jj っ j | tt っ t
        tch っ ch | dd っ d | hh っ h | ff っ f | bb っ b | pp っ p | mm っ m | yy っ y
        rr っ r | ww っ w | www w ww | cc っ c | kya きゃ | kyi きぃ | kyu きゅ | kye きぇ
        kyo きょ | gya ぎゃ | gyi ぎぃ | gyu ぎゅ | gye ぎぇ | gyo ぎょ | sya しゃ | syi しぃ
        syu しゅ | sye しぇ | syo しょ | sha しゃ | shi し | shu しゅ | she しぇ | sho しょ
        zya じゃ | zyi じぃ | zyu じゅ | zye じぇ | zyo じょ | tya ちゃ | tyi ちぃ | tyu ちゅ
        tye ちぇ | tyo ちょ | cha ちゃ | chi ち | chu ちゅ | che ちぇ | cho ちょ | cya ちゃ
        cyi ちぃ | cyu ちゅ | cye ちぇ | cyo ちょ | dya ぢゃ | dyi ぢぃ | dyu ぢゅ | dye ぢぇ
        dyo ぢょ | tsa つぁ | tsi つぃ | tse つぇ | tso つぉ | tha てゃ | thi てぃ | thu てゅ
        the てぇ | tho てょ | dha でゃ | dhi でぃ | dhu でゅ | dhe でぇ | dho でょ | twa とぁ
        twi とぃ | twu とぅ | twe とぇ | two とぉ | dwa どぁ | dwi どぃ | dwu どぅ | dwe どぇ
        dwo どぉ | nya にゃ | nyi にぃ | nyu にゅ | nye にぇ | nyo にょ | hya ひゃ | hyi ひぃ
        hyu ひゅ | hye ひぇ | hyo ひょ | bya びゃ | byi びぃ | byu びゅ | bye びぇ | byo びょ
        pya ぴゃ | pyi ぴぃ | pyu ぴゅ | pye ぴぇ | pyo ぴょ | fa ふぁ | fi ふぃ | fu ふ
        fe ふぇ | fo ふぉ | fya ふゃ | fyu ふゅ | fyo ふょ | hwa ふぁ | hwi ふぃ | hwe ふぇ
        hwo ふぉ | hwyu ふゅ | mya みゃ | myi みぃ | myu みゅ | mye みぇ | myo みょ | rya りゃ
        ryi りぃ | ryu りゅ | rye りぇ | ryo りょ | nn ん | n ん | xn ん | a あ
        i い | u う | wu う | e え | o お | xa ぁ | xi ぃ | xu ぅ
        xe ぇ | xo ぉ | la ぁ | li ぃ | lu ぅ | le ぇ | lo ぉ | lyi ぃ
        xyi ぃ | lye ぇ | xye ぇ | ye いぇ | ka か | ki き | ku く | ke け
        ko こ | xka ヵ | xke ヶ | lka ヵ | lke ヶ | ga が | gi ぎ | gu ぐ
        ge げ | go ご | sa さ | si し | su す | se せ | so そ | ca か
        ci し | cu く | ce せ | co こ | qa くぁ | qi くぃ | qu く | qe くぇ
        qo くぉ | kwa くぁ | kwi くぃ | kwu くぅ | kwe くぇ | kwo くぉ | gwa ぐぁ | gwi ぐぃ
        gwu ぐぅ | gwe ぐぇ | gwo ぐぉ | swa すぁ | swi すぃ | swu すぅ | swe すぇ | swo すぉ
        zwa ずぁ | zwi ずぃ | zwu ずぅ | zwe ずぇ | zwo ずぉ | za ざ | zi じ | zu ず
        ze ぜ | zo ぞ | ja じゃ | ji じ | ju じゅ | je じぇ | jo じょ | jya じゃ
        jyi じぃ | jyu じゅ | jye じぇ | jyo じょ | ta た | ti ち | tu つ | tsu つ
        te て | to と | da だ | di ぢ | du づ | de で | do ど | xtu っ
        xtsu っ | ltu っ | ltsu っ | na な | ni に | nu ぬ | ne ね | no の
        ha は | hi ひ | hu ふ | fu ふ | he へ | ho ほ | ba ば | bi び
        bu ぶ | be べ | bo ぼ | pa ぱ | pi ぴ | pu ぷ | pe ぺ | po ぽ
        ma ま | mi み | mu む | me め | mo も | xya ゃ | lya ゃ | ya や
        wyi ゐ | xyu ゅ | lyu ゅ | yu ゆ | wye ゑ | xyo ょ | lyo ょ | yo よ
        ra ら | ri り | ru る | re れ | ro ろ | xwa ゎ | lwa ゎ | wa わ
        wi うぃ | we うぇ | wo を | wha うぁ | whi うぃ | whu う | whe うぇ | who うぉ
        - ー | z- 〜
    """.trimIndent()

    /** Romaji → (kana, letters left pending). */
    val TABLE: Map<String, Pair<String, String>> = TABLE_TEXT
        .split('\n', '|')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .associate { row ->
            val parts = row.split(' ')
            parts[0] to (parts[1] to parts.getOrElse(2) { "" })
        }

    private val PREFIXES: Set<String> =
        TABLE.keys.flatMap { key -> (1 until key.length).map { key.substring(0, it) } }.toSet()

    /** The kana of [romaji] (see the class comment). */
    fun compose(romaji: String): String {
        val out = StringBuilder()
        var pending = ""
        fun feed(c: Char) {
            val candidate = pending + c
            if (candidate in PREFIXES) {
                pending = candidate
                return
            }
            val row = TABLE[candidate]
            if (row != null) {
                out.append(row.first)
                pending = ""
                // The letters a row leaves ("kk" → っ + "k") are typed again.
                for (rest in row.second) feed(rest)
                return
            }
            if (pending.isNotEmpty()) {
                val flushed = TABLE[pending]
                if (flushed == null) out.append(pending) else out.append(flushed.first)
                pending = ""
                if (flushed != null) for (rest in flushed.second) feed(rest)
                feed(c)
            } else {
                out.append(c)
            }
        }
        for (c in romaji) feed(c)
        return out.append(pending).toString()
    }
}
