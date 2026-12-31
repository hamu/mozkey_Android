package org.mozkey.inputmethod.keyboard

/**
 * なぞり入力のデバッグ記録（design stroke-debug）: what [WordStrokeEngine] and
 * [StrokeEngine] tell an observer while a touch is tracked. Observation only: the
 * engines call it after deciding, and nothing it does feeds back. Null observer (the
 * setting off) = no call at all, and the bend of a corner is not even computed.
 */
interface StrokeObserver {

    /**
     * The corner rule found a corner at ([x], [y]) (the pivot), bending [bendDeg] off
     * the heading of the segment before it; [cell] is the cell the engine looked at
     * (-1 for none) and [outcome] what became of it.
     */
    fun onCorner(time: Long, x: Float, y: Float, bendDeg: Float, cell: Int, outcome: CornerOutcome)

    /** Something else that changed the letters: a rest count, a spill, a loop, Y in / out. */
    fun onEvent(time: Long, kind: StrokeEventKind, cell: Int, letter: Char, count: Int)
}

/** What became of a corner (the codes are stored in the log; do not renumber). */
enum class CornerOutcome(val code: Char, val label: String) {
    /** The cell's letter was registered. */
    REGISTERED('R', "登録"),

    /** The pivot lay in no cell (outside the 12 keys, or in a gap past the margin). */
    NO_CELL('N', "セル外"),

    /** The same cell as the letter just registered (the same letter twice needs a rest). */
    SAME_CELL('S', "同じセル続き"),

    /** The cell's visit already had its letter (a Y on entry, a rest). */
    VISIT_HAS_LETTER('V', "既に登録済み"),

    /** The turn at the end of the first letter's flick (K → G, then on). */
    LATCH_TURN('L', "フリック直後の曲がり"),

    /** A corner in the box of the loop just closed (the end of the loop). */
    LOOP_BOX('O', "輪の終わり"),

    /** Before the finger left its key (or a plain flick of a vowel key). */
    ON_START_KEY('K', "始点キー上"),

    /** Syllable mode: the cell cannot come next there (not a target). */
    NOT_TARGET('T', "続けられない文字"),

    /** Syllable mode: turned back on the key, the letters were dropped. */
    CLEARED('C', "始点に戻って取り消し");

    companion object {
        fun of(code: Char): CornerOutcome? = entries.firstOrNull { it.code == code }
    }
}

/** The other events (codes stored in the log; do not renumber). */
enum class StrokeEventKind(val code: Char, val label: String) {
    /** 止まり連打: a rest counted the cell once more ([count] = the visit's count now). */
    REST('P', "止まり"),

    /** 張り出し (W2): a flick letter put in by spilling out of the 12 keys (or resting out there). */
    SPILL('X', "張り出し"),

    /** 一周 (W3): a loop closed in the cell. */
    LOOP('O', "一周"),

    /** Y registered on entry. */
    Y_ENTER('Y', "Y 進入"),

    /** Y dropped: the path went straight through it. */
    Y_DROP('Z', "Y 素通り"),

    /**
     * アルテ改 (design new-layout §4.1 D, §9.2 E): an entry key (S T N R; the name is
     * from when N was the only one) registered on entry; the letter tells which.
     */
    N_ENTER('N', "進入"),

    /** アルテ改: an entry key (S T N R) dropped, the path went straight through it. */
    N_DROP('D', "素通り"),

    /** Syllable mode: the elements dropped by resting back on the key. */
    CLEAR('C', "取り消し"),

    /**
     * Recorded by StrokeRecorder, not the engine: a loop the guide showed (half way
     * round or more) that never closed; [count] = how far it got, in percent.
     */
    LOOP_MISS('M', "一周に届かず"),

    /**
     * Recorded by StrokeRecorder: out of the 12 keys on a side with a flick letter and
     * back in, but not far enough out for the letter.
     */
    SPILL_MISS('Q', "張り出し不足");

    companion object {
        fun of(code: Char): StrokeEventKind? = entries.firstOrNull { it.code == code }
    }
}
